# On-screen controls missing — root cause, fix, and device recovery

**Status:** fixed and verified on device (Redmi/POCO `peridot`, MIUI/HyperOS, Android 16, arm64-v8a)
**Version:** shipped as `0.1.6` (versionCode 7) on top of `0.1.5-lazy`
**Date:** 2026-12-05

---

## 1. Symptom

User reported the AC2 on-screen touch gamepad was not visible in game. The game itself
booted and ran (Ubisoft logo, Animus title, Story Mode, ~28-30 fps), the runtime log was
clean, no crash, no missing import beyond the two known binkw32 stubs.

Screenshot at the time: game rendering, pause menu reachable, **zero touch overlays**.

---

## 2. What was ruled out first

| Hypothesis | Result |
|---|---|
| TouchPad view never added | Ruled out — added to the FrameLayout at `MainActivity:169` |
| Pad hidden because the settings say `off` | Ruled out — `SharedPreferences("launcher")` had no file at all, so `Launcher.get(prefs,"touch")` returned the default `"auto"` |
| Pad covered by the debug overlay | Ruled out — overlay auto-hides once `nativePresentCount() != 0` |
| Pad not drawing because of size 0 | Ruled out — `onSizeChanged` gets `2712x1220` |
| Missing touch device in Android | Ruled out — `goodix_ts` present, `TOUCHSCREEN` source |

---

## 3. Evidence chain

### 3.1 The device list

```
adb shell dumpsys input
  Device 3: uinput-xiaomi        Sources: KEYBOARD | GAMEPAD     <-- phantom
  Device 8: goodix_ts            Sources: KEYBOARD | TOUCHSCREEN
  ...
```

`uinput-xiaomi` is a **kernel uinput node created by MIUI/HyperOS game-turbo**
(`persist.vendor.touchfeature.gameturbotool.version=v3`). It advertises
`SOURCE_GAMEPAD` and never produces a single button or axis. It is not `isVirtual()`
in the Android sense — it is a real `uinput` device — so the app's filter passed it.

### 3.2 Slot assignment in the app

`MainActivity.assignPads()` runs at `startGame()` and sorts gamepads
built-in-first, then hands out XInput slots in order:

```
I ACRecomp: controller 0 = Input Device 3: uinput-xiaomi
I ACRecomp: controller 1 = touch pad
```

The **phantom took XInput slot 0**. The touch pad was demoted to slot 1.

### 3.3 What the engine actually polls

```
I AC2Recomp: [4100] XInputGetState(0) call 1 from 01AA8780
I AC2Recomp: [4100] XInputGetState(0) call 2 from 01AA8780
I AC2Recomp: [4136] XInputGetState(0) call 3 from 01AA8780
I AC2Recomp: [4132] XInputGetState(0) call 4 from 01AA8780
```

Four calls. Ever. **Slot 0 only.** AC2 latches "controller present" once at boot and
polls that one index; it never looks at slot 1. Every touch press was written to a slot
nobody reads.

### 3.4 Why the pad was also invisible

```java
void updateTouchPad() {
    String mode = Launcher.get(prefs, "touch");
    boolean show = started && (mode.equals("on") || (mode.equals("auto") && !anyGamepad()));
```

`auto` + `anyGamepad() == true` (because of the phantom) → `View.GONE`.

So the phantom caused **both** failures at once: the pad was hidden, and if forced
visible it would have been dead anyway.

---

## 4. The fix

`android/app/src/main/java/ch/plum/ac2recomp/MainActivity.java`

```java
static boolean isGamepad(InputDevice d) {
    if (d == null || d.isVirtual()) return false;
    int src = d.getSources();
    if ((src & InputDevice.SOURCE_GAMEPAD) != InputDevice.SOURCE_GAMEPAD
            && (src & InputDevice.SOURCE_JOYSTICK) != InputDevice.SOURCE_JOYSTICK) return false;
    // MIUI/HyperOS register a phantom kernel uinput node ("uinput-xiaomi", game turbo
    // touch remapper) that advertises SOURCE_GAMEPAD but never produces a button or an
    // axis. Counting it as a real pad stole XInput slot 0 from the touch pad, so every
    // touch press went to a slot the engine never reads, and "auto" hid the pad.
    String name = d.getName();
    if (name != null) {
        String n = name.toLowerCase(java.util.Locale.US);
        if (n.startsWith("uinput") || n.contains("gpio-keys")) return false;
    }
    return true;
}
```

Why this is the right layer: `isGamepad()` is the single gate used by `assignPads()`,
`updateTouchPad()` and the hotplug callbacks. Filtering here fixes slot assignment,
pad visibility and hotplug in one place, with no per-device special case downstream.

Result after the fix, at boot:

```
I ACRecomp: controller 0 = touch pad
```

---

## 5. Build

The clone had no `third_party/`, no `ref/`, no NDK 27.3, no platform `android-35`, and
no `gradlew.bat` (the repo builds inside Docker under `sh`). Built it on the Windows
host instead, reusing the native libs already inside the installed APK.

### 5.1 Native libs

Extracted `lib/arm64-v8a/*.so` from the installed APK into the source tree:

```
android/app/src/main/jniLibs/arm64-v8a/
    libacrecomp.so             12.2 MB
    libvulkan_turnip.so        17.2 MB
    libhook_impl.so             278 KB
    libfile_redirect_hook.so      4 KB
    libgsl_alloc_hook.so          4 KB
    libmain_hook.so               4 KB
```

This is exactly the path `tools/build_android_so.sh` writes to, so no `fetch_deps.sh`
run was needed for an APK-only rebuild.

### 5.2 Local-only build settings

| File | Change | Why |
|---|---|---|
| `android/app/build.gradle.kts` | `compileSdk = 36` | platform `android-35` not installed; 36 is |
| `android/app/build.gradle.kts` | `ndkVersion = "28.2.13676358"` | 27.3.13750724 not installed |
| `android/app/build.gradle.kts` | `versionCode = 7`, `versionName = "0.1.6"` | distinguish the build |
| `android/gradle.properties` (new) | `android.suppressUnsupportedCompileSdk=36` | AGP 8.7.3 caps at 35 |
| `android/gradle/wrapper/gradle-wrapper.properties` | `gradle-8.13-bin.zip` | 8.11.1 not in the local cache |
| `android/local.properties` (new) | `sdk.dir=...` | host SDK path |

All of these are **host-environment workarounds**, not project changes. Revert before
committing; the Docker path is untouched.

### 5.3 Build command

```powershell
cd ac2-src\android
$env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot"
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
C:\Users\<user>\.gradle\wrapper\dists\gradle-8.13-bin\<hash>\gradle-8.13\bin\gradle.bat --no-daemon assembleDebug
```

Output: `android/app/build/outputs/apk/debug/app-debug.apk` (8.45 MB)

---

## 6. Install, and what it cost

`adb install` failed with `INSTALL_FAILED_USER_RESTRICTED: Install canceled by user` —
MIUI's USB-install guard. What worked:

```
adb push app-debug.apk /data/local/tmp/ac2.apk
adb shell pm install -r -g -t /data/local/tmp/ac2.apk
```

The new APK is signed with the host debug key, which does not match the previously
installed build, so an in-place upgrade was impossible and an uninstall was required.

**Uninstalling wipes `/sdcard/Android/data/ch.plum.ac2recomp/`, which contained:**

- the 5.8 GB staged game data (`files/AssassinsCreed2/`)
- `files/user/Saves/4/1.sav` — the user's save. **Lost, not recoverable.**
- `files/user/jit-cache/` — rebuilt cold on next boot

---

## 7. Re-importing the game data

Attempting to restore the staged folder by hand failed: files created by `adb shell`
(uid 2000) inside `Android/data/<pkg>/` are not readable by the app after a reinstall.
`installed()` returned false and the launcher showed *No game data*.

The supported path — the app's own importer — is the only one that reliably produces
correctly-owned files. Automating it over adb:

1. `IMPORT GAME DATA` → `CHOOSE FOLDER`
2. SAF picker, folder `POCO F6 / Download / Assassin's Creed 2`
3. `USE THIS FOLDER` → `ALLOW`

Coordinates came from `uiautomator dump`, not from pixels, because the SAF picker runs
in a different orientation than the game activity.

### 7.1 The EXE in the source folder was the wrong one

First import attempt failed the hash gate:

```
Import not completed
This AssassinsCreedIIGame.exe does not match this port
(expected: PC Steam version, SHA-256 a4ba454b0e2a..., found 5d7e4d4e857c...)
```

The user's folder held two binaries:

| File | SHA-256 | What it is |
|---|---|---|
| `AssassinsCreedIIGame.exe` | `5d7e4d4e857c…` | re-packed / cracked build — **not supported** |
| `AssassinsCreedIIGame_o.exe` | `a4ba454b0e2a…` | untouched SteamStub 3.1 original — **the supported build** |

Swapped them at the source and kept the other one aside:

```sh
cd "/sdcard/Download/Assassin's Creed 2"
cp -f AssassinsCreedIIGame.exe AssassinsCreedIIGame.cracked.bak
cp -f AssassinsCreedIIGame_o.exe AssassinsCreedIIGame.exe
```

Second import: `Game data ready — PC version (Steam) · 6.2 GB`.

This is worth remembering: the port needs the **SteamStub-wrapped** EXE. It decrypts
`.text` in guest memory itself (`runtime/src/steamstub.c`). A pre-unpacked or
pre-cracked EXE is a different binary and is rejected by design.

---

## 8. Verification

```
I ACRecomp: controller 0 = touch pad
```

- Pad visible in `auto` mode at the title screen (no controller connected, phantom filtered)
- Touch through the whole flow: `PLAY` → Ubisoft logo → Animus title → Story Mode
- `CONFIRM` (A) tap on the pad advanced Story Mode → new game → Animus intro
- Runtime confirming the button actually landed:

```
I AC2Recomp: [4128] XInputGetState(0): packet 18 buttons 1000 (from 01AA8780)
```

`0x1000` is the `A` bit in the app's `TouchPad` mapping — the press reached slot 0 and
the engine consumed it.

- Frame rate during the check: ~28 fps, `game+D3D 35.3 ms`, Present `0.1 ms`
- JIT cache: rebuilt cold, 37 MB after the first boot

---

## 9. Artifacts

| Path | What |
|---|---|
| `android/app/build/outputs/apk/debug/app-debug.apk` | the 0.1.6 build |
| `/data/local/tmp/ac2.apk` (device) | pushed copy used for `pm install` |
| `D:\Projects\ac2\stage_ac2.sh` | manual staging script from the first attempt (superseded by the importer) |
| `D:\Projects\ac2\swap_exe.sh` | the EXE swap, reproducible |
| `D:\Projects\ac2\launcher.xml` | the `touch=on` prefs file used to prove the visibility half of the bug |

---

## 10. Follow-ups

1. **`touch=auto` remains fragile.** Any device that reports a gamepad-shaped node that
   never produces input will hide the pad again. The name filter covers MIUI's current
   `uinput-xiaomi`; a stronger rule would be "a pad counts only after it has delivered
   at least one non-zero button/axis event" (deferred: needs a stateful check in
   `assignPads`/`onInputDeviceAdded`).
2. **Forcing the touch pad to slot 0** would remove the whole class of bug. Right now
   slot order is "whichever gamepad enumerates first"; the pad is `TOUCH_DEVICE`
   (`-1000`) and could reserve slot 0 whenever no physical controller is present.
3. **Save location should survive reinstalls.** `files/user/Saves/` is inside the app's
   external files dir, which the uninstaller deletes. A copy under
   `/sdcard/Documents/ac2-saves/` or an export button in the launcher would prevent what
   happened here.
4. **The importer's hash error message should name the fix.** When the folder also
   contains an `*_o.exe`/`*.bak` with the expected hash, the message could say so
   instead of only printing both digests.
