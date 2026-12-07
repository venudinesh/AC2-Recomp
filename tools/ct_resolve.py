#!/usr/bin/env python3
"""Resolve Cheat Engine AOB scans into the fixed addresses this port's JIT accepts.

The JIT (jit/src/ce_table.rs) assembles a CT script's [ENABLE] block into a guest code
cave and patches the hook site before compilation, but it resolves symbols only as
"Module+RVA" - there is no aobscanmodule(). Every community AC2 table starts with one,
which is why they fail to load.

This tool closes that gap from the outside: it scans the unpacked PE image for each
pattern, then rewrites the script so the symbol becomes "Module+RVA". The result loads on
the interpreter that already ships, with no rebuild.

    python3 tools/ct_resolve.py --exe work/AssassinsCreedIIGame.unpacked.exe \
        --in table.CT --out table.fixed.CT [--json report.json]

Exit code is 1 if any pattern matched nothing, 2 if an input was malformed.
"""

import argparse
import json
import re
import sys
from dataclasses import dataclass, field

MODULE = "AssassinsCreedIIGame.exe"

# x86 registers, so the leftover-symbol check does not flag them.
REGISTERS = {
    "eax", "ebx", "ecx", "edx", "esi", "edi", "ebp", "esp",
    "ax", "bx", "cx", "dx", "si", "di", "bp", "sp",
    "al", "ah", "bl", "bh", "cl", "ch", "dl", "dh",
    "xmm0", "xmm1", "xmm2", "xmm3", "xmm4", "xmm5", "xmm6", "xmm7",
    "cs", "ds", "es", "fs", "gs", "ss",
    "byte", "word", "dword", "qword", "ptr", "float", "short", "near", "far",
}


@dataclass
class Section:
    name: str
    va: int
    vsize: int
    raw_off: int
    raw_size: int


@dataclass
class Pe:
    image_base: int
    image_size: int
    sections: list


def parse_pe(raw):
    if raw[:2] != b"MZ":
        raise ValueError("not an MZ image")
    e_lfanew = int.from_bytes(raw[0x3C:0x40], "little")
    if raw[e_lfanew:e_lfanew + 4] != b"PE\0\0":
        raise ValueError("no PE signature")
    coff = e_lfanew + 4
    nsec = int.from_bytes(raw[coff + 2:coff + 4], "little")
    opt_size = int.from_bytes(raw[coff + 16:coff + 18], "little")
    opt = coff + 20
    image_base = int.from_bytes(raw[opt + 28:opt + 32], "little")
    image_size = int.from_bytes(raw[opt + 56:opt + 60], "little")
    secs = []
    s = opt + opt_size
    for i in range(nsec):
        o = s + i * 40
        name = raw[o:o + 8].rstrip(b"\0").decode("latin-1")
        vsize = int.from_bytes(raw[o + 8:o + 12], "little")
        va = int.from_bytes(raw[o + 12:o + 16], "little")
        rsize = int.from_bytes(raw[o + 16:o + 20], "little")
        roff = int.from_bytes(raw[o + 20:o + 24], "little")
        secs.append(Section(name, va, vsize, roff, rsize))
    return Pe(image_base, image_size, secs)


def parse_pattern(text):
    """'23 C2 ?? E8' -> [0x23, 0xC2, None, 0xE8]."""
    out = []
    for tok in text.split():
        if tok in ("??", "?"):
            out.append(None)
            continue
        if len(tok) % 2:
            raise ValueError(f"odd-length byte token {tok!r}")
        for i in range(0, len(tok), 2):
            pair = tok[i:i + 2]
            out.append(None if pair in ("??", "?") else int(pair, 16))
    if not out:
        raise ValueError("empty pattern")
    return out


def scan(pe, raw, pattern, cap=64):
    """Guest VAs of every match, ascending. Sections only, wildcards honoured.

    Anchored on the first fixed byte and walked with bytes.find, because a byte-at-a-time
    sweep of a 34 MB image is minutes per pattern and this has to be runnable.
    """
    hits = []
    n = len(pattern)
    anchor = next((k for k, v in enumerate(pattern) if v is not None), None)
    if anchor is None:
        raise ValueError("pattern is all wildcards")
    needle = bytes([pattern[anchor]])
    checks = [(k, v) for k, v in enumerate(pattern) if v is not None and k != anchor]
    for sec in pe.sections:
        if sec.raw_size == 0 or sec.raw_off == 0:
            continue
        base = sec.raw_off
        end = min(base + sec.raw_size, len(raw)) - n
        if end < base:
            continue
        i = raw.find(needle, base, min(base + sec.raw_size, len(raw)))
        while 0 <= i <= end:
            if all(raw[i + k] == v for k, v in checks):
                hits.append(pe.image_base + sec.va + (i - base))
                if len(hits) >= cap:
                    return hits
            i = raw.find(needle, i + 1, min(base + sec.raw_size, len(raw)))
    return hits


AOB_LINE = re.compile(r"^\s*aobscan(?:module|region)?\s*\((?P<body>[^)]*)\)\s*(?://.*)?$", re.I)


def split_args(body):
    return [a.strip() for a in body.split(",")]


def rewrite(script, pe, raw, report, entry_name):
    """Drop aobscan lines, replace each symbol with Module+RVA, keep everything else."""
    symbols = {}
    kept = []
    for line in script.splitlines():
        m = AOB_LINE.match(line)
        if not m:
            kept.append(line)
            continue
        args = split_args(m.group("body"))
        if len(args) == 2:                      # aobscan(sym, pattern)
            sym, pat = args
            module = MODULE
        elif len(args) == 3:                    # aobscanmodule(sym, module, pattern)
            sym, module, pat = args
        else:
            raise ValueError(f"{entry_name}: cannot parse aobscan line: {line.strip()}")
        if module.replace('"', "").lower() != MODULE.lower():
            raise ValueError(f"{entry_name}: scan of unknown module {module!r}")
        pattern = parse_pattern(pat)
        hits = scan(pe, raw, pattern)
        if not hits:
            raise ValueError(f"{entry_name}: pattern matched nothing: {pat.strip()}")
        va = hits[0]
        symbols[sym.lower()] = va
        report["patterns"].append({
            "entry": entry_name,
            "symbol": sym,
            "pattern": pat.strip(),
            "matches": len(hits),
            "rva": f"0x{va - pe.image_base:08X}",
            "all": [f"0x{h - pe.image_base:08X}" for h in hits[:8]],
        })

    body = "\n".join(kept)
    for sym, va in symbols.items():
        # whole-word, case-insensitive, not part of a longer identifier
        body = re.sub(r"(?<![A-Za-z0-9_.$@])" + re.escape(sym) + r"(?![A-Za-z0-9_.$@])",
                      f"{MODULE}+{va - pe.image_base:08X}", body, flags=re.I)
    report["leftovers"].extend(leftovers(body, entry_name))
    return body


DECL = re.compile(r"^\s*(alloc|globalalloc|label|registersymbol)\s*\(\s*([A-Za-z0-9_.$@]+)", re.I)
LABEL_DEF = re.compile(r"^\s*([A-Za-z0-9_.$@]+)\s*:", re.M)
IDENT = re.compile(r"(?<![A-Za-z0-9_.$@])([A-Za-z_][A-Za-z0-9_.$@]*)(?![A-Za-z0-9_.$@])")


def leftovers(script, entry_name):
    """Identifiers that are neither registers, declarations, nor 'Module+hex'."""
    defined = set()
    for line in script.splitlines():
        m = DECL.match(line)
        if m:
            defined.add(m.group(2).lower())
    for m in LABEL_DEF.finditer(script):
        name = m.group(1)
        if "+" in name or "-" in name:
            continue
        defined.add(name.lower())
    defined.add(MODULE.lower())
    out = []
    for line in script.splitlines():
        code = line.split("//", 1)[0]
        if not code.strip() or code.strip().startswith("{"):
            continue
        if DECL.match(code) or LABEL_DEF.match(code):
            continue
        for m in IDENT.finditer(code):
            tok = m.group(1)
            low = tok.lower()
            if low in REGISTERS or low in defined:
                continue
            if re.fullmatch(r"0x[0-9a-fA-F]+|[0-9a-fA-F]+h?", tok):
                continue
            if low in ("db", "dw", "dd", "dq", "ptr", "float", "byte", "word", "dword"):
                continue
            # auto assembler mnemonics are handled by the interpreter, not us
            if low in ("mov", "movzx", "movsx", "lea", "add", "sub", "and", "or", "xor",
                       "cmp", "test", "imul", "push", "pop", "nop", "ret", "jmp", "call",
                       "je", "jne", "jz", "jnz", "ja", "jae", "jb", "jbe", "jg", "jge",
                       "jl", "jle", "movss", "fld", "fst", "fstp", "inc", "dec", "neg",
                       "not", "shl", "shr", "sal", "sar", "setne", "sete", "seta", "setb"):
                continue
            out.append({"entry": entry_name, "token": tok, "line": line.strip()})
    return out


def unescape_xml(s):
    return (s.replace("&lt;", "<").replace("&gt;", ">")
             .replace("&quot;", '"').replace("&apos;", "'").replace("&amp;", "&"))


def escape_xml(s):
    return (s.replace("&", "&amp;").replace("<", "&lt;")
             .replace(">", "&gt;").replace('"', "&quot;"))


SCRIPT_BLOCK = re.compile(r"<AssemblerScript>(.*?)</AssemblerScript>", re.S)
DESC = re.compile(r"<Description>\s*(.*?)\s*</Description>", re.S)


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--exe", required=True, help="unpacked AssassinsCreedIIGame.exe")
    ap.add_argument("--in", dest="src", required=True, help="input .CT")
    ap.add_argument("--out", dest="dst", required=True, help="rewritten .CT")
    ap.add_argument("--json", dest="json_path", help="write a report here")
    args = ap.parse_args(argv)

    try:
        raw = open(args.exe, "rb").read()
        pe = parse_pe(raw)
        text = open(args.src, encoding="utf-8").read()
    except (OSError, ValueError) as e:
        print(f"error: {e}", file=sys.stderr)
        return 2

    report = {"exe": args.exe, "image_base": f"0x{pe.image_base:08X}",
              "scripts": 0, "failed": 0, "patterns": [], "leftovers": []}

    out = []
    pos = 0
    failures = []
    for m in SCRIPT_BLOCK.finditer(text):
        out.append(text[pos:m.start()])
        script = unescape_xml(m.group(1))
        if script.strip():
            report["scripts"] += 1
            name = "?"
            head = text.rfind("<Description>", 0, m.start())
            if head >= 0:
                dm = DESC.search(text, head)
                if dm:
                    name = unescape_xml(dm.group(1)).strip().strip('"')[:70]
            try:
                script = rewrite(script, pe, raw, report, name)
            except ValueError as e:
                report["failed"] += 1
                failures.append(str(e))
        out.append("<AssemblerScript>" + escape_xml(script) + "</AssemblerScript>")
        pos = m.end()
    out.append(text[pos:])

    try:
        open(args.dst, "w", encoding="utf-8", newline="").write("".join(out))
    except OSError as e:
        print(f"error writing {args.dst}: {e}", file=sys.stderr)
        return 2

    for p in report["patterns"]:
        warn = "" if p["matches"] == 1 else f"  <-- {p['matches']} matches, took the first"
        print(f"  {p['rva']}  {p['symbol']:<24} {p['entry'][:40]:<40}{warn}")
    for f in failures:
        print(f"  FAILED  {f}", file=sys.stderr)
    for l in report["leftovers"]:
        print(f"  note    unresolved token '{l['token']}' in {l['entry']}: {l['line']}",
              file=sys.stderr)

    print(f"{report['scripts']} scripts, {report['failed']} failed, "
          f"{len(report['patterns'])} patterns resolved, {len(report['leftovers'])} leftovers")

    if args.json_path:
        with open(args.json_path, "w", encoding="utf-8") as fh:
            json.dump(report, fh, indent=2)
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
