package com.grarak.kerneladiutor.utils.kernel.gpu;

import com.grarak.kerneladiutor.utils.root.RootUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class PerformanceSample {
    private static final String CPU = "/sys/devices/system/cpu/cpufreq/";
    private static final String GED = "/sys/kernel/ged/hal/";
    private static final Pattern RESUMED = Pattern.compile(
            "(?m)^\\s*topResumedActivity=ActivityRecord\\{\\S+ u\\d+ ([A-Za-z0-9_.]+)/");
    private static final String READ_SYSTEM = "sed -n '2,9p' /proc/stat; "
            + "grep -E '^(MemTotal|MemAvailable|SwapTotal|SwapFree):' /proc/meminfo; "
            + "echo BIG $(cat " + CPU + "policy0/cpuinfo_cur_freq 2>/dev/null || cat "
            + CPU + "policy0/scaling_cur_freq 2>/dev/null); "
            + "echo LITTLE $(cat " + CPU + "policy4/cpuinfo_cur_freq 2>/dev/null || cat "
            + CPU + "policy4/scaling_cur_freq 2>/dev/null); "
            + "echo GPU $(cat " + GED + "current_freqency 2>/dev/null); "
            + "echo LOAD $(cat " + GED + "gpu_utilization 2>/dev/null); "
            + "dumpsys -t 1 activity activities | grep 'topResumedActivity='";

    private final long[] total = new long[8];
    private final long[] busy = new long[8];
    public String packageName;
    public long bigMHz = -1;
    public long littleMHz = -1;
    public long gpuMHz = -1;
    public long gpuLoad = -1;
    public long ramTotal = -1;
    public long ramAvailable = -1;
    public long swapTotal = -1;
    public long swapFree = -1;

    public static PerformanceSample read() {
        String data = RootUtils.runCommand(READ_SYSTEM);
        return parse(data == null ? "" : data);
    }

    static PerformanceSample parse(String data) {
        PerformanceSample sample = new PerformanceSample();
        Matcher resumed = RESUMED.matcher(data);
        if (resumed.find()) sample.packageName = resumed.group(1);
        for (String line : data.split("\\n")) {
            String[] fields = line.trim().split("\\s+");
            if (fields.length < 2) continue;
            switch (fields[0]) {
                case "BIG": sample.bigMHz = frequency(fields, 1); break;
                case "LITTLE": sample.littleMHz = frequency(fields, 1); break;
                case "GPU": sample.gpuMHz = frequency(fields, 2); break;
                case "LOAD": sample.gpuLoad = number(fields, 1); break;
                case "MemTotal:": sample.ramTotal = number(fields, 1); break;
                case "MemAvailable:": sample.ramAvailable = number(fields, 1); break;
                case "SwapTotal:": sample.swapTotal = number(fields, 1); break;
                case "SwapFree:": sample.swapFree = number(fields, 1); break;
                default: sample.readCore(fields);
            }
        }
        return sample;
    }

    private void readCore(String[] fields) {
        if (fields[0].length() != 4 || !fields[0].startsWith("cpu") || fields.length < 9) return;
        int core = fields[0].charAt(3) - '0';
        if (core < 0 || core >= total.length) return;
        long ticks = 0;
        // guest and guest_nice are already included in user and nice.
        for (int field = 1; field <= 8; field++) {
            long value = number(fields, field);
            if (value < 0) return;
            ticks += value;
        }
        total[core] = ticks;
        busy[core] = ticks - number(fields, 4) - number(fields, 5);
    }

    public long cpuLoad(PerformanceSample previous, boolean big) {
        if (previous == null) return -1;
        int start = big ? 0 : 4;
        long busyDelta = 0;
        long totalDelta = 0;
        for (int core = start; core < start + 4; core++) {
            long ticks = total[core] - previous.total[core];
            long active = busy[core] - previous.busy[core];
            if (previous.total[core] == 0 || ticks <= 0 || active < 0 || active > ticks) continue;
            totalDelta += ticks;
            busyDelta += active;
        }
        return totalDelta > 0 ? Math.round(100.0 * busyDelta / totalDelta) : -1;
    }

    private static long number(String[] fields, int index) {
        return fields.length <= index ? -1 : number(fields[index]);
    }

    private static long number(String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private static long frequency(String[] fields, int index) {
        long khz = number(fields, index);
        return khz < 0 ? -1 : Math.round(khz / 1000.0);
    }

    public static final class Frames {
        private final long latest;
        public final double fps;
        public final double averageMs;

        private Frames(long latest, double fps, double averageMs) {
            this.latest = latest;
            this.fps = fps;
            this.averageMs = averageMs;
        }
    }

    public static final class FrameReader {
        private String layer;
        private String packageName;
        private long present;

        public Frames read(String foregroundPackage) {
            if (foregroundPackage == null) {
                packageName = null;
                layer = null;
                present = 0;
                return null;
            }
            if (!foregroundPackage.equals(packageName)) {
                packageName = foregroundPackage;
                layer = null;
                present = 0;
            }
            if (layer != null && layer.startsWith("SurfaceView[")) {
                Frames frames = readLayer(layer, present);
                if (frames != null && frames.latest > present) {
                    present = frames.latest;
                    return frames;
                }
            }

            // Layers can be replaced on rotation, game relaunch or a scene transition.
            String list = RootUtils.runCommand("dumpsys -t 1 SurfaceFlinger --list");
            if (list == null) return null;
            String surface = newestLayer(list, "SurfaceView[" + packageName + "/", true);
            Frames frames = tryLayer(surface);
            if (frames != null) return frames;
            return tryLayer(newestLayer(list, packageName + "/", false));
        }

        private Frames tryLayer(String candidate) {
            if (candidate == null) return null;
            Frames frames = readLayer(candidate, candidate.equals(layer) ? present : 0);
            if (frames != null) {
                layer = candidate;
                present = frames.latest;
            }
            return frames;
        }

        private Frames readLayer(String name, long after) {
            String quotedName = "'" + name.replace("'", "'\\''") + "'";
            String data = RootUtils.runCommand("dumpsys -t 1 SurfaceFlinger --latency " + quotedName);
            return frames(data, after, System.nanoTime());
        }
    }

    private static String newestLayer(String list, String prefix, boolean blastOnly) {
        String newest = null;
        long id = -1;
        for (String name : list.split("\\n")) {
            int suffix = name.lastIndexOf('#');
            if (!name.startsWith(prefix) || suffix < 0 || (blastOnly && !name.contains("(BLAST)"))) continue;
            long candidate = number(name.substring(suffix + 1));
            if (candidate > id) {
                newest = name;
                id = candidate;
            }
        }
        return newest;
    }

    static Frames frames(String data, long after, long now) {
        if (data == null) return null;
        List<Long> presents = new ArrayList<>();
        Set<Long> readyTimes = new HashSet<>();
        boolean hasData = false;
        for (String line : data.split("\\n")) {
            String[] fields = line.trim().split("\\s+");
            if (fields.length != 3) continue;
            long timestamp = number(fields, 1);
            if (timestamp <= 0 || timestamp == Long.MAX_VALUE) continue;
            long ready = number(fields, 2);
            if (ready <= 0 || ready == Long.MAX_VALUE) continue;
            hasData = true;
            // Re-presentation of the same buffer must not count as a new app frame.
            if (!readyTimes.add(ready)) continue;
            if (timestamp > now - 1500000000L && timestamp <= now + 50000000L) {
                presents.add(timestamp);
            }
        }
        if (presents.isEmpty()) return hasData ? new Frames(after, 0, 0) : null;
        Collections.sort(presents);
        long last = 0;
        long span = 0;
        int intervals = 0;
        for (long timestamp : presents) {
            if (timestamp > after && last > 0 && timestamp > last) {
                span += timestamp - last;
                intervals++;
            }
            last = timestamp;
        }
        if (intervals == 0) return new Frames(last, 0, 0);
        double averageMs = span / (intervals * 1000000.0);
        return new Frames(last, 1000.0 / averageMs, averageMs);
    }
}
