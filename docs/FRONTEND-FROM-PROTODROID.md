# Frontend, built only from ProtoDroid

How this app's entire front end was made — and how to make it again from scratch, using
ProtoDroid as the only design source.

Scope: everything the player sees that is not the game. Start screen, import page, settings,
mod and driver surfaces, the on-screen gamepad, the pad layout editor, the in-game cheat sheet.

ProtoDroid lives at `D:\Projects\ac2\proto\ProtoDroid-main`. Its front end is
`android/java/com/protodroid/SetupView.java` (85.7 KB) and `TouchControls.java` (88.9 KB).
Ours is `Launcher.java` (73.3 KB) and `TouchPad.java` (68.4 KB).

---

## 1. The one decision everything follows from

**No layout XML. One `View`. It paints itself and owns its own hit rectangles.**

`Launcher`'s view is an anonymous inner class of `Launcher.java`; the whole page is drawn in
`onDraw`. There are no `ImageButton`s, no `LinearLayout` for the main screen, no
`ConstraintLayout`, no drawables for the plates. Every plate, ring, tick, arrow and line is a
`Path` or a `Paint` call.

Why this and not widgets:

- the design is angular and inconsistent with Material — chamfered plates, hairlines, tracking
  that no `TextView` gives you without a fight
- one `u` scales the whole screen from a 720p phone to a 1440p tablet; widgets each need their
  own dimension set
- hit testing is explicit: the code decides what is where, in draw order, with no
  measurement/layout pass to reason about
- animation is trivial: `postInvalidateOnAnimation()` and a frame delta

The cost, stated plainly: accessibility services see one `View`, text selection does not exist,
and every state change is a manual `invalidate()`. That trade was taken deliberately.

---

## 2. Source map — what came from where

| ProtoDroid | Ours | What was taken |
|---|---|---|
| `SetupView.java` — `unit()` | `Launcher.java:415` — `unit()` | the scaling formula, verbatim |
| `SetupView.java` — palette block (l. 78-83) | `Launcher.java:63-69` | role names and the BONE/DIM/OK values |
| `SetupView.java` — `cutPath()` (l. 564) | `Launcher.java:446` — `cut()` | the chamfer geometry, identical |
| `SetupView.java` — `configure()` / `font()` | `Launcher.java:428` | three-weight typeface ladder, tracked text |
| `SetupView.java` — `ACTION_*` ids + hit rects | `Launcher.java:73-80` — `A_*` + `hit[]` | action-id input model |
| `SetupView.java` — `BUTTON_NORMAL/PRIMARY/GHOST` | `Launcher.java:82` | plate weights |
| `SetupView.java` — backdrop cross-fade | `Launcher.java` — `drawBackdrop` | four stills, Ken Burns, red wipe |
| `SetupView.java` — jittered edge cut | `Launcher.java:701` | the torn-corner path |
| `TouchControls.java` | `TouchPad.java` | design-frame geometry, anchor model, editor |

Nothing in the front end was designed here. The composition is ProtoDroid's; the content, the
palette shift and the extra surfaces are ours.

---

## 3. The four primitives

Build these first. Everything else is composition.

### 3.1 `u` — the only unit

```java
private float unit() {
    float density = getResources().getDisplayMetrics().density;
    float usableDp = Math.max(1f, getHeight()) / density;
    float scale = Math.max(0.8f, Math.min(2.2f, usableDp / 360f));
    return density * scale;
}
```

- 360 dp is the reference height. Below 288 dp nothing shrinks further (0.8 floor); above
  792 dp nothing grows further (2.2 ceiling). This is what keeps a phone and a tablet the same
  product instead of the same layout at two sizes.
- Every dimension in the file is written as `N * u`. If you type a raw pixel value into a draw
  call, it is a bug.
- ProtoDroid's version takes the window insets into account (`getHeight() - insetTop - insetBottom`)
  and falls back to plain `density` in portrait. Ours drops the inset term because the surface is
  full-bleed landscape and insets are consumed by the activity; if the fresh start keeps a
  status bar, keep ProtoDroid's form.
- `u` is recomputed every frame. Do **not** cache layout against it without also keying the cache
  on `u` — see the trap in §10.

### 3.2 Palette

| Role | ProtoDroid | Ours | Use |
|---|---|---|---|
| deep red | `0xffc9141a` | `0xFF5F2019` `RED_DEEP` | plate fills, shadows |
| red | `0xff7d0b10` | `0xFF8A2D23` `RED` | primary plate |
| hot red | `0xffff2b2b` | `0xFFBE443C` `RED_HOT` | primary fill, accents |
| light red | — | `0xFFE85B4B` `RED_LITE` | brackets, header rule, live arrows |
| bone | `0xffece8e1` | `0xFFF4F1EC` `BONE` | headlines, labels |
| dim | `0xffa9a49b` | `0xFFA9A49B` `DIM` | secondary copy |
| ok | `0xff8fe07a` | `0xFF93D07A` `OK` | data found, pad on |

ProtoDroid's red is a pure signal red. Ours is shifted toward oxblood so it sits inside AC2's
crest palette instead of on top of it. Keep the *roles*, move the *values* to whatever the target
game uses — the same ramp also drives the touch pad, which is what makes the two screens read as
one product.

### 3.3 The chamfered plate

```java
private Path cut(RectF r, float cut) {
    shape.rewind();
    shape.moveTo(r.left, r.top);
    shape.lineTo(r.right, r.top);
    shape.lineTo(r.right, r.bottom - cut);
    shape.lineTo(r.right - cut, r.bottom);
    shape.lineTo(r.left, r.bottom);
    shape.close();
    return shape;
}
```

One corner is clipped — bottom-right — and only that one. Callers pass the cut:

- buttons and tiles: `8f * u`
- large plates: `Math.min(9f * u, bounds.height() * 0.25f)` — the `0.25f` cap is what stops a short
  plate from turning into a triangle.

Reuse a single `Path` field and `rewind()` it; this runs per plate per frame.

The torn edge (header rule, ranking bars) is the companion path: a vertical edge with a jitter at
one third and two thirds of the height.

### 3.4 Action ids and hit rects

```java
private void place(int action, float left, float top, float right, float bottom) {
    hit[action].set(left, top, right, bottom);
    if (activeCount >= active.length) return;   // never throw inside onDraw
    active[activeCount++] = action;
}
```

- `A_*` is a flat int space (`A_PLAY = 0, A_SETTINGS = 1, … A_COUNT = 46`). `hit[A_COUNT]` is
  reset to empty at the top of every frame; `place()` fills it during draw.
- Drawing *is* layout. A control that is not drawn cannot be hit, and one that is drawn off-screen
  cannot be hit either, because the rect is off-screen too. There is no separate layout pass to
  drift out of sync.
- `place()` refuses to append past `active[]`. An overrun here is an `ArrayIndexOutOfBounds`
  inside `onDraw`, which is a crash loop, not a missing button.
- Ragged targets (the `<` / `>` arrows) get their own rects — `rowPrev[]` and `rowNext[]` — so a tap
  in the middle of a settings row does nothing and a tap on an arrow steps exactly one value.

---

## 4. The frame

From `onDraw`, in `u`:

```
left    = 26u                      right  = width - 26u
top     = 12u                      bottom = height - 14u
header  = 50u tall, at top
hud     = top + 50u
content = hud + 10u  ..  bottom
```

Header carries the brand line and a bracketed plate on the right (`BACK` / `EXIT`). Hud carries
the status tiles. Content is whatever page is active. Three bands, fixed, and every page draws
inside the third one.

---

## 5. Pages

```java
private static final int PAGE_MAIN = 0, PAGE_IMPORT = 1, PAGE_SETTINGS = 2;
```

`onDraw` dispatches to `drawMain`, `drawImport` or `drawSettings`. Nothing else knows about page
identity except:

- `back()` — gamepad B / Back / Escape. On any page other than main it returns to main and
  consumes the key; on main it returns `false` so the caller can exit.
- `showMain()`, `showImport()`, `showSettings()` — each sets `page`, clears `focusedAction`,
  resets scroll, invalidates caches that changed while off-page, and invalidates.

The page model is three ints and three entry points. Resist a page stack; there is nothing to go
back to that `back()` does not already cover.

---

## 6. Type

Three `Typeface`s, picked by weight (`weight >= 700` heavy, `>= 500` semi, else plain), loaded once
in the constructor from `assets` or the system family. `configure()` sets typeface, size
(`size * u`), colour and letter spacing in one call; every text draw goes through it.

Two helpers carry most of the text:

- `baselineOf(top, lineHeight, paint)` — centres a line in a box using font metrics instead of
  guessing. Without it, every plate's label sits a pixel or two off.
- `drawClippedText(...)` — measures, and if the string overflows the box it truncates on a whole
  character and appends `…`. Language switching makes long strings normal, so text is never
  allowed to spill out of its plate.
- `wrap(text, size, weight, colour, spacing, u, width, maxLines)` — for the settings note. Its
  result is cached and the cache is keyed on the text and the width, not on the page.

---

## 7. Backdrop

Four 1920 px stills in `assets/launcher/` (`art1.jpg` … `art4.jpg`). The constants, exactly:

```
hold       = 6500 ms per slide
index      = (elapsed / hold) % 4
zoom       = 1.04 + 0.12 * min(1, phase / 11000)     // drifts 1.04 -> 1.16 across a slide
cross-fade = 1300 ms, easeOut, previous at 1.15x under the incoming frame
red wipe   = runs for the same 1300 ms on each cut
```

Over that: a left horizontal shade, a top/bottom vertical shade, and on the settings and import
pages an extra flat 0.42 black scrim plus a second horizontal ramp.

The scrims exist for one reason: the same copy has to stay readable over a pale Venice square and
a dark interior in the same session. Check both extremes before touching the alpha.

---

## 8. Settings page — the layout that had to grow up

Two columns, computed not hard-coded:

```
rows        = 8 settings + 3 action rows
columns     = 2
perColumn   = ceil(rows / 2)
rowHeight   = 38u      rowGap = 10u
columnWidth = (width - rowGap) / 2
row y       = listTop + (i % perColumn) * (rowHeight + 8u)
row x       = left + (i / perColumn) * (columnWidth + rowGap)
```

The list outgrew the screen, so it scrolls:

```
viewTop    = listTop
viewBottom = contentBottom - 26u
content    = noteTop + noteLayout.getHeight() - viewTop
maxScroll  = max(0, content - (viewBottom - viewTop))
```

`canvas.save(); clipRect(left, viewTop, right, viewBottom); translate(0, -scroll);` … draw rows …
then `restore()`. The title above and the footer below stay put; only the rows move. Hit testing
undoes the translation by adding `settingsScroll` to `y` and rejecting taps outside
`[settingsViewTop, settingsViewBottom]` **except** for the header `BACK`, which is hit in screen
coordinates before the window gate.

A settings row is: label left, value right, a `<` and a `>` inside the plate, both real rects.
Tapping anywhere else in the row does nothing — deliberate, it stops a fat-fingered tap from
cycling a value.

```java
SETTING_KEYS  = { "lang","driver","res","gfx","fps","touch","sprint","log" };
SETTING_LABELS = 8 resource ids
SETTING_VALS   = 8 pipe-separated strings
SETTING_VAL_LABELS = 8 resource ids (0 = "use the values themselves")
LANG_NAMES     = 5 native language names
```

**These five arrays are index-parallel. All five must have the same length.** Adding a setting
means touching all five — see §11 for what happens when you don't.

`cycleSetting(idx, backwards)` reads the stored value, finds it in `SETTING_VALS[idx]`, and steps
by ±1 with wrap. Backwards is `(i - 1 + n) % n`; the `+ n` is not optional in Java.

---

## 9. The pad

`TouchPad` is a second self-drawn `View`, in the same register, over the running game.

- **Design frame: 2712x1220.** Geometry is authored in design pixels and multiplied by the view
  height (`DH = 1220f`). The game renders 2160x1220 inside 2712x1220, so the playfield is
  x 276..2448 with 264 px of black bar on either side. Author against the design frame, not the
  device.
- **Anchoring.** Each control declares a side (left/right) and an `ax` distance from that edge,
  so the cluster hugs the true screen edge on any aspect ratio instead of drifting.
- **Controls are data.** Each is a small record — kind (rect / ring), anchor, `ax`, `ay`, `w`, `h`,
  `rad`, key, label, icon. The stick is also a control, with mutable design-px geometry.
- **Pictograms are the game's own textures.** `assets/pad/*.png` (`PC_icon_head`, `weapon_Fist`,
  `weapon_HiddenBlade`, …), shipped in the APK. No hand-drawn icon set.
- **Editor.** Drag any control, save to JSON, restore. `DONE` saves and closes; `Back`, `Escape`
  and gamepad `B` cancel and close. The editor owns the Back key while it is open — that is a
  `dispatchKeyEvent` decision, not a UI one.
- **Fast run** is on the left stick at full deflection, gated by a settings toggle. It is stick
  state, not a button.

Rules that kept it honest: no Xbox face letters, every control named the way the game names it
(MEDS / BLADE / SWORD / FISTS, HEAD / PUNCH / GENTLE / FEET) with the matching weapon-wheel
pictogram beside the word, and the crest red as the only accent.

---

## 10. Surfaces we added that ProtoDroid does not have

These are ours, drawn in the same primitives or, where the content is a list, as real widgets.

- **Import page** — same page machinery, progress bar with GB/s and the current file, buttons swap
  to `CANCEL` while a copy runs.
- **Mod manager / Nexus browser** — `Ac2ModManagerDialog`, `Ac2NexusModsDialog`. These use
  `LinearLayout` + `ScrollView` and real widgets. Reason: they are lists with unbounded content,
  and a hand-drawn scroll list would have been a second, worse `RecyclerView`. The styling still
  comes from the palette so they do not look borrowed.
- **Cheat sheet** — `Ac2CheatSheet`, a full-screen `View` over the running game, same primitives:
  row plates, a close target, hold-to-confirm where a mis-tap would matter.
- **Driver packs** — a settings row plus an `ADD` action; the install is a zip, the picker is the
  platform file picker.

---

## 11. Traps — the ones that actually bit

| Trap | What happens | Fix |
|---|---|---|
| Layout cache not keyed on `u` | after a rotation or a window change, wrapped text keeps the old width and the note overflows | key every cached layout on `(width, top, text)` **and** `u` |
| Settings arrays drift | 9 values for 8 keys: `SETTING_VALS[i]` reads the wrong row or throws | assert equal lengths at class init |
| `place()` past `active[]` | `ArrayIndexOutOfBounds` inside `onDraw`, crash loop, no button to press | guard and return |
| Hit rects not reset | a control from the previous page stays tappable | `hit[i].setEmpty()` for all `A_COUNT` at the top of `onDraw` |
| Scrolled list hit test | taps land on the wrong row after scrolling | add `scroll` to `y`, and gate on view bounds |
| Text overflowing a plate | one long German string breaks the layout | `drawClippedText` with ellipsis, and check all five locales |
| Raw pixels | looks right on the dev phone, wrong everywhere else | grep the file for numeric literals in draw calls |
| Back key swallowed | `DONE` is the only way out of the editor, and it saves | handle Back explicitly, before the game sees it |

---

## 12. Starting fresh — build order

1. **Skeleton.** One `View`, `onDraw`, `postInvalidateOnAnimation`, empty pages. Nothing else.
2. **`u`, the palette, `cut()`, `place()`.** Verify with three rectangles and one plate.
3. **Frame and bands.** Header rule, hud tiles, content rect. Check 720p and a tablet before
   going further — this is where a wrong `u` shows up.
4. **Type helpers.** `configure`, `baselineOf`, `drawClippedText`, `wrap`.
5. **Main page.** Tiles, headline, status line, `SETTINGS` + `PLAY`.
6. **Settings page.** Parallel arrays, arrows, then the scroll window.
7. **Import page.** Progress, cancel.
8. **Input.** `actionAt()`, tap and key handling, `back()`.
9. **Backdrop.** Stills, cross-fade, scrims — last visual layer added.
10. **Pad.** Design frame, controls as data, hit order, then the editor.
11. **Overlays.** Cheat sheet and anything else drawn over the game.

Copy verbatim from the current tree: `unit()`, `cut()`, `place()`, `configure()`,
`baselineOf()`, `drawClippedText()`. Rewrite: palette values, page content, and anything that
names a feature.

---

## 13. Verifying on device

The build loop is `assembleDebug`, `adb install -r`, force-stop, launch, screencap. What to look
at, in order:

- the whole frame: nothing clipped at the edges, header rule straight
- both extremes of the backdrop: light art and dark art, same copy legible on both
- every settings row: arrow left steps back, arrow right steps forward, no wrap surprises
- scroll to the bottom of settings on the smallest layout you support
- all five languages: longest string in each label, note under the list, no overlap
- rotate the device once: `u` changes, cached layouts must not survive it
- pad: every control reachable, no overlap, editor drag, `DONE` saves, `Back` cancels

---

*Written from the code as it stands at v0.7.0. Every number above was read out of*
`Launcher.java`, `TouchPad.java` *and ProtoDroid's* `SetupView.java` *— not remembered.*
