# Start screen (launcher frontend)

`Launcher.java` draws the whole start screen in code. No layout XML, no image buttons, one
`View` that paints everything and owns its own hit rectangles. The look is a port of the
ProtoDroid setup screen onto AC2's own chrome: full-bleed key art, a bracketed brand line,
status tiles, one heavy headline, and chamfered plates for every pressable thing.

## Surface

- Backdrop: four 1920 px wide stills in `assets/launcher/`, cross-faded every 6.5 s with a
  slow Ken Burns zoom, then a red wipe band on each cut.
- Left horizontal shade, top/bottom vertical shade, and (on the settings and import pages)
  an extra flat 0.42 black scrim plus a second horizontal ramp. Copy has to stay readable
  over a pale Venice square and a dark interior in the same session.
- All geometry is derived from `u`, one unit value: `density * clamp(heightDp / 360, 0.8, 2.2)`.
  Nothing is hard-coded in pixels, so the screen holds from a 720p phone to a 1440p tablet.

## Colours

| Role | Value |
|---|---|
| `RED_DEEP` / `RED` / `RED_HOT` | `#5F2019` / `#8A2D23` / `#BE443C` |
| `RED_LITE` | `#E85B4B` — brackets, header rule, selected arrows |
| `BONE` / `DIM` | `#F4F1EC` / `#A9A49B` |
| `OK` | `#93D07A` — data found, touch pad on |

The same red ramp drives the touch pad, so the two screens read as one product.

## Pages

- **Main** — two status tiles (`GAME DATA` detected / `TOUCH PAD` enabled), the headline
  `GAME DATA / FOUND` in green or `GAME FILES / NOT FOUND` in red with a periodic glitch
  offset, a blinking `> READY TO PLAY` line, the resolved data size, then `SETTINGS` +
  `PLAY` (or `IMPORT GAME DATA` + `CHECK AGAIN` when nothing is installed). Right column
  carries `MODS` / `IMPORT` ghost plates, the two-entry path panel, and requirement chips.
- **Import** — headline, the folder/ZIP explanation, live progress bar with GB/s and the
  file being copied, `CHOOSE FOLDER` / `CHOOSE ZIP FILE` (swapped for `CANCEL` while a copy
  runs). Same right column.
- **Settings** — two-column rows, label left, value right between `‹` `›` arrows; `RUN ›`
  rows for the JIT cache clear and the log copy. Rows are the same chamfered plate as the
  buttons, with a red tick on the leading edge and a red wash when focused.

## Input

- Touch and mouse: press inside a plate, release inside it to fire. Dragging out cancels.
- Gamepad and keyboard: D-pad moves focus by nearest-neighbour in the pressed direction,
  `A` / Enter / Space / click calls `performClick()`.
- Hardware Back and gamepad `B` go up one page; on the main page the activity gets the key
  back and leaves the app.
- Primary focus on the main page lands on `PLAY`, so a pad-only player can start with one
  press.

## Assets

`assets/launcher/art1..4.jpg` (Steam CDN key art and screenshots) and nothing else — the
header mark is drawn, not bitmapped. Total ~1 MB, well under the 5.8 GB of game data the
importer handles.

## Adding a control

1. Give it an id in the `A_*` block and widen `A_COUNT`.
2. `place(id, l, t, r, b)` inside the page drawing method.
3. `drawButton(...)` or your own painter.
4. Handle the id in `activate(...)`.

`activate` is the single place that touches state or calls into `Actions`; the drawing code
never mutates anything, which is what keeps the 60 fps repaint cheap.
