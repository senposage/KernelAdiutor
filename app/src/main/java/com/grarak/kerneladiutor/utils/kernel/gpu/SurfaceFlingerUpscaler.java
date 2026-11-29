package com.grarak.kerneladiutor.utils.kernel.gpu;

import android.content.Context;

import com.grarak.kerneladiutor.R;
import com.grarak.kerneladiutor.utils.root.Control;
import com.grarak.kerneladiutor.utils.root.RootUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class SurfaceFlingerUpscaler {
    public static final String BOOT_SETTING = "sf_upscaler_mode";
    private static final String CONTROL = "dumpsys -t 2 SurfaceFlinger --grabbag-upscaler ";
    private static final Pattern STATUS = Pattern.compile("^mode=([a-z0-9]+) supported=1$");
    private static final Pattern DISPLAY = Pattern.compile("(?m)^Display \\d+ \\((physical|virtual),");
    private static final Pattern LAYER = Pattern.compile("(?m)^\\s*- Output Layer [^\\n]*");
    private static final Pattern GEOMETRY = Pattern.compile(
            "useGsr1=(true|false)\\b[^\\n]*?\\bdisplayFrame=\\[(-?\\d+) (-?\\d+) (-?\\d+) (-?\\d+)\\]"
                    + " sourceCrop=\\[(-?(?:\\d+(?:\\.\\d+)?)) (-?(?:\\d+(?:\\.\\d+)?)) (-?(?:\\d+(?:\\.\\d+)?)) (-?(?:\\d+(?:\\.\\d+)?))\\]"
                    + " bufferTransform=[^\\n]*? \\((\\d+)\\)");
    private static final Pattern COMPOSITION = Pattern.compile("\\bhwc: layer=\\S+ composition=([A-Z_]+)");

    private static final Pattern CAPABILITIES = Pattern.compile("^modes=([a-z0-9,]+)$");
    private static final Pattern LAYER_MODE = Pattern.compile("\\bupscaler=([a-z0-9]+)");

    public enum Mode {
        OFF("off", R.string.sf_upscaler_off),
        BILINEAR("bilinear", R.string.sf_upscaler_bilinear),
        GSR1("gsr1", R.string.sf_upscaler_gsr1),
        FSR12("fsr12", R.string.sf_upscaler_fsr12),
        FSR4("fsr4", R.string.sf_upscaler_fsr4),
        SHARPEN("sharpen", R.string.sf_upscaler_sharpen),
        LANCZOS2("lanczos2", R.string.sf_upscaler_lanczos2),
        CATMULL_ROM("catmullrom", R.string.sf_upscaler_catmullrom);

        private final String command;
        public final int label;

        Mode(String command, int label) {
            this.command = command;
            this.label = label;
        }

        private static Mode parse(String name) {
            for (Mode mode : values()) {
                if (mode.command.equals(name)) return mode;
            }
            return null;
        }
    }

    public static final class LayerSample {
        public final int sourceWidth;
        public final int sourceHeight;
        public final int displayWidth;
        public final int displayHeight;
        public final String composition;
        public final Mode mode;

        private LayerSample(int sourceWidth, int sourceHeight, int displayWidth, int displayHeight,
                            String composition, Mode mode) {
            this.sourceWidth = sourceWidth;
            this.sourceHeight = sourceHeight;
            this.displayWidth = displayWidth;
            this.displayHeight = displayHeight;
            this.composition = composition;
            this.mode = mode;
        }
    }

    private SurfaceFlingerUpscaler() {
    }

    public static Mode readMode() {
        return readMode(RootUtils.getSU());
    }

    private static Mode readMode(RootUtils.SU su) {
        String output = su.runCommand(CONTROL + "status");
        Matcher status = STATUS.matcher(output == null ? "" : output.trim());
        if (!status.matches()) return null;
        return Mode.parse(status.group(1));
    }

    public static List<Mode> readModes() {
        String output = RootUtils.runCommand(CONTROL + "modes");
        Matcher capabilities = CAPABILITIES.matcher(output == null ? "" : output.trim());
        if (!capabilities.matches()) {
            // On 0.3-test the verified GSR1 selector predates the modes command.
            return Arrays.asList(Mode.OFF, Mode.GSR1);
        }
        List<Mode> modes = new ArrayList<>();
        for (String name : capabilities.group(1).split(",")) {
            Mode mode = Mode.parse(name);
            if (mode != null && !modes.contains(mode)) modes.add(mode);
        }
        return modes;
    }

    public static Mode setMode(Mode mode) {
        return setMode(mode, RootUtils.getSU());
    }

    private static Mode setMode(Mode mode, RootUtils.SU su) {
        su.runCommand(CONTROL + mode.command);
        return readMode(su);
    }

    public static void remember(Mode mode, Context context) {
        Control.saveSetting(mode.command, GameRenderScale.BOOT_CATEGORY, BOOT_SETTING, context);
    }

    public static boolean restore(String value, RootUtils.SU su) {
        Mode target = Mode.parse(value);
        Mode current = readMode(su);
        return target != null && current != null && (current == target || setMode(target, su) == target);
    }

    public static LayerSample readLayer(String packageName) {
        return parseLayer(RootUtils.runCommand("dumpsys -t 2 SurfaceFlinger --comp-displays"),
                packageName);
    }

    static LayerSample parseLayer(String dump, String packageName) {
        if (dump == null) return null;
        Matcher display = DISPLAY.matcher(dump);
        boolean found = display.find();
        while (found && !"physical".equals(display.group(1))) {
            found = display.find();
        }
        if (!found) return null;
        int start = display.start();
        int end = display.find() ? display.start() : dump.length();
        Matcher layer = LAYER.matcher(dump).region(start, end);
        Matcher geometry = GEOMETRY.matcher(dump);
        Matcher composition = COMPOSITION.matcher(dump);
        Matcher filter = LAYER_MODE.matcher(dump);
        String surface = "(SurfaceView[" + packageName + "/";
        LayerSample largest = null;
        if (!layer.find()) return null;
        boolean more;
        do {
            boolean matches = layer.group().contains(surface);
            int body = layer.end();
            more = layer.find();
            int next = more ? layer.start() : end;
            if (!matches || !geometry.region(body, next).find()
                    || !composition.region(body, next).find()) continue;

            int width = Math.round(Float.parseFloat(geometry.group(8))
                    - Float.parseFloat(geometry.group(6)));
            int height = Math.round(Float.parseFloat(geometry.group(9))
                    - Float.parseFloat(geometry.group(7)));
            int displayWidth = Integer.parseInt(geometry.group(4)) - Integer.parseInt(geometry.group(2));
            int displayHeight = Integer.parseInt(geometry.group(5)) - Integer.parseInt(geometry.group(3));
            // HAL_TRANSFORM_ROT_90 swaps axes, including the ROT_270 combination.
            boolean swapped = (Integer.parseInt(geometry.group(10)) & 4) != 0;
            if (width <= 0 || height <= 0 || displayWidth <= 0 || displayHeight <= 0) continue;
            if (largest != null && (long) displayWidth * displayHeight
                    <= (long) largest.displayWidth * largest.displayHeight) continue;
            String type = composition.group(1);
            Mode mode = "true".equals(geometry.group(1)) ? Mode.GSR1 : Mode.OFF;
            if (filter.region(body, next).find()) {
                mode = Mode.parse(filter.group(1));
            }
            largest = new LayerSample(width, height, swapped ? displayHeight : displayWidth,
                    swapped ? displayWidth : displayHeight, type,
                    "CLIENT".equals(type) ? mode : Mode.OFF);
        } while (more);
        return largest;
    }

}
