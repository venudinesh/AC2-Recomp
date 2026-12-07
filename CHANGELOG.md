# Changelog

## 0.7.0 - 2026-12-06

Upstream intake. Three releases from zwaetschge landed on top of our tree; the cheat
subsystem, the driver packs and the pad work all survived the rebase.

- **Inherited from upstream v0.1.8-lazy**: dead-at-RET EFLAGS elimination and acjit-v4
  codegen. ARM64 output across all 25,465 swept functions drops 49.95 MB to 35.55 MB
  (-28.8%), JIT compilation drops 40.6 s to 29.8 s, warm steady-state goes 32.8 to 54.1 fps.
- **Inherited from upstream v0.1.7-lazy**: priority-ordered guest machine lock and a wider
  AAudio ring buffer, which ends the DirectSound crackle and cutscene delay on Adreno 6xx and
  Mali; a zero-allocation sub-rect DXT1/3/5 decoder for Mali GPUs; native NEON lowering for
  MINPS/MAXPS/CMPPS and pack-unpack, XMM SSA liveness and inline x87.
- **Inherited from upstream v0.1.6-lazy**: Launcher resolution selector (Native/900p/720p/540p)
  and Lazy JIT fast calls.
- **Kept from our tree**: installable Vulkan driver packs (AC_VK_DRIVER_DIR, AC_VK_DRIVER_LIB),
  fast run on left stick, scrollable Settings with both arrows as real targets, pad editor Back
  cancels, offline cheat sheet, .CT mod pipeline.
- **Reconciled**: both trees grew a graphics setting called gfx. Upstream's quality preset
  (In-game/High/Medium/Low, seven ini keys plus the first-boot widescreen fix) wins; Ac2Settings
  no longer writes its own quality keys, so one code path owns them.
- mem.c now gates MADV_HUGEPAGE behind more than 6.5 GB of RAM, so 6 GB devices stop having
  level loads killed by the Low Memory Killer.
- **The engine-side gains above are source, not yet bytes.** `libacrecomp.so` is built
  separately from `gen/` plus `third_party/pcrecomp` and `third_party/libadrenotools`, none of
  which live in this checkout. The APK built here carries the previous native library, so the
  playable binary is unchanged until `tools/build_android_so.sh` (or `build.sh` in Docker) is run
  on a machine that has them. The Java, resource and launcher changes below are in the APK.
- The JIT cache key moved to acjit-v4, which invalidates every warm translation from 0.6.0.
  Cheat tables therefore cannot be shadowed by a stale unpatched function on first boot.

## 0.6.0 - 2026-12-06

The cheat sheet comes back, rebuilt offline end to end. No remote tables, no downloaded
addresses: every offset in this build was read out of the running process on the device.

- **GOD MODE** holds health at the pool maximum by writing +0x5C, never above it, so the bar
  does not overflow. The damage field +0x58 was confirmed with an on-device probe first.
- **FLORINS** finds the player money container by walking the player object graph three links
  out and caching the result, re-finding only when the cached address stops validating. Bound
  at 15 to 999999 on device 8d220adb and held.
- **MARK SPOT / GO TO SPOT** saves and restores a world position, verified at 16.70 -77.80 0.87.
- **Field probe** dumps the live object layout, so a new offset is established from the device
  rather than guessed.
- All memory work runs on one daemon thread; the UI only sets flags and reads a volatile
  snapshot. Guest addresses are reached through /proc/self/mem with the arena found by scanning
  /proc/self/maps for a mapping whose +0x400000 holds a valid PE.

## 0.5.0 - 2026-12-06

Three changes, one of them a removal.

- **The cheat sheet is gone.** Panel, engine, memory reader and the florin chip that opened it are
  deleted - 1,419 lines across five files - so the pad carries one chip again, the gear. The mod
  manager's *Scripts (.CT)* tab is untouched: that is the mod format, not the sheet.
- **The pad editor's Back key was swallowed.** In game, Back was handed to the engine as ESC and
  the editor stayed open; DONE was the only exit, and it saves. Back now owns the key while the
  editor is up: it closes and cancels, dropping unsaved drags and restoring the stored layout.
  Verified in game: dragged FISTS to the bottom edge, pressed Back, pad came back with FISTS at
  400,330 and the title screen never saw the ESC.
- **The `‹` arrow stepped forwards.** The direction was guessed from which half of the row the
  finger landed in, and both arrows sit in the right-hand group, so `‹` and `›` did the same
  thing. Each glyph is its own hit target now. Verified: `‹` on Language took English to Español,
  `›` took it back; `‹` on Graphics profile took high to medium.
## 0.4.9 - 2026-12-06

Second read-through, this time of the code the first pass did not open: the editor, the mod
deployer, the memory reader and the keyboard bridge. Twelve fixes.

- **A layout edited in Settings never reached the game.** The settings page edits a TouchPad of
  its own; the pad the game draws was built in onCreate and nothing re-read the store, so the new
  geometry only appeared after the app was killed. reloadLayout() runs on close now. Verified:
  moved LOCK-ON to the stick in Settings, pressed PLAY, it drew there in the running game.
- **The mod overlay was deployed on the UI thread at PLAY.** ensureDeployedQuiet() copied every
  enabled mod and parsed every .CT inside a button press. It runs on a worker behind *Preparing
  mods*, and the start waits for it.
- **Rumble crashed the process on Android 10 and 11.** InputDevice.getVibrator() is API 31 and
  minSdk is 29; the NoSuchMethodError is an Error, so catch (Exception) missed it. Guarded.
- **The memory reader could read the wrong offset.** RandomAccessFile carries the file position,
  and the 5 Hz freeze thread and the scan thread seeked it independently: a scan could filter a
  chunk read from elsewhere, bind an address that was not the object, and freeze-write it. One
  lock over every accessor now.
- **The cheat sheet crashed if a finger drifted off CLOSE onto a row** - key was null in the tap
  comparison. Guarded.
- **Remove installed drivers deleted every pack on one tap**, unlike purge next door. It asks now.
  Verified: "Remove all 2 installed driver packs?"
- **A dropped Nexus download left its .part behind** for good - the same bug fixed in GameImporter
  and missed here. Deleted on any failure.
- **Forward delete deleted backwards**, and most punctuation never reached the game at all:
  deleteSurroundingText(after) sent a backspace, and type() mapped only letters, digits, space,
  dot and dash. The US-layout printable set maps now; anything else is logged, not dropped in
  silence.
- **Tapping IMPORT during a copy hid the progress bar and CANCEL** while the copy kept running.
- **A resumed ZIP import under-counted its progress**: files already present skipped ahead without
  adding their size.
- **A provider-supplied display name was used as a path component** with no .. check, unlike
  extractZip.
- **Assassin2.ini was still normalised**: one EOL was chosen from "contains CRLF" and applied to
  every line, so a mixed-ending file was rewritten. Each line keeps its own ending. Verified:
  pushed a 50/50 CRLF/LF ini (63/63), set the profile to high, the write kept 63/63 and the size;
  the game then rewrote it to LF itself, which is the engine, not us.

## 0.4.8 - 2026-12-06

A read-through of the whole app: twelve fixes, each re-checked on the POCO F6.

- **Settings footnote followed the wrong language**: the note was laid out once per width and
  position, and a language change moves neither, so the paragraph stayed English under a French
  header. The cache key is the text itself now.
- **set_gfx and set_gfx_vals existed only in English**: 91 keys in values, 89 in each translation,
  so four locales showed "Graphics profile - low" between translated rows. Added, together with
  driver_importing; all five files are at 92 keys.
- **Driver install and remove reported nowhere**: the notice was only painted on the main page, so
  the answer to a button on the settings page was invisible until the player walked back. The
  settings footer shows it now, falling back to SAVED.
- **Driver unpack ran on the UI thread**: up to half a gigabyte of zip reads inside
  onActivityResult, an ANR waiting for a big or slow pack. It runs on its own thread and posts
  the result, like every other import in the app.
- **Filesystem walks inside onDraw**: the surface redraws every frame, and the settings page asked
  for the installed packs (two directory scans) and the JIT cache size (recursive walk) per frame.
  Both are cached now, invalidated on install/remove/clear and on page entry.
- **Ac2Drivers refused legitimately named ICDs and never checked the ABI**: libvulkan.so was on
  the never-the-driver list and the match was a prefix, so packs naming their ICD exactly that
  failed. The list holds only the adrenotools and GL sidecars now, and every candidate must be an
  AArch64 ELF, so an x86_64 pack is refused at import instead of failing at boot.
- **Assassin2.ini was rewritten with LF and lost its final newline** while the class promised every
  other line stayed byte-identical. Endings and the trailing break are preserved; the write still
  touches only the seven graphics keys.
- **Cancelled imports left .part files**: a cancelled 5.8 GB import could leave gigabytes behind.
  The partial file is removed on any failure.
- **place() could overflow the action arrays**: active[activeCount++] with no bound, which would
  have been an AIOOBE inside onDraw - a crash loop, not a missing button.
- **Back was swallowed on the import page**: the copy runs on its own thread, so leaving the page
  only stops watching it; CANCEL was the only way out.
- **A bare .so import was named libvulkan_libvulkan_*.so**; it keeps its own file name.
- README screenshots retaken on 0.4.8, in English.

## 0.4.7 - 2026-12-06
- **Installable Vulkan driver packs (`Ac2Drivers.java`, `Launcher.java`, `MainActivity.java`)**:
  Settings -> *Install Vulkan driver (zip)* takes the pack as the archive it ships in - Turnip,
  Adreno or any other Vulkan ICD - and unpacks it whole under `files/drivers/<name>/`, keeping the
  pack tree (ICD json, vendor blobs, licence) so a driver that wants a file beside itself finds it;
  the library to open is picked out of the tree. Every installed pack becomes its own value on the
  Vulkan driver row (`Auto / Turnip / System / <pack name>`), so three packs are three choices;
  *Remove installed drivers* wipes the store and drops back to Auto. `startGame()` publishes
  `AC_VK_DRIVER_DIR` + `AC_VK_DRIVER_LIB`; a pack deleted while selected launches Auto instead of a
  dead ICD path. Verified on POCO F6 with three packs: run log `Vulkan driver: Mesa Turnip
  (`Turnip Adreno (TM) 735`)` on each, clean title screen, no FATAL.
- **Pad layout editor from the launcher (`TouchPad.setOnEditFinished`, `MainActivity.openPadEditor`)**:
  Settings -> *Control layout* opens the pad on an opaque black floor without starting the game -
  drag to move, pick then size, hide, reset, done saves - and it edits the active set (game or menu).
- **Pad prompts cut from the game own HUD textures**: the weapon slots use AC2 `weapon_*` map art and
  the remaining prompts the `PC_icon_*` button glyphs, extracted from the game textures, shipped in
  the APK and drawn as bitmaps. Hand-drawn glyphs are gone; a missing asset leaves the plate blank.
- **Fast run on the left stick**: pushing the stick forward holds RT, with separate engage (0.78) and
  release (0.62) thresholds so it cannot chatter at the edge; settings toggle, game mode only, and a
  held press is never removed.
- **Settings page scrolls**: clip + translate with drag, hairline thumb, scroll reset on entry, so the
  note at the bottom is reachable; row taps are offset by the scroll.
- **Back button in Settings**: the settings scroll window rejected every tap above the list before
  the header hit rects were consulted, so *Back* was live-looking and dead; it is now tested in screen
  coordinates first.
- **Graphics profile on the start screen (`Ac2Settings.java`, `Launcher.java`, `MainActivity.java`)**:
  a graphics change made in the game's own Options tab never reached `Assassin2.ini`. Measured on the
  device: with the game running, the shadow slider moved 3/3 → 2/3 on screen, and the file's mtime
  stayed at the launch write (`15:23:06`) with `ShadowQuality=2` untouched — through confirming the
  value, through leaving the tab, through returning to the game. The game writes that ini only when
  it shuts down itself; on a phone the process is killed (Back, swipe away, low-memory killer), so
  the shutdown write never runs and the next launch reloads the old values.
  - `Ac2Settings.apply(profile, userDir)` rewrites only the keys of the chosen profile inside
    `[Graphics]` of the profile's `Assassin2.ini` — every other line, section and its order stay
    untouched, so keyboard bindings and the detected adapter block survive.
  - Profiles: `keep` (no write), `low`, `medium`, `high`. Values are the file's own 0-based
    encoding — the Options tab shows them as `N/4` and `N/3`, so `3` in the file is `4/4` on screen.
  - The write happens in `startGame()` before `nativeStart`, so the image reads the profile it was
    given. Verified: app wrote the `low` profile at `16:05:15.061`, the game rewrote the same file a
    second later at `16:05:16.642` and the values came back unchanged — the engine reloads them
    rather than replacing them with its own defaults.
  - The file was also unreachable from outside: `adb shell` and `run-as` cannot write it on this
    build (FUSE returns `Permission denied` for `runas_app` under `/storage/emulated/0`, and the
    `Ubisoft/` folder is `drwxr-s---`, so a temp-file write like `sed -i` fails too). The app owns
    the path, which is why the writer lives in the app rather than in a shell step.

## 0.4.5 - 2026-12-06
- **Auto-nav row (`Ac2Cheats.java`, `MainActivity.java`)**: the prologue has no health object and no
  wallet, so the scan cannot be validated there and every corridor had to be walked by hand with
  injected swipes. A scripted walk needs a *held* axis, and an injected swipe only yields one
  pointer position per event, so the pad now exposes a code path that writes the touch-pad XInput
  slot and pushes it — the same slot a thumb drives.
  - `MainActivity.stick(lx, ly, rx, ry, buttons)` writes straight into the touch-pad slot.
  - `Ac2Cheats` gained `KIND_NAV` and a `pos()` reader: three floats at RVA `0x1E111C0` are the
    live world position of the tracked transform. Measured on the device — one stick-length of
    walking moved them from `-102.37 9.09 1.61` to `-98.42 8.96 1.61`. The dword one word earlier
    (`0x1E111B4`) is a scene-node pointer, and that node sits at the origin with an identity
    matrix, so it is not the position and reading it was the wrong guess.
  - `navTick()` walks forward, samples the position every 1.2 s, and swings the camera for 0.8 s
    whenever the probe moves under 0.5 world units — a wall, a pillar, a corner. The sweep keeps
    one direction for four stalls so a corner is followed round, then reverses so a dead end is
    escaped instead of leaned on.
  - The row never persists its on-state; a walk that armed itself at launch would take the pad out
    of the player's hands before the launcher was gone.
- Trace cadence tightened to 2 s so a stale bind and a stalled walk both name themselves quickly.

## 0.4.4 - 2026-12-06
- **Cheat engine rebuilt around a value-diff scan (`Ac2Cheats.java`)**: the published AC2 cheat
  tables do not address this build. Their god-mode aob is absent from the image, and both of their
  static slots hold unrelated objects, because health and money are script-owned classes whose
  instances only exist in containers created after load.
  - Removed the static pointer chain, `resolve()`'s walk, `probe()`, `hunt()`, `manager()`,
    `wallet()` and `rowsScan()`.
  - A cheat now carries an absolute guest address plus the offset of its value inside the object.
  - `healthShapes()` sweeps every committed guest window for the shape the damage routine at
    `0xC24190` actually uses: `[+0x58]` hp, `[+0x5C]` max, `[+0x60]` floor, `[+0x74]` flag byte.
  - `moneyRows()` sweeps for the wallet row shape read at `0x8FDA40`: `[+0x08]` currency id,
    `[+0x10]` amount.
  - `scanHealth()` / `scanMoney()` narrow that candidate set across holds (health must drop, the
    pool must still read as healthy; florins must change), and bind the single survivor.
  - `bindAbs()` persists the address in `cheat_abs_<id>` / `cheat_field_<id>`, so the scan is paid
    once rather than once per launch.
  - `objectOk()` re-checks the bound address every tick; a level load frees the object, the bind
    drops itself and the row goes back to `NO SIGNAL` instead of writing into recycled memory.
- **Panel sub-line** now reports the scan state: `N CANDIDATES / TAKE DAMAGE / HOLD`,
  `N LEFT / DO IT AGAIN / HOLD`, `LOST IT / HOLD TO RESCAN`, `NO HEALTH OBJECT YET`.
- **Fixes**: a bind no longer re-runs `fieldOf()` after `abs` was already computed; the health
  filter no longer compares `[+0x5C]` against itself; heavy work stays on the `ac2-cheat-dump`
  thread so the pad keeps drawing.
- `docs/CHEATS.md` rewritten with the verified shape tables and the device loop.

## 0.1.8-lazy — 2026-12-05
- **Lazy JIT Dead-at-RET EFLAGS Elimination & `acjit-v4` Codegen Optimization (`jit/src/lower.rs`, `jit/src/cache.rs`)**:
  - Verified across the entire `AssassinsCreedIIGame.exe` + `binkw32.dll` binary that zero `CALL` sites read arithmetic EFLAGS after `RET` (Win32/MSVC x86-32 ABI); marked arithmetic EFLAGS dead at `RET` while keeping external tail jumps conservatively flag-preserving.
  - Eliminates prologue/epilogue EFLAGS pack/unpack instructions and dead flag (`PF`/`popcnt`, `AF`, `OF`, `CF`, `SF`, `ZF`) calculations across ~99% of guest functions and unlocks full dead-flag removal after fused `LastCmp` (`CMP`/`SUB`/`TEST`/`UCOMI*`/`FCOMI*` + `Jcc`/`SETcc`/`CMOVcc`/`FCMOV*`) comparisons.
  - Reduces total ARM64 code size across all 25,465 swept functions from `49.95 MB` (`v0.1.6-lazy`) / `40.41 MB` (`v0.1.7-lazy`) down to **`35.55 MB`** (`-28.8%` vs `v0.1.6-lazy`, `-12.0%` vs `v0.1.7-lazy`, 0 errors) and speeds up on-device JIT compilation by **26.5%** (`40.57 s` → `29.82 s`), boosting warm host steady-state FPS by **+65%** (`32.8 fps` / `26.5 ms` → `54.1 fps` / `16.7 ms` even under CPU lavapipe).
  - Enabled `has_sse3`/`has_ssse3`/`has_sse42` on the x86-64 debug host ISA so Cranelift lowers native SIMD shuffles without `LibCall(X86Pshufb)`.

## 0.1.7-lazy — 2026-12-05
- **DirectSound Audio Stutter & Cutscene Delay Fix (`runtime/src/core.c`, `runtime/src/thread.c`, `runtime/src/ac_dsound.c`, `gfx/d3d9/d3d9_glue.cpp`, fixes #4)**:
  - Made the cooperative guest machine lock (`tm_machine_lock`) **priority-ordered** using Win32 `SetThreadPriority()`, so DARE audio streaming threads immediately preempt lower-priority worker threads instead of starving during heavy 3D frames.
  - Released the guest machine lock across Vulkan swapchain `Present()` and ensured a cooperative yield every frame even when below the FPS target.
  - Raised the AAudio ringbuffer floor to ≥ 32 ms (`max(burst * 6, 1536)` frames) and DirectSound's write-cursor safety margin from 10 ms to 20 ms to eliminate crackling/repeated audio chunks on Adreno 6xx and Mali devices.
- **Launcher Graphics Quality Presets & First-Boot Widescreen Fix (`Launcher.java`, `MainActivity.java`, `jni_main.c`, `android_wsi.cpp`, addresses #3, #4, #5)**:
  - Added **Graphics quality** (`In-game | High | Medium | Low (Performance)`) in Launcher Settings (EN/DE/FR/IT/ES), syncing `EnvironmentQuality`, `TextureQuality`, `ShadowQuality`, `ReflectionQuality`, `CharacterQuality`, `PostFX`, and `MultiSampleType` in `Assassin2.ini` while keeping `In-game` edits intact.
  - Creates `Assassin2.ini` at the exact device aspect ratio on first launch and removes legacy 5:4 `1280×1024` fallback modes from `android_wsi.cpp` so widescreen phones never stretch `1280×1024`.
- **Fast Zero-Allocation CPU DXT1/DXT3/DXT5 Fallback for Mali GPUs (`gfx/d3d9/dxt_decode.h`, `d3d9_locks.inc`, `d3d9_bridge.cpp`, addresses #5)**:
  - Replaced the allocating full-surface scalar DXT decoder with a zero-allocation sub-rect decoder (`decodeDXTRectInto`) writing pre-packed `uint32_t` RGBA8 pixels directly into the native D3D9 surface with exact multiply-shift reciprocals (no division in hot loops) and branchless unrolled 4×4 interior blocks.
  - Rate-limited `"CPU DXT fallback texture"` log output to eliminate hundreds of synchronous `fflush()` disk stalls during streaming on Mali-G57.
- **Lazy JIT ARM64 NEON, XMM/Flags SSA & Inline x87 Optimization (`jit/src/`, `acjit-v3` cache, addresses #3, #4, #5)**:
  - Lowered `MINPS`, `MAXPS`, `MINPD`, `MAXPD`, `RCPPS`, `RSQRTPS`, `CMPPS`, `CMPSS`, `PUNPCKLQDQ`/`UNPCKLPD`, and `PUNPCKHQDQ`/`UNPCKHPD` natively to Cranelift/NEON instead of falling back to C `SseOp` helpers in Havok physics and Scimitar skinning.
  - Added per-function XMM SSA register liveness tracking, dead entry-flag elimination, and inline x87 FPU lowering (`ac_jit_fp_recenter`) to cut guest CPU overhead across Adreno 6xx/7xx and Mali devices.

## 0.1.6-lazy — 2026-12-05
- **Render Resolution Selector in Launcher Settings (`Launcher.java`, `MainActivity.java`, `jni_main.c`, `android_wsi.cpp`)**:
  - Added **Resolution** (`Native | 900p | 720p (Balanced) | 540p (Performance)`) in Launcher Settings (localized EN/DE/FR/IT/ES), preserving each device's exact aspect ratio (e.g. `1280×720` / `960×540` on 16:9 handhelds like AYN Thor Max, `1600×720` on 20:9 phones) with zero stretching or black bars.
  - Presents directly via `ANativeWindow_setBuffersGeometry` (Android Hardware Composer upscaling with zero extra GPU blit), updates DXVK `getCurrentDisplayMode`/`getDesktopCoordinates`, keeps touch/mouse coordinates aligned, and syncs `DisplayWidth`/`DisplayHeight` in existing `Assassin2.ini` profiles.
- **Lazy JIT CPU Performance Pass (`jit/src/`, `acjit-v2` cache)**:
  - Added inline probe-0 fast-path dispatch for direct and indirect `CALL` instructions via `HelperId::MainTableSlots` (eliminating `ac_jit_call` / `OnceLock` / `run_loop` overhead on ~98% of guest calls), helping stabilize 30 fps on handhelds and mid/flagship SoCs.
  - Added native Cranelift / ARM64 NEON lowering for hot SSE vector ops (`SHUFPS`, `SHUFPD`, `PSHUFD`, `UNPCKLPS`/`PUNPCKLDQ`, `UNPCKHPS`/`PUNPCKHDQ`, `CVTPS2PD`, `CVTPD2PS`, `CVTDQ2PS`) and batched W^X slab loading for much faster warm-cache startup.
- **Low-RAM Memory Fixes (`runtime/src/mem.c`, `android/native/jni_main.c`)**:
  - `VirtualFree(..., MEM_DECOMMIT)` now returns decommitted host pages immediately via `madvise(MADV_DONTNEED)` and disables THP + enables adaptive DXVK low-RAM limits on ≤ 6 GB devices.
