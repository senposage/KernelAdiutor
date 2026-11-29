package com.grarak.kerneladiutor.services.boot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;

public class SuezBootCommandsTest {

    private static final String LITTLE_MAX =
            "echo '1924000' > /proc/cpufreq/MT_CPU_DVFS_LITTLE/cpufreq_max_freq";
    private static final String BIG_MAX =
            "echo '2106000' > /proc/cpufreq/MT_CPU_DVFS_BIG/cpufreq_max_freq";
    private static final String GPU_MAX = "echo '698000' > /proc/gpufreq/gpufreq_max_freq";
    private static final String CPU_MIN =
            "echo '1001000' > /sys/devices/system/cpu/cpu2/cpufreq/scaling_min_freq";
    private static final String BIG_VOLTAGE =
            "echo '2106000 1125' > /proc/cpufreq/MT_CPU_DVFS_BIG/cpufreq_opp_voltage";
    private static final String BIG_PROFILE_VOLTAGE =
            "echo '2106000 1130' > /proc/cpufreq/MT_CPU_DVFS_BIG/cpufreq_opp_voltage";
    private static final String GPU_RESET =
            "echo '698000 0' > /proc/gpufreq/gpufreq_opp_voltage";
    private static final String PAGE_CLUSTER = "echo '0' > /proc/sys/vm/page-cluster";

    @Test
    public void verifiesSavedAndProfileVoltagesBeforeAnyFrequencyLimit() throws Exception {
        List<String> settings = new ArrayList<>(Arrays.asList(
                LITTLE_MAX, PAGE_CLUSTER, BIG_VOLTAGE, GPU_MAX, GPU_RESET));
        List<String> profiles = new ArrayList<>(Arrays.asList(BIG_MAX, BIG_PROFILE_VOLTAGE));
        List<String> applied = new ArrayList<>();

        assertTrue(SuezBootCommands.applyVoltages(settings, profiles, new CountDownLatch(1),
                command -> {
                    String write = command.substring(0, command.indexOf(" && "));
                    applied.add(write);
                    if (BIG_VOLTAGE.equals(write)) {
                        assertTrue(command.contains("[ \"$freq\" = 2106000 ]"));
                        return "1125 1100";
                    }
                    return BIG_PROFILE_VOLTAGE.equals(write) ? "1130 1100" : "1012 1012";
                }));
        applied.addAll(settings);
        applied.addAll(profiles);

        assertEquals(Arrays.asList(BIG_VOLTAGE, GPU_RESET, BIG_PROFILE_VOLTAGE,
                LITTLE_MAX, PAGE_CLUSTER, GPU_MAX, BIG_MAX), applied);
    }

    @Test
    public void retriesOnceWhenTheBinHasNotReachedItsSavedVoltage() throws Exception {
        List<String> settings = new ArrayList<>(Arrays.asList(BIG_MAX, BIG_VOLTAGE));
        List<String> profiles = new ArrayList<>();
        List<String> attempted = new ArrayList<>();

        assertTrue(SuezBootCommands.applyVoltages(settings, profiles, new CountDownLatch(1),
                command -> {
                    attempted.add(command);
                    return attempted.size() == 1 ? "1100 1100" : "1125 1100";
                }));

        assertEquals(2, attempted.size());
        assertEquals(attempted.get(0), attempted.get(1));
        assertEquals(Arrays.asList(BIG_MAX), settings);
    }

    @Test
    public void failedReadbackSkipsFrequencyLimitsInBothBatches() throws Exception {
        List<String> settings = new ArrayList<>(Arrays.asList(BIG_VOLTAGE, GPU_MAX, PAGE_CLUSTER));
        List<String> profiles = new ArrayList<>(Arrays.asList(CPU_MIN, BIG_MAX, GPU_RESET));
        List<String> attempted = new ArrayList<>();

        assertFalse(SuezBootCommands.applyVoltages(settings, profiles, new CountDownLatch(1),
                command -> {
                    String write = command.substring(0, command.indexOf(" && "));
                    attempted.add(write);
                    return BIG_VOLTAGE.equals(write) ? "" : "1012 1012";
                }));

        assertEquals(Arrays.asList(BIG_VOLTAGE, BIG_VOLTAGE, GPU_RESET), attempted);
        assertEquals(Arrays.asList(PAGE_CLUSTER), settings);
        assertTrue(profiles.isEmpty());
    }

    @Test
    public void canceledBootSendsNoVoltageCommands() throws Exception {
        List<String> settings = new ArrayList<>(Arrays.asList(GPU_MAX, BIG_VOLTAGE));
        assertFalse(SuezBootCommands.applyVoltages(settings, new ArrayList<>(),
                new CountDownLatch(0), command -> {
                    throw new AssertionError(command);
                }));
        assertEquals(Arrays.asList(GPU_MAX, BIG_VOLTAGE), settings);
    }

    @Test
    public void cancelStopsTheRetryAndRemainingBins() throws Exception {
        List<String> settings = new ArrayList<>(Arrays.asList(BIG_VOLTAGE, BIG_MAX));
        List<String> profiles = new ArrayList<>(Arrays.asList(GPU_RESET, GPU_MAX));
        CountDownLatch canceled = new CountDownLatch(1);
        List<String> attempted = new ArrayList<>();

        assertFalse(SuezBootCommands.applyVoltages(settings, profiles, canceled, command -> {
            attempted.add(command.substring(0, command.indexOf(" && ")));
            canceled.countDown();
            return "";
        }));
        assertEquals(Arrays.asList(BIG_VOLTAGE), attempted);
    }

    @Test
    public void permitsFrequencyLimitsWithNoSavedVoltageOverrides() throws Exception {
        List<String> settings = new ArrayList<>(Arrays.asList(GPU_MAX, BIG_MAX));
        List<String> profiles = new ArrayList<>(Arrays.asList(CPU_MIN));

        assertTrue(SuezBootCommands.applyVoltages(settings, profiles, new CountDownLatch(1),
                command -> {
                    throw new AssertionError(command);
                }));
        assertEquals(Arrays.asList(GPU_MAX, BIG_MAX), settings);
        assertEquals(Arrays.asList(CPU_MIN), profiles);
    }
}
