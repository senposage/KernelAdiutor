package com.grarak.kerneladiutor.utils.kernel.gpu;

import android.content.Context;

import com.grarak.kerneladiutor.utils.root.Control;
import com.grarak.kerneladiutor.utils.root.RootUtils;

import java.util.ArrayList;
import java.util.List;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class GameRenderScale {
    public static final String BOOT_CATEGORY = "display_scaling";
    private static final String SETTING_PREFIX = "game_render_scale_";
    private static final String REGISTRATION = "mode=4,KARegistration=true";
    private static final String DEVICE_CONFIG = "device_config ";
    private static final Pattern CUSTOM_MODE_FIELD = Pattern.compile("(?:^|,)\\s*mode\\s*=\\s*4\\s*(?:,|$)");
    public static final int MIN_PERCENT = 30;
    public static final int NATIVE_PERCENT = 100;
    private static final Pattern PACKAGE = Pattern.compile("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+");
    private static final Pattern MODE = Pattern.compile(
            "current mode: ([a-z]+), available game modes: \\[([^\\]]*)\\]");
    private static final Pattern CUSTOM = Pattern.compile(
            "\\b4=\\[Game Mode:4,Scaling:([+-]?[0-9.]+),[^\\]]*?\\bFps:([0-9]*)(?:,|\\])");

    public static final class State {
        public final String mode;
        public final boolean customMode;
        public final int percent;
        private final String fps;

        private State(String mode, int percent, String fps) {
            this.mode = mode;
            this.customMode = "custom".equals(mode);
            this.percent = percent;
            this.fps = fps;
        }
    }

    private GameRenderScale() {
    }

    public static State read(String packageName) {
        return read(packageName, RootUtils.getSU());
    }

    private static State read(String packageName, RootUtils.SU su) {
        if (!PACKAGE.matcher(packageName).matches()) return null;
        String modes = su.runCommand("cmd game list-modes " + packageName);
        Matcher mode = MODE.matcher(modes == null ? "" : modes);
        if (!mode.find() || !Pattern.compile("\\bcustom\\b").matcher(mode.group(2)).find()) {
            return null;
        }

        String configs = su.runCommand("cmd game list-configs " + packageName);
        if (configs == null || !configs.startsWith(packageName + " interventions:")) return null;
        Matcher custom = CUSTOM.matcher(configs);
        if (!custom.find()) {
            // Refuse writes when the device reports a custom config we cannot read safely.
            if (configs.contains("4=[Game Mode:4")) return null;
            return new State(mode.group(1), NATIVE_PERCENT, "");
        }
        try {
            int percent = Math.round(Float.parseFloat(custom.group(1)) * 100);
            return new State(mode.group(1), percent > 0 ? percent : NATIVE_PERCENT, custom.group(2));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static boolean apply(String packageName, int percent) {
        return apply(packageName, percent, RootUtils.getSU());
    }

    private static boolean apply(String packageName, int percent, RootUtils.SU su) {
        if (percent < MIN_PERCENT || percent > NATIVE_PERCENT) return false;
        State before = read(packageName, su);
        if (before == null) return false;
        String original = readOverlay(packageName, su);
        if (original == null) return false;
        String registered = withRegistration(original);
        boolean added = !registered.equals(original);
        if (added && !writeOverlay(packageName, registered, su)) return false;

        if (before.percent != percent) {
            String scale = percent == NATIVE_PERCENT ? "disable" :
                    String.format(Locale.US, "%.2f", percent / 100.0);
            String fpsOption = before.fps.isEmpty() ? "" : " --fps " + before.fps;
            su.runCommand("cmd game set --downscale " + scale + fpsOption + " " + packageName);
        } else {
            su.runCommand("cmd game mode custom " + packageName);
        }
        State after = read(packageName, su);
        boolean applied = after != null && after.customMode && after.percent == percent
                && before.fps.equals(after.fps);
        if (!applied && added && registered.equals(readOverlay(packageName, su))) {
            writeOverlay(packageName, original, su);
        }
        return applied;
    }

    static String withRegistration(String overlay) {
        if ("null".equals(overlay)) return REGISTRATION;
        for (String mode : overlay.split(":", -1)) {
            if (CUSTOM_MODE_FIELD.matcher(mode).find()) return overlay;
        }
        return overlay + ":" + REGISTRATION;
    }

    static String withoutRegistration(String overlay) {
        List<String> remaining = new ArrayList<>();
        for (String entry : overlay.split(":", -1)) {
            if (!REGISTRATION.equals(entry)) remaining.add(entry);
        }
        return remaining.isEmpty() ? "null" : String.join(":", remaining);
    }

    private static String readOverlay(String packageName, RootUtils.SU su) {
        String result = su.runCommand(DEVICE_CONFIG + "get game_overlay " + packageName);
        if (result == null) return null;
        if ("null".equals(result)) return result;
        // Existing entries are retained verbatim. Reject unexpected shell output.
        for (String mode : result.split(":", -1)) {
            if (!mode.matches("[^=,\\r\\n]+=[^\\r\\n]*")) return null;
        }
        return result;
    }

    private static boolean writeOverlay(String packageName, String value, RootUtils.SU su) {
        if ("null".equals(value)) {
            su.runCommand(DEVICE_CONFIG + "delete game_overlay " + packageName);
        } else {
            String quoted = "'" + value.replace("'", "'\\''") + "'";
            su.runCommand(DEVICE_CONFIG + "put game_overlay " + packageName + " " + quoted);
        }
        return value.equals(readOverlay(packageName, su));
    }

    public static void remember(String packageName, int percent, Context context) {
        if (percent == 0) {
            Control.removeSetting(BOOT_CATEGORY, SETTING_PREFIX + packageName, context);
        } else {
            Control.saveSetting(Integer.toString(percent), BOOT_CATEGORY, SETTING_PREFIX + packageName, context);
        }
    }

    public static boolean isBootSetting(String id) {
        return id.startsWith(SETTING_PREFIX);
    }

    public static boolean restore(String id, String setting, RootUtils.SU su) {
        if (!isBootSetting(id)) return false;
        try {
            return apply(id.substring(SETTING_PREFIX.length()), Integer.parseInt(setting), su);
        } catch (NumberFormatException e) {
            return false;
        }
    }

    public static boolean stopForRelaunch(String packageName) {
        if (!PACKAGE.matcher(packageName).matches()) return false;
        return "stopped".equals(RootUtils.runCommand(
                "am force-stop --user current " + packageName + " && echo stopped"));
    }

    public static boolean useStandardMode(String packageName) {
        RootUtils.SU su = RootUtils.getSU();
        if (read(packageName, su) == null) return false;
        String current = readOverlay(packageName, su);
        if (current == null) return false;
        su.runCommand("cmd game mode standard " + packageName);
        State actual = read(packageName, su);
        if (actual == null || !"standard".equals(actual.mode)) return false;
        String cleaned = withoutRegistration(current);
        return cleaned.equals(current) || writeOverlay(packageName, cleaned, su);
    }
}
