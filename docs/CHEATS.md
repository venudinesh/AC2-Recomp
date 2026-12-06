# Cheats — how the engine works and how to add one

The cheat panel is a canvas sheet docked to the florin chip in the pad's right black bar.
Tap a row to arm the freeze, hold it to run a scan. `BACK` closes it first.

Everything here was measured on the device. Provenance is marked:

- **code** — read out of the shipped exe's own instructions.
- **live** — observed on the POCO F6 through `/proc/self/mem`.

---

## 1. Why there is no static pointer chain

Published AC2 cheat tables were written against a different exe build. Their anchors do not exist
in this one:

- their god-mode aob `89 50 08 E8 69 F1 FF FF 85` is **absent** from the image (code)
- their slot `0x1E0E9E8` holds a settings blob — floats 30/2/3/6/1, `CTAB`,
  `DiffuseMapTexture`, `g_Default_Camera` (live)
- their money slot `0x1E134B4` holds `0x88C8F70`, an object whose first two dwords are null (live)

Health and money are **script-owned** classes. `0x8FDA40` (wallet row read) has zero absolute
references anywhere in `.text`; its only occurrence is the `.rdata` script-binding table at
`0x19E3BF0`, next to `"InventoryRecalculateContainer"` and `"InventoryMenu"` (code). The class
descriptor at `0x1D73780` is a stride-8 `(name, function)` table whose name pointers are filled in
at runtime with BSS strings (code, confirmed `not mapped` on disk). So the instance is reachable
only through containers built after load, and no fixed offset addresses it.

A scan of the whole heap for a static dword equal to the live object, or to the object 0xC before
it, finds **nothing** (live). The entity hangs off a heap container, not off `.data`.

Code patching is also out: read-only guest mappings return `EIO` on write through
`/proc/self/mem`, and there is no toolchain on this machine to rebuild `libacrecomp.so`.

---

## 2. What the engine does instead

Find the live object **once**, by watching it change, then hold an absolute guest address.

This is the classic value-diff hunt, and it is deterministic here because the object's *shape* is
read straight out of the game's own damage routine rather than guessed.

### Health shape — from `0xC24110` / `0xC24190` / `0xC242F0` (code)

```
ecx                     = state
[ecx + 0x58]  int        current hp        written by 0xC241D5: mov [esi+0x58], eax
[ecx + 0x5C]  int        maximum           written by 0xC242BD: mov [esi+0x5C], eax
[ecx + 0x60]  int        floor, clamped 0..0x50 by 0xC2430C
[ecx + 0x6C]  int        spare pool
[ecx + 0x74]  byte       flag, tested by 0xC24116 cmp byte [eax+0x74], 0
[ecx + 0xBC]  byte       flag, set on death at 0xC241FB: mov byte [esi+0xBC], 1
```

The wrapper is `[wrapper + 0x0C] = state` — every accessor starts `mov eax, [ecx+0xC]`.

### Wallet row shape — from `0x8FDA20` / `0x8FDA40` (code)

```
[row + 0x08]  int   currency id
[row + 0x10]  int   amount
```

Nothing else in the row is read, so the padding either side is zero.

### The scan, per row

1. **First hold** sweeps every committed guest window (the module's own mapping is skipped — its
   code is dense with small dwords that pass any range test) and keeps every object matching the
   shape above. The values are snapshotted.
2. **Second hold** re-reads only those candidates and keeps the ones whose value moved the way the
   player just moved it: health *dropped*, florins *changed*.
3. One survivor binds. Several narrow again. None resets to step 1.

The candidate arrays live in memory, so only the first sweep costs a second; later rounds are a
few thousand reads on `ac2-cheat-dump`, never on the UI thread. The bound address is stored in
prefs (`cheat_abs_<id>`), so the next launch needs no scan unless the address went stale.

### Staleness

`objectOk()` runs every tick against the bound object. A level load frees the instance; the bind
drops itself, the row goes back to `NO SIGNAL`, and the next hold rescans. The value is **never**
written to recycled memory.

### The freeze

`TICK_MS = 200`. AC2 rewrites health on every damage tick, so a one-shot write is erased in the
same frame. Health writes `min(hold, object max)` — the damage routine clamps anything above the
pool ceiling, so a constant 900 on a 577-max pool would do nothing.

---

## 3. Panel rows

| id | label | hold | scan action asked for |
|---|---|---|---|
| `god` | GOD MODE | pool max | take damage |
| `money` | FLORINS | 999999 | earn or spend |
| `nav` | AUTO-NAV | — | tap to start / stop |

The row's sub-line carries the scan state: `N CANDIDATES · TAKE DAMAGE · HOLD`,
`N LEFT · DO IT AGAIN · HOLD`, `LOST IT · HOLD TO RESCAN`, `NO HEALTH OBJECT YET`.

`NO HEALTH OBJECT YET` is correct and expected in the modern-day Abstergo corridor: Desmond has no
health pool there. The scan becomes useful the moment the Animus starts.

### AUTO-NAV

The prologue cannot be validated by the scan — no health object, no wallet — so it has to be walked,
and hand-driven swipes are slow and unreliable. `nav` walks it.

- `MainActivity.stick(lx, ly, rx, ry, buttons)` writes the on-screen pad's XInput slot directly and
  pushes it, so the engine reads a *held* axis for the whole probe. An injected `input swipe`
  produces one pointer position per event and lifts on the last one, which the engine reads as a
  handful of taps.
- `pos()` reads the live world position: three floats at RVA `0x1E111C0`. Measured on the device —
  one stick-length of walking moved them from `-102.37 9.09 1.61` to `-98.42 8.96 1.61`. The dword
  one word earlier, `0x1E111B4`, is a scene-node pointer and that node sits at the origin with an
  identity matrix, so it is *not* the position; reading it was the wrong guess.
- `navTick()` pushes forward, samples the position every `NAV_PROBE_MS` (1200 ms), and swings the
  camera for `NAV_TURN_MS` (800 ms) whenever the probe moved under `NAV_STALL` (0.5 units) — the
  signature of a wall, a pillar or a corner. The sweep holds one direction for `NAV_FLIP_AFTER`
  (4) stalls so a corner is followed round, then reverses so a dead end is escaped.
- The on-state is never persisted: a walk that armed itself at launch would take the pad out of the
  player's hands before the launcher was gone. `releaseStick()` fires as soon as the row is unset.


---

## 4. Adding a cheat

1. Find the field in the exe's own code, not in a table. `python d2.py <rva>:<len>` disassembles.
2. Note the offsets from the object base that the code actually touches.
3. Add a `KIND_*` and a candidate sweep in `Ac2Cheats` (`healthShapes()` / `moneyRows()`).
4. Add the row in `presets()`. The panel picks it up with no further work.

---

## 5. Device loop

```
adb -s 8d220adb shell am force-stop ch.plum.ac2recomp
adb -s 8d220adb push android\app\build\outputs\apk\debug\app-debug.apk /data/local/tmp/ac2.apk
adb -s 8d220adb shell pm install -r -g -t /data/local/tmp/ac2.apk
adb -s 8d220adb logcat -c
```

Chip at `(2652, 1027)`. Hold a row with
`input swipe x y x+1 y+1 1500` — `input tap` is too short for the hold gesture.

Read back with `adb logcat -d -s Ac2Memory:* Ac2Cheats:*`.
