# In-app cheats

The Android build carries a small, fully offline cheat engine. It is part of the app
(`Ac2Cheats`, `Ac2Mem`, `Ac2CheatSheet`), it opens from the **CHT** chip above the gear in the
game, and it never talks to the network: no tables are downloaded, no addresses are called home.

## How it reads memory

The recompiled game runs in one flat 4 GB guest arena inside the app process, so
`host = arena + guest_va`. Nothing native has to expose it: `/proc/self/mem` addresses the
process' own address space and Linux lets a task attach to its own `mm` without a ptrace check.

The arena base is recovered from `/proc/self/maps`: every mapping start is rounded down to the
arena's 2 MB alignment and tested for the PE image at `+0x400000` (the exe's preferred base).
`MZ` plus the PE signature is proof, so a wrong candidate dies on the first test. If no mapping
yields one, the mapped image is found by content instead. Whole-heap sweeps run at roughly 1 GB
per second on a phone, which is what makes a signature scan usable at 1 Hz.

One accessor at a time: `RandomAccessFile` carries the file position, so two threads seeking it
independently would let a scan filter a chunk read from somewhere else and bind an address that
was never read. Every accessor takes the same lock, and the engine drives them all from the one
`ac2-cheat` thread.

## Offsets

These are the Steam/Uplay build the port lifts (image base `0x400000`, no ASLR). The engine
identifies an object by the vtable in its first word, because the Scimitar engine has no RTTI.

| Class | Vtable |
|---|---|
| `BhvAssassin` | `0x01E07898` |
| `CSrvPlayerHealth` | `0x01E0C1A8` |

```
BhvAssassin      +0x08  Entity        +0x40 float x, y, z
                                     +0x6C World*
                                     +0x74 components array
                 +0x10  CharacterAI   +0x30 services array
                 +0x18  Human
CSrvPlayerHealth +0x58 int health    +0x5C int maximum    +0x64 int units per bar
                                     +0x20 CharacterAI   +0x64 owner   +0x68 Entity
container        +0x08 uint type     +0x10 int value
```

Arrays are two words: a data pointer, then a packed word whose high bits hold the element count.
The inventory array is **not** at a fixed offset in this build, so it is found by shape instead
(see below) rather than by a remembered number.

## Finding the player

Several `BhvAssassin` objects exist at once: the real player, a template placed in a world at the
origin, and a couple of prefabs that are not in a world at all. The player is the one that is
placed in a world, stands more than a metre from the origin, lists itself among its entity's
components, and carries the most components of any candidate.

On a level load the object is replaced, so the walk is re-run whenever the old address stops
answering to the vtable check, and once a second regardless. While the game sits in a menu there
is no candidate at all, and the walk retries on a slower cadence instead of sweeping the heap ten
times a second.

## Naming a field instead of guessing it

Preset offsets that come from a public table are for a different build unless proven otherwise,
and a wrong offset is worse than none: the cheat would hold a number nobody reads. So the panel
has a diagnostic behind a held row. It reads the player, entity, `CharacterAI`, `Human` and
health objects, waits, and prints every dword that moved:

```
health+058 20 -> 18
health+078 1288544 -> 1330544
```

That is how `+0x58` was confirmed as the number the damage routine writes. The freeze loop is not
running underneath the probe, so nothing but the game changes those bytes.

## Presets

| Row | What it does |
|---|---|
| **GOD MODE** | holds current health at the pool maximum, read from `+0x5C` |
| **FLORINS** | holds the type-1 container at 999999 |
| **MARK SPOT** | remembers the player's entity translation |
| **GO TO SPOT** | writes it back for a moment so the mover catches up |

Health above the pool is clamped straight back by the damage routine, so the write targets the
maximum, not a large number. The florin container is located by walking the player's object graph
three links deep and trying every array-shaped field of every object met: the first array whose
entries all look like containers - a small type id, a non-negative amount, a pointer in guest
space - with one of them type 1 wins. That walk is far too expensive to repeat every second, so
the container is kept and only re-found when it stops validating.

## Turning it off

The chip only tints; a row is armed by tapping it. Nothing is written while a row is off, and
`Ac2Cheats.stop()` drops the worker and the `/proc/self/mem` handle when the activity finishes.

Arming is a flag on the UI thread and nothing else: the worker owns the walk, so a tap never reads
memory state that another thread is rewriting.
