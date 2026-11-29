package com.grarak.kerneladiutor.utils.kernel.gpu;

import com.grarak.kerneladiutor.utils.root.RootUtils;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class SurfaceFlingerUpscaler {
    private static final String CONTROL = "dumpsys -t 2 SurfaceFlinger --grabbag-upscaler ";
    private static final Pattern STATUS = Pattern.compile("^mode=(off|gsr1) supported=1$");
    private static final Pattern DISPLAY = Pattern.compile("(?m)^Display \\d+ \\((physical|virtual),");
    private static final Pattern LAYER = Pattern.compile("(?m)^\\s*- Output Layer [^\\n]*");
    private static final Pattern GEOMETRY = Pattern.compile(
            "useGsr1=(true|false)\\b[^\\n]*?\\bdisplayFrame=\\[(-?\\d+) (-?\\d+) (-?\\d+) (-?\\d+)\\]"
                    + " sourceCrop=\\[(-?(?:\\d+(?:\\.\\d+)?)) (-?(?:\\d+(?:\\.\\d+)?)) (-?(?:\\d+(?:\\.\\d+)?)) (-?(?:\\d+(?:\\.\\d+)?))\\]"
                    + " bufferTransform=[^\\n]*? \\((\\d+)\\)");
    private static final Pattern COMPOSITION = Pattern.compile("\\bhwc: layer=\\S+ composition=([A-Z_]+)");

    public enum Mode {
        OFF("off"), GSR1("gsr1");

        private final String command;

        Mode(String command) {
            this.command = command;
        }
    }

    public static final class LayerSample {
        public final int sourceWidth;
        public final int sourceHeight;
        public final int displayWidth;
        public final int displayHeight;
        public final String composition;
        public final boolean gsr1;

        private LayerSample(int sourceWidth, int sourceHeight, int displayWidth, int displayHeight,
                            String composition, boolean gsr1) {
            this.sourceWidth = sourceWidth;
            this.sourceHeight = sourceHeight;
            this.displayWidth = displayWidth;
            this.displayHeight = displayHeight;
            this.composition = composition;
            this.gsr1 = gsr1;
        }
    }

    private SurfaceFlingerUpscaler() {
    }

    public static Mode readMode() {
        String output = RootUtils.runCommand(CONTROL + "status");
        Matcher status = STATUS.matcher(output == null ? "" : output.trim());
        if (!status.matches()) return null;
        return "gsr1".equals(status.group(1)) ? Mode.GSR1 : Mode.OFF;
    }

    public static Mode setMode(Mode mode) {
        RootUtils.runCommand(CONTROL + mode.command);
        return readMode();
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
            largest = new LayerSample(width, height, swapped ? displayHeight : displayWidth,
                    swapped ? displayWidth : displayHeight, type,
                    "CLIENT".equals(type) && "true".equals(geometry.group(1)));
        } while (more);
        return largest;
    }

}
