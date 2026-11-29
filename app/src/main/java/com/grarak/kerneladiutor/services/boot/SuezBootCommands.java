/*
 * This file is part of Kernel Adiutor.
 */
package com.grarak.kerneladiutor.services.boot;

import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Orders Kernel Adiutor's own Suez voltage and frequency writes at boot. */
final class SuezBootCommands {

    private static final long VOLTAGE_RETRY_MS = 100;
    private static final Pattern VOLTAGE_WRITE = Pattern.compile(
            "echo '([0-9]+) ([0-9]+)' > (/proc/(?:cpufreq/MT_CPU_DVFS_(?:LITTLE|BIG)"
                    + "/cpufreq_opp_voltage|gpufreq/gpufreq_opp_voltage))");
    private static final Pattern FREQUENCY_WRITE = Pattern.compile(
            "echo '[0-9]+' > (?:/proc/cpufreq/MT_CPU_DVFS_(?:LITTLE|BIG)/cpufreq_max_freq"
                    + "|/proc/gpufreq/gpufreq_max_freq"
                    + "|/sys/devices/system/cpu/cpu[0-3]/cpufreq/scaling_(?:min|max)_freq)");

    interface Shell {
        String run(String command);
    }

    private SuezBootCommands() {
    }

    /**
     * Verify saved voltages from settings and boot profiles before either can raise the caps.
     * Profile overrides keep their saved order.
     */
    static boolean applyVoltages(List<String> settings, List<String> profiles,
                                 CountDownLatch canceled, Shell shell) throws InterruptedException {
        List<List<String>> batches = Arrays.asList(settings, profiles);
        boolean success = true;
        for (List<String> batch : batches) {
            Iterator<String> iterator = batch.iterator();
            while (iterator.hasNext()) {
                if (canceled.getCount() == 0) {
                    return false;
                }
                String command = iterator.next();
                Matcher voltage = VOLTAGE_WRITE.matcher(command);
                if (voltage.matches()) {
                    iterator.remove();
                    if (!writeAndVerify(command, voltage, canceled, shell)
                            && (canceled.await(VOLTAGE_RETRY_MS, TimeUnit.MILLISECONDS)
                            || !writeAndVerify(command, voltage, canceled, shell))) {
                        success = false;
                    }
                }
            }
        }
        if (!success) {
            for (List<String> batch : batches) {
                Iterator<String> iterator = batch.iterator();
                while (iterator.hasNext()) {
                    if (FREQUENCY_WRITE.matcher(iterator.next()).matches()) {
                        iterator.remove();
                    }
                }
            }
        }
        return success && canceled.getCount() != 0;
    }

    private static boolean writeAndVerify(String command, Matcher voltage,
                                          CountDownLatch canceled, Shell shell) {
        // CPU and GPU proc tables report the assigned and calibrated stock millivolts.
        String readback = command + " && while read -r freq assigned stock; do "
                + "if [ \"$freq\" = " + voltage.group(1) + " ]; then "
                + "echo \"$assigned $stock\"; break; fi; done < " + voltage.group(3);
        if (canceled.getCount() == 0) {
            return false;
        }
        String result = shell.run(readback);
        if (result == null || !result.matches("[1-9][0-9]* [1-9][0-9]*")) {
            return false;
        }
        String[] voltages = result.split(" ");
        String requested = voltage.group(2);
        return voltages[0].equals("0".equals(requested) ? voltages[1] : requested);
    }
}
