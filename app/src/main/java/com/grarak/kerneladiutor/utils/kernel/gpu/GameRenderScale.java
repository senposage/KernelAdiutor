package com.grarak.kerneladiutor.utils.kernel.gpu;

import com.grarak.kerneladiutor.utils.root.RootUtils;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class GameRenderScale {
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
        if (!PACKAGE.matcher(packageName).matches()) return null;
        String modes = RootUtils.runCommand("cmd game list-modes " + packageName);
        Matcher mode = MODE.matcher(modes == null ? "" : modes);
        if (!mode.find() || !Pattern.compile("\\bcustom\\b").matcher(mode.group(2)).find()) {
            return null;
        }

        String configs = RootUtils.runCommand("cmd game list-configs " + packageName);
        if (configs == null || !configs.startsWith(packageName + " interventions:")) return null;
        Matcher custom = CUSTOM.matcher(configs);
        if (!custom.find()) {
            // Refuse writes when the device reports a custom config we cannot read safely.
            if (configs.contains("4=[Game Mode:4")) return null;
            return new State(mode.group(1), NATIVE_PERCENT, "");
        }
        int percent = Math.round(Float.parseFloat(custom.group(1)) * 100);
        return new State(mode.group(1),
                percent > 0 ? percent : NATIVE_PERCENT, custom.group(2));
    }

    public static boolean apply(String packageName, int percent) {
        if (percent < MIN_PERCENT || percent > NATIVE_PERCENT) return false;
        State before = read(packageName);
        if (before == null) return false;
        String scale = percent == NATIVE_PERCENT ? "disable" :
                String.format(Locale.US, "%.2f", percent / 100.0);
        String fpsOption = before.fps.isEmpty() ? "" : " --fps " + before.fps;
        RootUtils.runCommand("cmd game set --downscale " + scale + fpsOption + " " + packageName);
        State after = read(packageName);
        return after != null && after.customMode && after.percent == percent
                && before.fps.equals(after.fps);
    }

    public static boolean stopForRelaunch(String packageName) {
        if (!PACKAGE.matcher(packageName).matches()) return false;
        return "stopped".equals(RootUtils.runCommand(
                "am force-stop --user current " + packageName + " && echo stopped"));
    }

    public static boolean useStandardMode(String packageName) {
        if (read(packageName) == null) return false;
        RootUtils.runCommand("cmd game mode standard " + packageName);
        String modes = RootUtils.runCommand("cmd game list-modes " + packageName);
        return modes != null && modes.contains("current mode: standard,");
    }
}
