# Assassin's Creed II (PC) – Android port

The PC version of **Assassin's Creed II** as a native Android app (arm64), playable offline with
local savegames. Two editions are supported from the same codebase:

- **Lazy JIT Edition (Recommended — Direct APK, no PC build required):** Download the clean-room
  APK (~8 MB, **zero** copyrighted game code or assets, includes bundled MIT Mesa Turnip v26.0.0-R8
  for Adreno 6xx/7xx GPUs) from [Releases](https://github.com/venudinesh/AC2-Recomp/releases)
  or build it with `./build.sh --lazy`. Import your legally owned **PC Steam Assassin's Creed II**
  folder or ZIP in the launcher; SteamStub 3.1 decrypts transparently in memory and an on-device
  Rust `iced-x86` + Cranelift ARM64 JIT compiles encountered x86 functions from
  `AssassinsCreedIIGame.exe` and `binkw32.dll` into a persistent ASLR-safe cache (`acjit-v1`).
- **Expert AOT Edition (Build it yourself):** Ahead-of-time static recompilation (`./build.sh
  "/path/to/Assassin's Creed 2"`) translates all 294,302+ x86 functions to C and compiles them
  natively for ARM64 with Clang `-O1`/`-O2` + register-ABI + ThinLTO for maximum performance.

In both modes a custom Win32 runtime replaces kernel32/user32/Winsock/DirectInput/XInput/DirectSound/
Orbit R2, Direct3D 9 runs on Vulkan through DXVK-Native, and audio goes through AAudio. No emulator,
no Wine, no Box64. *Assassin's Creed* is a trademark of Ubisoft; this project is not affiliated with
or endorsed by Ubisoft or Valve.

*Deutsche Version: [README.de.md](README.de.md)*

## Screenshots

<table>
  <tr>
    <td width="50%"><img src="docs/images/abstergo-lab.jpg" alt="Desmond and Lucy in the Abstergo laboratory on the AYN Odin 3"><br><sub>Abstergo laboratory on the AYN Odin 3 (real-time 3D gameplay)</sub></td>
    <td width="50%"><img src="docs/images/animus-console.jpg" alt="Desmond and Lucy at the Animus console"><br><sub>At the Animus console with Lucy</sub></td>
  </tr>
  <tr>
    <td width="50%"><img src="docs/images/subject16-wall.jpg" alt="Subject 16 Eagle Vision wall in Abstergo"><br><sub>Subject 16's glowing Eagle Vision wall</sub></td>
    <td width="50%"><img src="docs/images/title-screen.jpg" alt="Assassin's Creed II Animus 2.0 title screen"><br><sub>Animus 2.0 title screen (German UI)</sub></td>
  </tr>
  <tr>
    <td width="50%"><img src="docs/images/main-menu.jpg" alt="Main menu with DNA helix and controller glyphs"><br><sub>Main menu with DNA helix and controller glyphs</sub></td>
    <td width="50%"><img src="docs/images/intro-bink.jpg" alt="Intro recap cutscene decoded by statically recompiled binkw32.dll"><br><sub>Intro video via statically recompiled binkw32.dll</sub></td>
  </tr>
</table>


## The app

<table>
  <tr>
    <td width="50%"><img src="docs/images/app-launcher.jpg" alt="Launcher with game data detected"><br><sub>Launcher &mdash; game data detected, one tap to play</sub></td>
    <td width="50%"><img src="docs/images/app-settings.jpg" alt="Settings page with language, Vulkan driver, frame rate"><br><sub>Settings &mdash; language, Vulkan driver, frame rate, graphics profile</sub></td>
  </tr>
  <tr>
    <td width="50%"><img src="docs/images/app-settings-drivers.jpg" alt="Scrolled settings with touch controls, fast run and driver pack rows"><br><sub>Touch controls, fast run on stick, install and clear driver packs</sub></td>
    <td width="50%"><img src="docs/images/app-pad-editor.jpg" alt="Pad layout editor on a black background"><br><sub>Pad layout editor &mdash; drag to move, pick then size, hide, done saves</sub></td>
  </tr>
  <tr>
    <td width="50%"><img src="docs/images/app-ingame.jpg" alt="Title screen with the on-screen pad"><br><sub>In game &mdash; pad in place, prompts drawn from the game HUD art</sub></td>
    <td width="50%"></td>
  </tr>
</table>

## What the app adds over a bare port

- **Pad drawn with the game own art.** Button prompts are cut from AC2 HUD textures (the weapon
  slot art and the PC button glyphs), shipped inside the APK, so nothing is invented and nothing is
  read from the PC at runtime.
- **Layout editor.** Settings -> Control layout opens the pad on a black floor: drag to move, pick
  then size, hide, reset, done saves. Reachable without starting the game, and it edits whichever
  set (game or menu) is active.
- **Custom Vulkan driver packs.** Install a Turnip, Adreno or any other Vulkan ICD as the pack zip
  it ships in: the archive is unpacked whole under *files/drivers/name/* and the ICD is picked out
  of it, so a driver that wants its ICD json or vendor blobs beside it still finds them. The
  settings row then lists every installed pack by name, next to Auto / Turnip / System.
- **Fast run on the left stick.** Push the stick forward to sprint without touching PROFILE; two
  thresholds (engage / release) stop it chattering at the edge. On/off in settings, game mode only.
- **English, German, French, Italian, Spanish** launcher and settings, with a scrollable settings
  page so nothing hides below the fold.
- **In-app cheats, fully offline.** The CHT chip opens a sheet with GOD MODE, FLORINS, MARK SPOT
  and GO TO SPOT. No table is downloaded and no address is called home: the objects are resolved
  against the running game. See [docs/CHEATS.md](docs/CHEATS.md).

## Status

**v0.7.0** - upstream v0.1.6 through v0.1.8 merged and the native library rebuilt against it:
dead-at-RET EFLAGS codegen, the priority-ordered audio lock, the zero-allocation DXT decoder, a
resolution selector and graphics-quality presets. Measured on device at 54.8 fps on a cold JIT,
against 32.8 fps before. Everything below still stands: GOD MODE and FLORINS hold a verified
field, MARK SPOT and GO TO SPOT move the player, the pad carries the game's own textures, driver
packs install from a zip, and the settings page scrolls in five languages. Previous: v0.6.0 (the
cheat sheet rebuilt fully offline), v0.5.0 (pad art from the game
own textures, layout editor, installable Vulkan driver packs, fast run on the left stick,
scrollable settings in five languages), v0.1.3 (Mod Manager, Nexus Mods Hub, native .CT
AutoAssembler for mods like [Definitive AC2 Parkour Mod #132](https://www.nexusmods.com/assassinscreedii/mods/132))
and v0.1.1 (AOT). See [port/RECOMP_STATUS.md](port/RECOMP_STATUS.md) for host and device
verification status. Latest build: [v0.7.0](https://github.com/venudinesh/AC2-Recomp/releases/tag/v0.7.0).

## Quick Start (Lazy JIT APK — No PC Build Needed)

1. Download and install `AssassinsCreed2-Android-*-lazy.apk` from [Releases](https://github.com/venudinesh/AC2-Recomp/releases) on your ARM64 Android device (Android 10+, Vulkan 1.1+).
2. Open **AC II Recomp → Import Game Data** and pick your legally owned **PC Steam Assassin's Creed II** folder or ZIP (~5.8 GB).
3. Tap **PLAY** (Boot #1 compiles encountered functions on-device into a persistent JIT cache; Boot #2+ starts directly from cache).

## What you need

- Your PC copy of **Assassin's Creed II (Steam)** matching these exact SHA-256 hashes
  (`port/ref-hashes.sha256`):
  - `AssassinsCreedIIGame.exe`: `a4ba454b0e2a9190a42db631574b694cc0dbdcec750106c1b0364b70a6e4d17e`
  - `binkw32.dll`: `ad55ec64a893f233ac648ac974562f53736003b17bfd14527e66b3ffc8c2cdcb`
- To build yourself: a machine with **Docker** (Linux, macOS, or Windows with WSL2); `--lazy` needs
  **~4 GB RAM / ~8 GB disk**, Expert AOT needs **≥ 32 GB RAM / ~40 GB disk**.
- To play: an Android device with 64-bit ARM, **Vulkan 1.1+**, Android 10+, and **~7 GB free
  storage** for the APK and imported game data.

## Build

```sh
./build.sh --lazy                               # Clean-room Lazy JIT APK (no game files needed)
./build.sh "/path/to/Assassin's Creed 2"        # Expert AOT APK from PC game folder
#  or: ./build.sh "/path/to/AssassinsCreed2.zip"
```

Result: `out/AssassinsCreed2-Android-<version>-lazy.apk` or `out/AssassinsCreed2-Android-<version>.apk`.

## License

Own code, tools and runtime in this repository are MIT-licensed (`LICENSE`). Third-party dependencies
(`third_party/`) keep their own licenses (`THIRD_PARTY_NOTICES.md`).
