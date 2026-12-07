# AC2 cheat catalogue

Everything the internet ships for *Assassin's Creed II* on PC, collected in one place, checked
against the build this port actually runs, and sorted into what can be added to the Android app
and how. Written before the code, so tomorrow is mechanical.

Two kinds of entry appear below:

* **data cheats** - a number in an object (health, money, an item count). They need an offset and
  a write, which is what `Ac2Cheats` already does.
* **code cheats** - a patch at an instruction (super jump, no regen, damage multipliers). They need
  a hook, and the port can already install one: `jit/src/ce_table.rs` assembles the `[ENABLE]`
  block of a Cheat Engine table into a guest code cave and patches the hook site **before JIT
  compilation begins**.

The second point is the important one: this project does not need to reimplement a cheat engine.
It needs the community tables to load, and one small gap stops that today (section 5).

## 1. Sources

| Source | Format | Version targeted | Status |
|---|---|---|---|
| [fearlessrevolution t=18019](https://fearlessrevolution.com/viewtopic.php?t=18019) by *hex* | `.CT` (CE 3.4) | 1.01 Steam/Uplay | **downloaded** - 8 entries, all AOB |
| [fearlessrevolution t=9655](https://fearlessrevolution.com/viewtopic.php?t=9655) by *Schaper* | `.CT` (CE 2.8) | Uplay, harder gameplay | **downloaded** - 2 entries, all AOB |
| [fearlessrevolution t=31765](https://fearlessrevolution.com/viewtopic.php?t=31765) (Cheat Evolution) | trainer `.exe` | AC2 | page read - +2 (Infinite Hp, Infinite Knives) |
| [opencheattables t=353](https://opencheattables.com/viewtopic.php?t=353) by *TheyCallMeTim13* | `.CT` | Steam 1.01 | **blocked** - Cloudflare challenge, contents not recovered |
| [vgtimes 48005](https://vgtimes.com/games/assassins-creed-2/files/48005-cheat-engine-table-1.01-steamuplay.html) | `.CT` | 1.01 Steam/Uplay | page read, download behind Telegram/JS |
| [vgtimes 56450](https://vgtimes.com/games/assassins-creed-2/files/56450-cheat-engine-table-upd-11.10.2022.html) | `.CT` | 1.01 | same |
| [vgtimes 55461](https://vgtimes.com/games/assassins-creed-2/files/55461-cheat-engine-table-upd-10.04.2022.html) | `.CT` | 1.01 | same |
| [vgtimes 25014](https://vgtimes.com/games/assassins-creed-2/files/25014-table-for-cheat-engine-updated-12.07.20206.6.html) | `.CT` | 1.0.1 | same |
| [Cheat Happens Mega Trainer](https://www.cheathappens.com/reviews/assassinscreed2_cheats.asp) | trainer `.exe` | 1.01 retail | feature list read (17 options, section 2) |
| [WeMod](https://www.wemod.com/cheats/assassins-creed-ii) | external app | AC2 | option list read |
| [MrAntiFun t=130](https://mrantifun.net/threads/assassins-creed-2-trainer.130/) | trainer `.exe` | AC2 | page exists, options behind JS - not captured |
| [l0wb1t +2](https://megagames.com/trainers/assassins-creed-2-2-trainer-l0wb1t) | trainer `.exe` | AC2 | 502 through the proxy - not captured |
| [Nexus 189](https://www.nexusmods.com/assassinscreedii/mods/189) | trainer | AC2 | 403 - not captured |

The two tables that *were* downloaded are the useful ones: pure AutoAssembler, no Lua, no trainer
wrapper, no anti-cheat, and they name their hook sites.

## 2. The feature list, union of every source

### Survival
- Infinite / super health - Cheat Happens, WeMod, Cheat Evolution, every table
- God mode - implicit in all of them
- Unbreakable armor - fearless t=18019 (armor script)
- Disable health regen - fearless t=9655 (the "harder gameplay" table does the opposite of the others: it *removes* regen and raises enemy damage)
- Instant heal / add medicine - Cheat Happens

### Combat
- Super damage / one hit kills - Cheat Happens, fearless t=9655 (deadly enemies: +10 damage per strike)
- Low enemy health - fearless t=18019
- Infinite allies health - fearless t=18019
- Instant disarm - Cheat Happens
- Statue fighter (enemies frozen) - Cheat Happens
- Super stealth / no notoriety - Cheat Happens, WeMod

### Resources
- Money / florins - Cheat Happens, WeMod, every table
- Throwing knives - fearless t=18019, Cheat Evolution, Cheat Happens
- Medicine - Cheat Happens
- Smoke bombs - Cheat Happens, WeMod
- Poison / poison darts - Cheat Happens, WeMod
- Bullets (gun) - Cheat Happens
- Stamina - WeMod

### Movement
- Super speed - fearless t=18019, Cheat Happens
- Super jump - fearless t=18019
- Save / load position (teleport) - Cheat Happens
- Free run / faster climb - mod territory, not a memory cheat

### Meta
- Stop / add time to mission timer - fearless t=18019, WeMod, Cheat Happens
- Reset notoriety - Cheat Happens, WeMod
- Lock DNA / sequence time - Cheat Happens
- Add time to the countdown - fearless t=18019

### World / cosmetic
- Time of day, weather, camera distance, HUD toggles - the existing `.CT` mod path in this repo
  handles these (parkour/camera/HUD tables); they are mods, not cheats, and they already work.

## 3. Verified mechanics in this build

Checked against the decrypted image the app actually maps:
`AssassinsCreedIIGame.exe` sha256 `5d7e4d4e...e459ae98` (the packed reference hashes to
`a4ba454b...`; SteamStub is unwrapped at load, so these RVAs are live at runtime).
Image base `0x400000`, RVA == guest VA `- 0x400000`.

Every signature below was scanned against the whole 34.8 MB file, and the hit count is what the
scan actually returned. `docs/cheats-signatures.json` carries the same data machine-readable.

| Cheat | AOB | Hits | Our RVA | What happens at the site |
|---|---|---|---|---|
| Unbreakable armor | `23 C2 89 41 60 E8 ?? ?? ?? ?? 5D C2 04 00` | 2 | `0x0C2430A` (and `0x0C2484A`) | `and eax,edx ; mov [ecx+0x60],eax` - the script writes 0 and skips the `and`, so armour lands at 0 |
| Disable regen | `03 CF 51 8B CE E8 8C` | 1 | `0x0C259FA` | `sub ecx,edi ; push ecx ; mov ecx,esi` - the regen path, reversed |
| Deadly enemies (+10 dmg) | `2B 45 08 8B 75 0C` | 1 | `0x0C2AF6A` | `sub eax,[ebp+8] ; sub eax,0xA ; mov esi,[ebp+0xC]` |
| Stop countdown | `8B 41 0C 3B C6` | 1 | `0x03A9D4C` | adds `0x1B7740` ms to `[ecx+8]` before the compare |
| Infinite knives (hook 1) | `0F B7 51 0A 8B 41 04 81 E2 FF 3F 00 00 8B C8 8D 14 91 3B C2 56` | 1 | `0x06F6D03` | knife-count array walk |
| Infinite knives (hook 2) | `74 0D 8B 10 8B C8 8B 42 64 FF D0 5D C2 04 00 33` | 1 | `0x06F6DAE` | vtable call +0x64 after the count check |
| Infinite knives (check) | `85 C0 74 15 8B 10 8B C8 8B 42 54` | 1 | `0x06F756E` | vtable call +0x54, the "can throw" test |
| Low enemies / allies | `8B 51 08 2B 55 0C` | 1 | `0x06B8090` | `mov edx,[ecx+8] ; sub edx,[ebp+0xC]` - remaining health, then `cmp` to decide death |
| Super speed | `0F 28 86 A0 00 00 00 0F 29 85 ?? ?? ?? ?? 0F 28 05` | 1 | `0x024F1D3` | copies the movement vector, scaled by the table's `pSpeedValue` (1.75) |
| Super jump | `F3 0F 10 25 ?? ?? ?? ?? F3 0F 5A C8 66 0F 2F 0D ?? ?? ?? ?? 72 05` | 1 | `0x092ACBD` | float compare of vertical velocity against the table's `pJumpValue` |

Two RVAs (`0x0C2AF6A`, `0x0C259FA`) match the address the table's own comment names, which
fixes the build identity. The other six resolve to a *different* address than their comment: that
table was written against a build whose functions sit elsewhere, and its signature is the portable
part, its RVA is not. **Never trust a CT's numeric address; always scan its signature.** The armour
signature has two hits - the second is the same setter for a different owner, so a data cheat that
pokes `+0x60` has to act on the right object, not on both.

Adjacent fields already established on the device (see `docs/CHEATS.md`):

```
health object  +0x58 int health   +0x5C int maximum   +0x60 int armor   +0x64 int units per bar
               +0x78 / +0x80       display counters that move with damage
container      +0x08 uint type    +0x10 int value     (type 1 = florins)
```

## 4. Data cheats still to bind

These are values, so they need no hook - only the object and the offset. The probe behind a held
row in the cheat sheet (see "Naming a field" in `docs/CHEATS.md`) prints every dword that moves
when the game changes it, which is how each of these gets named in one playthrough.

| Cheat | Where it lives | How to find it |
|---|---|---|
| Money | type-1 container, already bound | graph walk, done |
| Health / max / armor | health object `+0x58` / `+0x5C` / `+0x60` | done, verified |
| Knives | the count array the knife hooks walk, near `0x06F6D03` | narrow by "the value drops when one is thrown" across the player's graph |
| Medicine, smoke bombs, poison, bullets | sibling containers in the same inventory array as florins - the type ids differ | log every container's `type` and `value`, use one of each, see which moved |
| Notoriety | a float on the player / `Human`, or a global | scan float 0..1, raise notoriety, rescan for the increase |
| Mission timer | the object the countdown hook touches at `[ecx+8]` | hook the site (route A) or read the global the compare loads |

## 5. Port routes, and the one gap

**Route A - ship the table as a mod (best).** `ce_table.rs` already parses `.CT` XML, assembles
`[ENABLE]` into a code cave and patches hook sites before JIT compilation. Any script that names
an absolute address (`AssassinsCreedIIGame.exe+0C2AF6A`) with the supported mnemonics runs
unchanged.

**Route B - data preset in the sheet.** Cheap, no code patching, works on the current build: bind
the object and write the field at 10 Hz. This is how GOD MODE and FLORINS work today.

**Route C - needs a change somewhere.** Save editing, Lua scripts, trainers that write their own
GUI, and anything that wants to run x86 the interpreter cannot encode.

### The gap: `aobscanmodule` is not implemented

`ce_table.rs` resolves symbols as `module+RVA` only. Every downloadable AC2 table starts with
lines like:

```
aobscanmodule(Armor,AssassinsCreedIIGame.exe,23 C2 89 41 60 E8 ?? ?? ?? ?? 5D C2 04 00)
alloc(newmem,$1000)
label(code)
...
Armor:
  jmp newmem
```

The parser treats `aobscanmodule(...)` as an instruction, fails the mnemonic, and the whole
entry dies. That single function is the difference between "we rewrite every table by hand" and
"the community's tables run".

Spec for tomorrow, small and testable:

1. In `assemble_script`'s line loop, accept `aobscanmodule(sym,module,pattern)` and
   `aobscan(sym,pattern)`. Tokens are hex bytes with `??` and `?` wildcards.
2. Scan the mapped guest image for that module (`space.modules` already holds the base) over the
   section ranges, not the whole 4 GB arena.
3. Bind `sym` in `locals` to the match VA. On 0 matches: fail the entry with a clear message.
   On more than 1: take the first and log the count, so a bad signature is visible (the armour one
   has 2 hits on our build - that is normal).
4. Reject patterns shorter than 8 bytes unless unique, mirroring Cheat Engine's own warning.
5. Same for `aobscanregion` if a table uses it; otherwise a clean "unsupported" error is fine.

Acceptance: the two downloaded tables load, `scripts_failed == 0` for the entries we enable, and
the armour script makes the health bar stop dropping in the brawl while the same table's super-jump
script is off.

### A note about the JIT cache

Hook sites are patched **before** compilation, so a patched byte is what the JIT reads. A function
already translated and cached from an earlier boot keeps the unpatched translation. If a table is
enabled after the cache is warm and nothing changes in game, that is the reason - not a wrong
offset. Verify by enabling before `PLAY`.

## 6. Build order for tomorrow

1. **`aobscanmodule` in ce_table.rs** (the route A unlocker, ~1 function). Unit-test the scanner
   against `docs/cheats-signatures.json`: 8 signatures, expected hit counts, expected RVAs.
2. **Drop in the 1.01 table** (fearless t=18019) as an `AC2 - Cheats.ct` mod. Verify armour, super
   speed, super jump, infinite knives in game.
3. **Second table** (fearless t=9655, Schaper): no regen + deadly enemies. These two make the game
   harder, so they belong behind an opt-in row, not in the default set.
4. **Data presets from section 4**: knives, medicine, smoke bombs, poison, bullets, notoriety,
   mission timer. One probe run each, offsets into `Ac2Cheats`.
5. **Teleport (save / load position)** already exists as MARK SPOT / GO TO SPOT; rename and expose
   in the sheet as *Save Position* / *Load Position* to match what the trainers call it.
6. **Money and health presets** stay as they are; add ARMOR (poke 0 at `+0x60`) and MAX HEALTH
   (poke the cap at `+0x5C`) as the two cheap extras the armour script implies.

Working order matters: 1 unlocks 2 and 3, and 2 proves the machinery before 4 spends a playthrough.

## 7. Open questions

- `opencheattables t=353` (TheyCallMeTim13) is the biggest AC2 table known and it is behind a
  Cloudflare challenge. Worth one manual download in a browser; if it carries AOB signatures it
  slots into route A once the scanner lands.
- The four vgtimes tables need a manual download (Telegram/JS gate). Same story.
- Whether the JIT cache can be invalidated per function. If it can, a table could be toggled in
  game instead of only before `PLAY`. Not required for tomorrow.
- `+0x60` is called "armor" here because the community script writes 0 there and the health bar
  stops dropping. Confirm by poking a large value and watching the diamonds.
