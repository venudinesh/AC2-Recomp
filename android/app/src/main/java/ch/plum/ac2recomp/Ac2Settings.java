package ch.plum.ac2recomp;

import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * Writes the game's graphics settings into {@code Assassin2.ini} before the game reads it.
 *
 * <p>The game applies options live and writes the ini only when it shuts down itself — on Android
 * the process is killed instead (Back, swipe away, low-memory killer), so a change made in the
 * in-game menu is lost on the next launch. The app owns the very file the game reads, so the
 * profile picked on the start screen is written here every time, before the image starts.
 *
 * <p>Only the keys of a chosen profile are replaced; every other line, section and its order stay
 * byte-identical, so keyboard bindings and the detected adapter block survive.
 */
final class Ac2Settings {
    private static final String TAG = "Ac2Settings";
    private static final String INI_NAME = "Assassin2.ini";

    /** Graphics section keys, in the file's own 0-based encoding: 4/4 on screen reads 3 here. */
    private static final String[] KEYS = {
            "EnvironmentQuality", "TextureQuality", "ShadowQuality",
            "ReflectionQuality", "CharacterQuality", "PostFX", "VSync",
    };

    /** keep, low, medium, high — keep leaves the file untouched. */
    private static int[] values(String profile) {
        switch (profile == null ? "" : profile) {
            case "low":    return new int[]{0, 0, 0, 0, 0, 0, 0};
            case "medium": return new int[]{1, 1, 1, 1, 1, 1, 1};
            case "high":   return new int[]{3, 2, 2, 2, 2, 1, 1};
            default:       return null;
        }
    }

    static void apply(String profile, File userDir) {
        final int[] v = values(profile);
        if (v == null || userDir == null) return;
        final File ini = find(userDir);
        if (ini == null) { Log.i(TAG, "no " + INI_NAME + " under " + userDir); return; }
        try {
            final String text = new String(Files.readAllBytes(ini.toPath()), StandardCharsets.UTF_8);
            // Split on LF only, so each element keeps its own trailing CR. A file with mixed
            // endings then round-trips unchanged: choosing one EOL from "contains CRLF" and
            // applying it to every line rewrote the half that was the other style.
            final List<String> lines = new ArrayList<>(java.util.Arrays.asList(text.split("\n", -1)));
            boolean changed = false;
            int sec = 0;   // 0 = outside [Graphics], 1 = inside, 2 = past it
            for (int i = 0; i < lines.size(); i++) {
                final String line = lines.get(i);
                final boolean cr = line.endsWith("\r");
                final String bare = cr ? line.substring(0, line.length() - 1) : line;
                final String trim = bare.trim();
                if (trim.startsWith("[")) {
                    sec = trim.equalsIgnoreCase("[Graphics]") ? 1 : (sec == 1 ? 2 : 0);
                    continue;
                }
                if (sec != 1) continue;
                final int eq = trim.indexOf('=');
                if (eq <= 0) continue;
                final String key = trim.substring(0, eq).trim();
                for (int k = 0; k < KEYS.length; k++) {
                    if (!KEYS[k].equalsIgnoreCase(key)) continue;
                    final String want = KEYS[k] + "=" + v[k];
                    if (!bare.equals(want)) { lines.set(i, cr ? want + "\r" : want); changed = true; }
                }
            }
            if (!changed) { Log.i(TAG, "graphics already " + profile); return; }
            final StringBuilder sb = new StringBuilder(text.length() + 64);
            for (int i = 0; i < lines.size(); i++) {
                if (i > 0) sb.append('\n');    // the CR, where there was one, is still in the line
                sb.append(lines.get(i));
            }
            try (FileOutputStream out = new FileOutputStream(ini, false)) {
                out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            Log.i(TAG, "graphics profile '" + profile + "' written to " + ini.getPath());
        } catch (IOException e) {
            Log.w(TAG, "could not write " + ini, e);
        }
    }

    /** Depth-limited walk: the profile folder is {@code Users/<name>/AppData/Roaming/Ubisoft/<game>}. */
    private static File find(File userDir) {
        final List<File> queue = new ArrayList<>();
        queue.add(userDir);
        for (int depth = 0; depth < 8 && !queue.isEmpty(); depth++) {
            final List<File> next = new ArrayList<>();
            for (File dir : queue) {
                final File[] kids = dir.listFiles();
                if (kids == null) continue;
                for (File f : kids) {
                    if (f.isDirectory()) next.add(f);
                    else if (f.getName().equalsIgnoreCase(INI_NAME)) return f;
                }
            }
            queue.clear();
            queue.addAll(next);
        }
        return null;
    }
}
