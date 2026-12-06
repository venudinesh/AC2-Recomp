# Changelog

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

## 0.1.5-lazy — 2026-12-04
- **Redesigned AC2 On-Screen Touch Gamepad Layout (`TouchPad.java`)**:
  - Replaced the generic Xbox circle overlay with an AC2-native puppeteering touch layout:
    - **Left side**: `PAUSE` (`START`), `MAP` (`BACK`), `CAM` (`RS` / Parkour Mode), `CONFIRM` (`A`), vector crosshair target-lock (`LT`), and double-ring left analog stick.
    - **Right side**: quick-weapon bar (`MEDS` / `BLADE` / `SWORD` / `FISTS` mapped to D-pad), utility row (`INV` = `RB`, `MOVIE` = `LS`, `CENTER` = `LB`), and lower-right puppeteering cluster (`PROFILE` High-Profile toggle = `RT`, `HEAD` = `Y`, `PUNCH` = `X`, `GENTLE` = `B`, `FEET` = `A`), plus free-screen camera drag.

## 0.1.4-lazy — 2026-12-04
- **SELinux-Safe Auto-Turnip Detection for Adreno 6xx/7xx (`android/native/vk_driver.cpp`, fixes #2)**:
  - On Android 13/14+ OEM ROMs (such as Realme UI / ColorOS on Realme GT Neo 3T Snapdragon 870 / Adreno 650, OnePlus, Xiaomi, Samsung), SELinux blocks reading `/sys/class/kgsl/kgsl-3d0/gpu_model`, causing `Auto (Turnip)` to fall back silently to the broken stock Qualcomm Vulkan driver (flat gray environment, black face/mouth depth patches, blurry CPU DXT fallback textures).
  - Added a universal SELinux-safe system `libvulkan.so` `vkGetPhysicalDeviceProperties` probe (`vendorID == 0x5143` Qualcomm + `"Adreno ... 6xx/7xx"`) whenever kgsl sysfs is unreadable, while keeping Adreno 8xx and non-Qualcomm GPUs on the System driver.
  - Also logs the detected GPU model & chosen Vulkan driver directly into `ac2recomp.log` (`Copy Log`) for instant diagnostics.

## 0.1.3-lazy — 2026-12-04
- **Vortex-Style Android Mod Manager & Nexus Mods Hub (ported from Skyrim SE64 Android)**:
  - Added full in-app **Mod Manager** (`Ac2ModManagerDialog`, `Ac2ModCatalog`) accessible directly from the Launcher (`MODS` button with active mod badge, localized EN/DE/FR/IT/ES): supports `.CT`, `.zip`, `.forge`, `.asi`, and folder imports, priority load order (`▲`/`▼`), Profiles, Deploy/Purge, Conflict & VFS inspector, and per-script/option toggles (`Scripts .CT` tab).
  - Added built-in **★ Nexus Mods Hub & Direct Downloader** (`Ac2NexusModsClient`, `Ac2NexusModsDialog`, `nxm://assassinscreedii/...` deep-link handler): curated AC2 essentials led by **#132 Definitive AC2 Parkour Mod**, Trending/Updated/New feeds, direct Mod-ID/URL lookup, optional API Key for 1-tap Premium CDN downloads, and an integrated Nexus Browser WebView that catches Free/Slow/Manual downloads automatically.
- **Native On-Device Cheat Engine `.CT` AutoAssembler Engine & Virtual Mod VFS Overlay (`jit/src/ce_table.rs`, `runtime/src/k32_file.c`, `runtime/src/core.c`, `runtime/src/thread.c`)**:
  - Clean-room XML `.CT` parser + 2-pass x86-32 AutoAssembler powered by `iced-x86::Encoder` that assembles `[ENABLE]` scripts directly into a 4 MiB guest code-cave arena and patches guest PE hooks before `ac_jit_init` (with separate mod-salted ARM64/x86-64 JIT disk cache keys so vanilla and modded profiles never collide).
  - Added `SSE_HADDPS`/`HADDPD`/`HSUBPS`/`HSUBPD` lowering in `jit/src/mmx.rs` + `lower_fp.rs`.
  - Clean-room virtual `"EaglePatchAC2.asi"` `PadProxyPC::Update` bridge + live 16-button XInput sync (`buttonA..buttonRS`) so **Definitive AC2 Parkour Mod (`Definitive_AC2_v10.CT`, Nexus #132)** works out of the box with both physical controllers and on-screen touch controls — zero PC Cheat Engine or external DLLs required.
  - Non-destructive VFS file overlay (`<userDir>/mods/deployed/`) checked ahead of base game files for `.forge` / `Videos/` / `SoundData/` / `Resources/` overrides.
  - **Verified live on both Host x86-64 Lazy JIT and iPlay 60 Mini Turbo ARM64 (Snapdragon 6 Gen 1 / Adreno 710, Turnip Vulkan 1.4.335)**: **42 / 42** AutoAssembler scripts (**294** hooks, 392 KB code caves, 179/179 Cranelift-compiled cave functions, 16/16 live XInput button symbols) assembled and ran cleanly with **0** errors.

## 0.1.2-lazy — 2026-12-04
- **Bundled Mesa Turnip v26.0.0-R8 GMEM + `libadrenotools` for Qualcomm Adreno 6xx/7xx (`android/native/vk_driver.cpp`)**:
  - Live hardware testing on **iPlay 60 Mini Turbo (Snapdragon 6 Gen 1 / Adreno 710, driver `512.615.84`)** uncovered severe GMEM binning / tile-duplication & UI static-noise artifacts in Qualcomm's proprietary Vulkan 1.1 driver under DXVK 1.9 (reproduced identically in both AOT and Lazy JIT builds).
  - Bundled BSD-2-Clause `libadrenotools` + open-source MIT **Mesa Turnip v26.0.0-R8 GMEM** (`libvulkan_turnip.so`, Vulkan 1.4.335, with Adreno 710/720 descriptors) into the clean-room Lazy JIT APK (`7.9 MB`, **0** lifted game symbols, 16 KiB ELF alignment).
  - `AC_VK_DRIVER=auto` (default) detects `Adreno6*`/`Adreno7*` via `/sys/class/kgsl/kgsl-3d0/gpu_model`, probes `vkEnumeratePhysicalDevices` (`count > 0`) for guaranteed safe fallback to the system Vulkan driver on any unsupported GPU, and switches `AC_VSYNC=0` (MAILBOX) on Turnip while leaving Adreno 8xx (Odin 3) and non-Qualcomm GPUs on the System driver with `AC_VSYNC=1`.
  - Added **Vulkan Driver** (`Auto (Turnip) | Turnip | System`) selector to Launcher Settings in EN/DE/FR/IT/ES; bumped `versionCode = 3`, `versionName = "0.1.2"`.
  - **Verified live on hardware (iPlay 60 Mini Turbo, Snapdragon 6 Gen 1 / Adreno 710, Android 14)**: Auto-selects `Turnip Adreno (TM) 710 (Driver 25.99.99, Vulkan 1.4.335)`, completely eliminating all UI/bloom/3D tile-duplication artifacts; full end-to-end Lazy JIT cold + warm cache boot (25,617+ cached ARM64 functions) through SteamStub 3.1, Bink cinematics (27–29 fps with audio), Animus 2.0 Title Screen, Main Menu, Story Mode, and real-time 3D Abstergo gameplay.

## 0.1.1-lazy — 2026-12-03
- **Clean-Room On-Device x86-32 → ARM64 Cranelift Lazy JIT Edition (`jit/`)**:
  - Builds a **4.0 MB** clean-room ARM64 Android APK (`out/AssassinsCreed2-Android-0.1.1-lazy.apk`, **0** lifted game symbols, 16 KiB ELF `LOAD` alignment `0x4000`, `apksigner verify` PASS) requiring **zero** game files at build time (`./build.sh --lazy` and GitHub Actions workflow `.github/workflows/build-lazy-apk.yml`).
  - Rust `iced-x86` + Cranelift ARM64/x86-64 JIT backend with native 128-bit NEON SIMD, full x87 FPU + MMX, dead-flag elimination, return-address-matching trampoline for jump tables/tail calls/C++ EH (`eh_table.inc`, 250 wrappers), and on-device JIT of `binkw32.dll`.
  - Integrates transparently with the SteamStub 3.1 in-memory `.text` unpacker (excluding `.bind` from code bounds so `code_lo..code_hi` stays tightly within `.text` `0x00401000..0x01CA5000`).
  - Strict W^X arena (`mmap RX -> RW -> RX` + ARMv8 icache flush) with persistent ASLR-safe relocatable disk cache (`acjit-v1`).
  - Updated localized Launcher UI (EN/DE/FR/IT/ES) with `Lazy JIT` subtitle badge, live on-device compile/cache progress (`Lazy JIT: X compiled · Y cached`), **Clear JIT Cache** with size readout, and **Copy Log (100 Lines)**.
  - Verified end-to-end on unmodified Steam `AssassinsCreedIIGame.exe` + `binkw32.dll`: Boot #1 cold JIT compiled **25,436** functions (46.9 MB cache) through SteamStub 3.1 unpack, CRT, Orbit R2 + ServerBox, DirectSound, DXVK D3D9, `UBI_LOGO.bik`, `Warning_Disclaimer.bik`, and Animus 2.0 Title Screen; Boot #2 warm cache loaded all **25,436** functions cleanly at **55.9–57.3 fps** during Bink playback with audio (`mix peak 0.166`).
  - AArch64 cross-codegen sweep compiled all **25,465 / 25,465** reached functions (`25,300` EXE + `165` `binkw32.dll`) to **35.7 MB** native ARM64 machine code in **22.09 s** (**0** errors); Rust unit tests **2/2 PASS**.

## 0.1.1 — 2026-12-03
- **Flash UI / Textbox & Thumbnail Fix (`pcrecomp` patch `0028`)**:
  - `fcom`/`fcomp`/`fucom`/`fucomp`/`fcompp`/`fucompp`/`ftst` now write only the x87 FPU status word (`_fpu_cmp`) without clobbering CPU `EFLAGS` (`_flag_state`/`_flag_k`). Previously, MSVC schedules placing `fucomp` between an integer `cmp` and `jcc` caused Flash's `_width` vs `_height` dispatcher (`sub_017F6460`) to misroute `_width` assignments into the `_height` branch—stretching dynamic textboxes (`SUBJEKT 16/17`, HUD prompts, save dates) vertically and squishing savegame thumbnails (`64×192` → full 16:9).
  - Also routes Capstone's `fcomip`/`fucomip` mnemonics to `simd_comi_eflags`.
- **Extra Function Catalog (`91` functions)**:
  - Added the 2 remaining relocation-referenced `.text` functions (`0x01034500`, `0x00C14210`), fixing the post-birth `ICALL to unresolved guest VA 01034500` crash.

## 0.1.0 — 2026-12-03
- Initial build-it-yourself Android (arm64) static recompilation port of **Assassin's Creed II (PC, Steam)**:
  - **SteamStub 3.1 support**: transparent AES-256-CBC `.text` decryption at lift time (`tools/unpack_steamstub.py`) and runtime (`runtime/src/steamstub.c`, `loader.c`) so the user's unmodified `AssassinsCreedIIGame.exe` runs directly.
  - **Static lift (`pcrecomp lift32`)**: 294,302 main-EXE functions + 89 extra jump-table functions + 250 C++ EH try-block wrappers + lifted `binkw32.dll` (684 functions / 72 exports), 0 lift failures.
  - **Offline Ubisoft Orbit R2 + ServerBox (`runtime/src/ac2_orbit.c`)**: all 22 `MgOrbitdll*` exports, local savegames (`Saves/<prod>/<id>.sav`), and virtual ServerBox named pipe resolving active `MissionStepScene`, `MissionStepCoordinator`, and `MissionStepWhiteRoomActivator` subscribers (`CompletedOutput` / `FailureOutput`) to avoid Animus white-screen stalls.
  - **Lifter & D3D9 fixes**:
    - Patch `0027` (`or`/`xor` + ordering `jcc` lifting) fixing signed 64-bit `_alldiv`/`_allrem` and Main Menu Flash UV corruption.
    - Synchronous D3D9 occlusion queries enabled by default (`AC_SYNC_QUERY=0` to opt out) eliminating movement flicker in 3D scenes.
    - `GetModuleFileName` / `GetModuleHandle` reporting `AssassinsCreedIIGame.exe` and Wwise `CoCreateInstance` / APC file I/O support.
  - **Android app (`ch.plum.ac2recomp`)**: Vulkan 1.1+ via DXVK 1.9.2b native, AAudio output, Xbox/gamepad & touch controls, in-app game data importer.
