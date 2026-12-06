# On-screen gamepad — AC2 control-reference rebuild

**Status:** verified on device (POCO F6 `peridot`, HyperOS, Android 16, arm64-v8a)
**Version:** `0.3.0` (versionCode 13)
**Date:** 2026-12-05

Everything below lives in
[`android/app/src/main/java/ch/plum/ac2recomp/TouchPad.java`](../android/app/src/main/java/ch/plum/ac2recomp/TouchPad.java).

---

## 1. The rule: use the game's own control vocabulary

AC2 ships its own control-reference overlay (captured at native `2712x1220` as `s8.png` /
`s10.png`). It defines both the **names** of the controls and the **forms** they take:

| AC2's own overlay | Form | Adopted as |
|---|---|---|
| `PAUSE`, `MAP`, `CONFIRM` | chamfered slab, wide-tracked caps | `PAUSE` (START), `MAP` (BACK) |
| `MEDS`, `BLADE`, `SWORD`, `FISTS` | weapon-wheel plaques | the quick-inventory block (d-pad) |
| `CAM` | prompt disc | camera centre (LB) |
| `INV` | prompt disc | inventory (RB) |
| `HEAD`, `PUNCH`, `GENTLE`, `FEET` | prompt discs | the action rhombus |
| weapon-wheel field, bottom-left | translucent octagon | movement stick |
| red selection chip | vertical red ramp, ghost plates | every pressed state |

Nothing is named after an Xbox face button. **There are no `A`/`B`/`X`/`Y` discs and no green /
red / blue / yellow lettering.** The coloured discs from an earlier revision were the wrong read:
those are the *prompt-bar* glyphs the game prints inline ("press A to…"), not its control layout.

Every control carries a pictogram. There is no plain-text plate anywhere on the pad.

| Control | Pictogram |
|---|---|
| MEDS | medicine vial — capped body, short neck, cross |
| BLADE | hidden blade — vambrace plus blade out of the wrist |
| SWORD | sword — tapered blade, chamfered guard, pommel |
| FISTS | clenched fist — knuckle block plus cuff |
| HEAD | assassin hood — peaked crown, cut face opening |
| PUNCH | fist |
| GENTLE | open palm — palm block, four fingers, thumb |
| FEET | boot in profile — shaft, ankle crease, sole, toe |
| PAUSE | two bars |
| MAP | folded parchment — three panels, pleated edges |
| CAM | camera — body, viewfinder hump, lens |
| LOCK-ON | reticle — open ring, four brackets, centre dot |
| PROFILE | three forward chevrons |
| INV | satchel — flap over tapered bag, buckle on the seam |

---

## 2. Chrome — measured off the game, not invented

Every value below was sampled from AC2's own frames. The two rules that matter most:

- **One light rim plus one dark line inside it.** Two light rims read as a wireframe; one light and
  one dark read as a physical edge, and the dark line is what keeps the same rim visible over both
  a near-white Animus screen and a dark interior.
- **The red is a material, never an outline.** It fills, and it ramps top to bottom,
  `#5F2019 → #8A2D23 → #BE443C`. A horizontal ramp is the single most common wrong guess on this UI.

```java
INK        #141212   chip body
PAPER      #F4F1EC   glyphs, captions
RED_DEEP   #5F2019 ┐
RED_MID    #8A2D23 ├ vertical ramp, pressed
RED_BRIGHT #BE443C ┘
RED_HOT    #A20000   selected disc rim
TINT_HEAD  #6E662B   TAINTED — head
TINT_ARMED #293754   armed hand
TINT_EMPTY #68221E   empty hand
TINT_LEGS  #264A27   legs
```

Layer stacks:

| Element | Construction |
|---|---|
| utility plate | halo `#090807` 22 % → body `#141212` 66 % → dark edge 2.6 px → light inner rim 1.4 px → 1 px hairline |
| pressed plate | three offset ghost copies at 30 % red → vertical red ramp → dark edge → white hairline top |
| weapon plaque | halo → body `#141212` 78 % → dark edge 2.8 px → light inner rim 1.4 px → inset icon field 30 % |
| prompt disc | dark outer ring → near-black body → body-part tint at 72 % → 11.5 % rim band `#E9E5DE` → 1 px dark line inside it → glyph |
| selected disc | rim swaps to `#A20000`, glyph to white |
| stick | translucent octagon field + hairline crosshair + eight diamond ticks + knob with its own rim |
| captions | Light caps on a feathered three-layer dark scrim — AC2 never sets HUD type on the bare scene |

**Zero rounded corners.** Every rectangle is a flat-top chamfer (all four corners cut to the same
absolute value). `rx` on a `RectF` is the tell that gives a modern UI away.

---

## 3. Layout

Absolute centres in a `2712x1220` design frame, scaled by `s = viewHeight / 1220`. The game renders
`2160x1220` inside that surface, so the playfield runs `x 276..2448` and 264 px of black bar sits
either side. Nothing goes in the bars — except the editor's gear, which is parked in the right bar
on purpose so it covers no game pixel.

Reserved by AC2 and never covered: the live control prompts (`x 1709..2305, y 72..220`), the
notoriety avatar (top left), the minimap (`x 2080..2582, y 792..1194`).

```
LOCK-ON   CAM   PAUSE  MAP   INV            PROFILE

  FISTS SWORD
  BLADE MEDS                                  HOOD
                                                   PUNCH
   (  o  )            (  o  )                PALM
    stick              camera                  BOOT

                                              [gear]  ← right black bar
```

| Control | Kind | Centre | Size | Bit |
|---|---|---|---|---|
| LOCK-ON | plate | `620, 88` | 380x104 | `lt = 255` |
| CAM | disc | `920, 88` | r 46 | `0x0100` |
| PAUSE | plate | `1150, 88` | 190x96 | `0x0010` |
| MAP | plate | `1380, 88` | 190x96 | `0x0020` |
| INV | disc | `1610, 88` | r 46 | `0x0200` |
| PROFILE | disc | `2380, 340` | r 56 | `rt = 255` |
| FISTS | plaque | `400, 330` | 210x116 | `0x0002` |
| SWORD | plaque | `650, 330` | 210x116 | `0x0008` |
| BLADE | plaque | `400, 505` | 210x116 | `0x0004` |
| MEDS | plaque | `650, 505` | 210x116 | `0x0001` |
| HEAD | disc | `2210, 420` | r 70 | `0x8000` |
| PUNCH | disc | `2360, 570` | r 66 | `0x4000` |
| GENTLE | disc | `2060, 570` | r 66 | `0x2000` |
| FEET | disc | `2210, 720` | r 66 | `0x1000` |
| stick (left) | — | `480, 890` | r 190, knob 76 | `lx`,`ly` |
| gear | chip | right bar, 96 from bottom | r 44 | opens the editor |

Hit radius on a disc is `max(1.24 * r, 64 px)`, so the target is never smaller than a fingertip.
The stick owns a disc at `1.45 * R` around its centre; the rest of the right half is the camera drag.

The four action discs form a **true rhombus**: all four edges are 212 px, so every neighbour is the
same distance away. A single hairline threads the four centres, which is AC2's only grouping device
— it bands sets, it never boxes them.

`PROFILE` (RT) is a **hold**, not a latch — it is high profile, and AC2 gates sprint, the lethal
weapon-hand strike, the tackle and eagle vision behind it. Latching it would strand the player in
high profile with no way out.

### The camera is a gesture, and stays one

The right half of the screen is the camera. Put a thumb down anywhere right of `x = 1520` between
`y = 200` and `y = 1080`, off a control, and drag: the view pans. Nothing is drawn there at rest,
because AC2's camera on PC was the mouse and a mouse is not a stick; a second drawn stick only
competed with the weapon block and the minimap for the same corner.

What the pad does show is a thin ring under the thumb and a pip that leans the way the view is
being pushed — feedback for a drag that is already happening, no chrome when there is none.

Drawn sticks are for movement, where a deflection has to be visible and holdable. The camera needs
neither: a flick is a flick. One drawn stick, one drag surface.

---

## 4. Two sets: MENU and GAME

AC2's front end and its gameplay do not use the same controls, so the pad has two layouts, not one
layout with holes in it. The **GAME / MENU** chip in the left black bar (design `138, 610`) flips
between them; the active cell is filled with the red ramp, the other stays legible.

Each control carries two placements, `gSet` and `mSet`, both live and both editable. `ax..rad` mirror
the set on screen, so every painter, hit test and drag reads one source; the editor edits whichever
set is active and `DONE` writes both.

**GAME set** — the 14 controls in the table at the top of this document, unchanged.

**MENU set** — built from the prompts the game itself prints on its menus (`SELECT` / `BACK`, bottom
right of the story and save screens), sized for a thumb rather than for a combat tap:

| Control | Bit | MENU placement | What it does |
|---|---|---|---|
| left stick | — | `480, 890` r190 | scroll lists, move the selection |
| `PAUSE` | START | `2380, 190` 210×100 | pause menu, back to the Animus |
| `SELECT` | A | `2300, 880` r100 | the game's own confirm |
| `BACK` | B | `2050, 960` r80 | the game's own cancel |
| `TAB ‹` | LB | `138, 772` r62 | previous category (inventory/pause tabs) |
| `TAB ›` | RB | `138, 906` r62 | next category |

Not in the MENU set at all: lock-on, high profile, the four weapon octagons, HEAD / PUNCH, the
action rhombus and MAP — six dead targets under the thumbs otherwise. The two tabs live in the black bar, so a menu screen
loses nothing to them; SELECT and BACK sit above the game's own prompt strip, in the same corner, so
the pad and the game agree about which button means what.

`GENTLE` and `FEET` are captioned `BACK` and `SELECT` in MENU via `menuLabel`; the gameplay set keeps
them uncaptioned because AC2 prints the live verb there.

- Flipping the chip calls `reset()` first, so a button that disappears mid-press cannot leave its
  bit latched in the backend.
- `shows(Btn)` gates `hit()`, `report()` and `onDraw()`; `report()` filters too, so a pointer grabbed
  before the flip is ignored rather than half-reported.
- The camera drag zone (`inCameraZone`) is gameplay-only.
- The editor ignores the mode: every control stays pickable and boxed, so a hidden one can still be
  moved.
- Persisted as `touch_game_mode` (default `GAME`), and the layout JSON carries `"v":2` with `g:` and
  `m:` arrays per control. A v1 file (single `b:` set) loads into the GAME set only and leaves the
  factory MENU placements alone.

---

## 5. Layout editor

The right black bar carries two chips: the **gear** (this editor) and the **florin** (the cheat
sheet, §9). Both are the same slab material as the plates, both keep the pad's optical margin.

Tap the **gear** in the right black bar. Nothing is hidden behind a menu, and every edit is
immediate — the pad being edited is the pad you play on.

| Action | Gesture |
|---|---|
| select a control | tap it |
| move | drag it |
| resize | pinch, or `SIZE-` / `SIZE+` on the selection |
| hide / show | `HIDE` on the selection (hidden controls stay pickable in edit mode, boxed in red) |
| save and leave | `DONE` |
| factory layout | `RESET` |

While editing: a 100 px alignment grid, the playfield edges (`x 276` / `x 2448`) and the two
reserved HUD bands are drawn in red, every control gets a corner-ticked box, and the selection
carries its own name and size (`FEET 66×66`) on a scrim.

Persistence: one JSON string in `launcher` prefs under `touch_layout_v1`, keyed by the control's
stable id, `[cx, cy, w, h, r, visible]` per button plus `[cx, cy, r, knob]` per stick. `RESET`
deletes the key and reloads the factory table above. A corrupted or missing string falls back to
factory values rather than painting nothing.

The pad keeps its slot while the editor is open — `updateTouchPad()` refuses to hide it, so a
controller plugged in mid-edit cannot take the grid away under a finger.

---

## 6. Input

Reports through `Listener.onPad(buttons, lt, rt, lx, ly, rx, ry)` into `MainActivity`'s XInput
slot — same path as a physical controller.

- Sticks normalise `(current - touchDown) / ringRadius`, clamp to the unit circle. The knob rides a
  floating anchor: it parks under the thumb and the drag moves it, clamped so it never leaves the
  field.
- Plates, discs, the stick and the camera drag are tracked per pointer id, so any combination
  can be held.
  `ACTION_CANCEL` clears everything.
- `report()` only fires the listener when a value actually changed, so a held thumb costs nothing.
- Press state eases 30 % per frame toward its target, so the 3 % squish and the red ramp animate in
  and out over roughly four frames rather than snapping.
- Editing zeroes the pad on entry (`reset()`), so no button is left held while a control is dragged.

---

## 7. Verified on device

Launched through the launcher `PLAY`, not `autostart` — the pad only attaches once
`MainActivity.assignPads()` has run.

| Check | Result |
|---|---|
| Animus title screen (near-white, worst case) | all plates, discs and pictograms legible |
| Animus intro (red) | legible, halos hold |
| In-game (dark) | legible, nothing on the letterbox bars |
| Save/load screen | legible, no collision with the game's own list |
| Left stick deflection | knob tracks; character walks |
| Camera drag | pans from the Animus hall to the vault door; ring and pip track the thumb |
| `HEAD` (Y) | `XInputGetState(0): packet 14 buttons 8000` |
| `PUNCH` (X) | `packet 9 buttons 4000` |
| `GENTLE` (B) | `packet 12 buttons 2000` |
| `FEET` (A) | `packet 4 buttons 1000` |
| `FISTS` / `SWORD` / `BLADE` / `MEDS` | `0002` / `0008` / `0004` / `0001` |
| `CAM` (LB) | `packet 3 buttons 0100` |
| `LOCK-ON` / `PROFILE` | trigger axes `lt` / `rt = 255` — the packet log prints buttons only |
| `PAUSE` | pause menu opens |
| **GAME / MENU** chip | `GAME` shows the full pad; `MENU` swaps to its own layout: stick, PAUSE, SELECT r100, BACK r80, TAB‹ / TAB› in the black bar |
| MENU set drives the front end | `SELECT` on `STORY MODE` opened the save list; `BACK` returns |
| Both sets keep their own positions | flip to `MENU`, flip back — the 14 gameplay controls return exactly where they were |
| Mode survives a restart | flipped to `MENU`, `force-stop`, `PLAY` again — title screen came back on the MENU set |
| Editor: move / size / hide / RESET / DONE | layout JSON written and reloaded; factory values restored |
| Editor on a white scene | boxes, ticks, grid and selection tag all readable |

The `XInputGetState` log only prints when the game polls the pad, so a press during a cinematic or
a non-interactive menu produces no line even though the pad fired. Press feedback on screen is the
reliable signal there.

Reference captures: `s8.png`, `s10.png` (the game's own control overlay), `s4.png` (title),
`s9.png` (save/load), `h3.png`–`h11.png`, `k1.png`, `n1.png`–`n5.png` (this rebuild across game
states and the editor), all native `2712x1220`.

---

## 8. Known limits

- **Pictograms are drawn, not extracted.** AC2's icon atlases live inside `.forge` archives that
  are `scimitar` containers — no DDS magic in `DataPC.forge`, payloads behind an unidentified
  compression in repeated `0x33 AA FB 57 99 FA 04 10` `0x800`-aligned blocks. Every glyph is
  rebuilt as a filled silhouette from what the game renders on-device. It scales cleanly and holds
  weight; it is not bit-identical to the atlas.
- **Labels are English.** `MEDS` / `BLADE` / `SWORD` / `FISTS` are the game's own English weapon
  names, as its overlay prints them. A localised build would need `refreshLabels()` to feed them.
- **The four action discs carry no captions on purpose.** AC2 prints the live verb in its own
  top-right cluster. A static caption agrees at rest and lies the moment context changes — the
  overlay would say `PUNCH` while the game says `GENTLE PUSH` two inches away.
- **The camera has no at-rest chrome.** A player used to a modern twin-stick shooter may look for
  a right stick and find nothing. The ring appears on touch; the whole right half answers.
- **Layouts are per-device, not per-orientation.** The design frame is 2712x1220; a different
  aspect ratio scales by height and keeps the same centres.
- **Landscape only.** `s` derives from view height; a portrait window would overflow horizontally.

---

## 9. The cheat sheet

The florin chip at `(2652, 1027)` toggles the sheet. It is a canvas panel, not a dialog: it sits
above the pad, keeps the pad's own material (near-black slab, one light rim, AC2's red ramp for
anything armed), and is drawn in condensed tracked capitals like the rest of the chrome.

| Gesture | Result |
|---|---|
| tap the chip | open / close the sheet |
| tap a row | arm or disarm that freeze |
| hold a row | run the row's find: dump the bound object, or sweep for it |
| `CLOSE` | close the sheet |
| `BACK` / `ESC` | closes the sheet before the game sees it |

Each row prints the live value on the right — `GREEN` while armed, `NO SIGNAL` when nothing is
bound, `—` before the first scan. The sub-line carries the scan state:
`N CANDIDATES · TAKE DAMAGE · HOLD`, `N LEFT · DO IT AGAIN · HOLD`, `LOST IT · HOLD TO RESCAN`,
`NO HEALTH OBJECT YET`.

The sheet hides with the pad. `updateTouchPad()` refuses to show it while a physical controller
owns the slot, and arming a row does not hide the pad — you need the stick to take the damage the
scan is watching for.

The engine behind it is documented separately in `docs/CHEATS.md`.
