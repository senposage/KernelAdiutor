/*
 * Copyright (C) 2017 Willi Ye <williye97@gmail.com>
 *
 * This file is part of Kernel Adiutor.
 *
 * Kernel Adiutor is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Kernel Adiutor is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with Kernel Adiutor.  If not, see <http://www.gnu.org/licenses/>.
 *
 */
package com.grarak.kerneladiutor.services.boot;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.support.v4.app.NotificationCompat;

import com.grarak.kerneladiutor.R;
import com.grarak.kerneladiutor.activities.MainActivity;
import com.grarak.kerneladiutor.database.Settings;
import com.grarak.kerneladiutor.database.tools.customcontrols.Controls;
import com.grarak.kerneladiutor.database.tools.profiles.Profiles;
import com.grarak.kerneladiutor.fragments.ApplyOnBootFragment;
import com.grarak.kerneladiutor.fragments.kernel.CPUHotplugFragment;
import com.grarak.kerneladiutor.services.profile.Tile;
import com.grarak.kerneladiutor.utils.AppSettings;
import com.grarak.kerneladiutor.utils.Log;
import com.grarak.kerneladiutor.utils.NotificationId;
import com.grarak.kerneladiutor.utils.Utils;
import com.grarak.kerneladiutor.utils.kernel.cpu.CPUFreq;
import com.grarak.kerneladiutor.utils.kernel.cpu.MSMPerformance;
import com.grarak.kerneladiutor.utils.kernel.cpu.SuezDVFS;
import com.grarak.kerneladiutor.utils.kernel.cpuhotplug.CoreCtl;
import com.grarak.kerneladiutor.utils.kernel.cpuhotplug.MPDecision;
import com.grarak.kerneladiutor.utils.root.Control;
import com.grarak.kerneladiutor.utils.root.RootFile;
import com.grarak.kerneladiutor.utils.root.RootUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Created by willi on 24.11.17.
 */

public class ApplyOnBoot {

    private static final String TAG = ApplyOnBoot.class.getSimpleName();
    private static final AtomicReference<CountDownLatch> sActiveApply = new AtomicReference<>();

    public interface ApplyOnBootListener {
        void onFinish();
    }

    public static boolean apply(ApplyOnBootService service, final ApplyOnBootListener listener) {
        if (!AppSettings.getBoolean(ApplyOnBootFragment
                .getAssignment(CPUHotplugFragment.class), false, service)) {
            AppSettings.resetCoreCtlMinCpusBig(service);
        }

        boolean enabled = false;
        final Settings settings = new Settings(service);
        Controls controls = new Controls(service);

        final HashMap<String, Boolean> mCategoryEnabled = new HashMap<>();
        final HashMap<String, String> mCustomControls = new HashMap<>();
        final List<String> mProfiles = new ArrayList<>();

        List<Profiles.ProfileItem> profiles = new Profiles(service).getAllProfiles();
        Tile.publishProfileTile(profiles, service);

        for (Settings.SettingsItem item : settings.getAllSettings()) {
            if (!mCategoryEnabled.containsKey(item.getCategory())) {
                boolean categoryEnabled = AppSettings.getBoolean(
                        item.getCategory(), false, service);
                mCategoryEnabled.put(item.getCategory(), categoryEnabled);
                if (!enabled && categoryEnabled) {
                    enabled = true;
                }
            }
        }
        for (Controls.ControlItem item : controls.getAllControls()) {
            if (item.isOnBootEnabled() && item.getArguments() != null) {
                mCustomControls.put(item.getApply(), item.getArguments());
            }
        }
        for (Profiles.ProfileItem profileItem : profiles) {
            if (profileItem.isOnBootEnabled()) {
                for (Profiles.ProfileItem.CommandItem commandItem : profileItem.getCommands()) {
                    mProfiles.add(commandItem.getCommand());
                }
            }
        }

        final boolean initdEnabled = AppSettings.isInitdOnBoot(service);
        enabled = enabled || mCustomControls.size() > 0 || mProfiles.size() > 0 || initdEnabled;
        if (!enabled) {
            return false;
        }

        final int seconds = AppSettings.getApplyOnBootDelay(service);
        final boolean hideNotification = AppSettings.isApplyOnBootHide(service);
        final boolean confirmationNotification = AppSettings
                .isApplyOnBootConfirmationNotification(service);
        final boolean toast = AppSettings.isApplyOnBootToast(service);
        final boolean script = AppSettings.isApplyOnBootScript(service);

        PendingIntent cancelIntent = PendingIntent.getBroadcast(service, 1,
                new Intent(service, CancelReceiver.class), PendingIntent.FLAG_UPDATE_CURRENT);

        Intent launchIntent = new Intent(service, MainActivity.class);
        PendingIntent contentIntent = PendingIntent.getActivity(service, 0, launchIntent, 0);

        final NotificationCompat.Builder builder =
                new NotificationCompat.Builder(service, ApplyOnBootService.CHANNEL_ID);

        if (!hideNotification) {
            builder.setContentTitle(service.getString(R.string.app_name))
                    .setContentText(service.getString(R.string.apply_on_boot_text, seconds))
                    .setSmallIcon(R.mipmap.ic_launcher)
                    .addAction(0, service.getString(R.string.cancel), cancelIntent)
                    .setOngoing(true)
                    .setWhen(0);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN) {
                builder.setPriority(Notification.PRIORITY_MAX);
            }
        }

        final NotificationCompat.Builder builderComplete =
                new NotificationCompat.Builder(service, ApplyOnBootService.CHANNEL_ID);
        if (!hideNotification) {
            builderComplete.setContentTitle(service.getString(R.string.app_name))
                    .setSmallIcon(R.mipmap.ic_launcher)
                    .setContentIntent(contentIntent)
                    .setAutoCancel(true);
        }

        final Handler handler = new Handler();
        final CountDownLatch canceled = new CountDownLatch(1);
        if (!sActiveApply.compareAndSet(null, canceled)) {
            return true;
        }

        new Thread(() -> {
            int result = R.string.apply_on_boot_canceled;
            try {
                for (int remaining = seconds; remaining > 0; remaining--) {
                    if (canceled.getCount() == 0) {
                        return;
                    }
                    if (!hideNotification) {
                        builder.setContentText(service.getString(R.string.apply_on_boot_text, remaining));
                        builder.setProgress(seconds, seconds - remaining, false);
                        service.startForeground(NotificationId.APPLY_ON_BOOT, builder.build());
                    }
                    if (canceled.await(1, TimeUnit.SECONDS)) {
                        return;
                    }
                }
                if (canceled.getCount() == 0) {
                    return;
                }

                RootUtils.SU su = new RootUtils.SU(true, TAG);
                try {
                    if (initdEnabled && canceled.getCount() != 0) {
                        RootUtils.mount(true, "/system", su);
                        try {
                            if (canceled.getCount() != 0) {
                                su.runCommand("for i in $(ls /system/etc/init.d);do chmod 755 $i;done");
                            }
                            if (canceled.getCount() != 0) {
                                su.runCommand("[ -d /system/etc/init.d ] && run-parts /system/etc/init.d");
                            }
                        } finally {
                            RootUtils.mount(false, "/system", su);
                        }
                    }

                    List<String> commands = new ArrayList<>();
                    boolean suez = SuezDVFS.supported();
                    for (Settings.SettingsItem item : settings.getAllSettings()) {
                        if (canceled.getCount() == 0) {
                            return;
                        }
                        String category = item.getCategory();
                        if (!Boolean.TRUE.equals(mCategoryEnabled.get(category))) {
                            continue;
                        }
                        String setting = item.getSetting();
                        boolean legacyCpu = category.equals(ApplyOnBootFragment.CPU)
                                && setting.startsWith("#");
                        // Legacy per-core helpers toggle CPU online state, which conflicts with HPS.
                        if (suez && legacyCpu) {
                            continue;
                        }
                        CPUFreq.ApplyCpu applyCpu;
                        if (legacyCpu && item.getId().contains("%d") && ((applyCpu =
                                new CPUFreq.ApplyCpu(setting.substring(1))).toString() != null)) {
                            commands.addAll(getApplyCpu(applyCpu, su, service));
                        } else {
                            commands.add(setting);
                        }
                    }

                    boolean verified = !suez ||
                            SuezBootCommands.applyVoltages(commands, mProfiles, canceled, su::runCommand);
                    if (canceled.getCount() == 0) {
                        return;
                    }
                    if (!verified) {
                        Log.e(TAG, "Suez voltage verification failed. Skipping saved frequency limits.");
                    }

                    // Dispatch Suez settings individually so Cancel also stops queued clock writes.
                    boolean runAsScript = script && !suez;
                    runCommands(commands, runAsScript, su, canceled);
                    for (String customScript : mCustomControls.keySet()) {
                        if (canceled.getCount() == 0) {
                            return;
                        }
                        runScript(customScript, su, canceled, mCustomControls.get(customScript));
                    }

                    List<String> profileCommands = new ArrayList<>();
                    for (String command : mProfiles) {
                        if (canceled.getCount() == 0) {
                            return;
                        }
                        CPUFreq.ApplyCpu applyCpu;
                        if (verified && command.startsWith("#") && ((applyCpu =
                                new CPUFreq.ApplyCpu(command.substring(1))).toString() != null)) {
                            profileCommands.addAll(getApplyCpu(applyCpu, su, service));
                        }
                        profileCommands.add(command);
                    }

                    runCommands(profileCommands, runAsScript, su, canceled);
                    if (canceled.getCount() != 0) {
                        result = verified ? R.string.apply_on_boot_complete
                                : R.string.apply_on_boot_voltage_failed;
                    }
                } finally {
                    su.close();
                }
            } catch (InterruptedException e) {
                canceled.countDown();
                Thread.currentThread().interrupt();
            } finally {
                int message = canceled.getCount() == 0 ? R.string.apply_on_boot_canceled : result;
                if (!hideNotification && confirmationNotification) {
                    builderComplete.setContentText(service.getString(message));
                    NotificationManager manager = (NotificationManager)
                            service.getSystemService(Context.NOTIFICATION_SERVICE);
                    manager.notify(NotificationId.APPLY_ON_BOOT_CONFIRMATION, builderComplete.build());
                }
                if (toast && message != R.string.apply_on_boot_canceled) {
                    handler.post(() -> Utils.toast(message, service));
                }
                listener.onFinish();
                sActiveApply.compareAndSet(canceled, null);
            }
        }).start();
        return true;
    }

    private static void runCommands(List<String> commands, boolean script, RootUtils.SU su,
                                    CountDownLatch canceled) {
        if (script) {
            StringBuilder contents = new StringBuilder("#!/system/bin/sh\n\n");
            for (String command : commands) {
                contents.append(command).append("\n");
            }
            runScript(contents.toString(), su, canceled);
            return;
        }
        for (String command : commands) {
            if (canceled.getCount() == 0) {
                return;
            }
            su.runCommand(command);
        }
    }

    private static void runScript(String contents, RootUtils.SU su, CountDownLatch canceled,
                                  String... arguments) {
        if (canceled.getCount() == 0) {
            return;
        }
        RootFile file = new RootFile("/data/local/tmp/kerneladiutortmp.sh", su);
        file.mkdir();
        file.write(contents, false);
        if (canceled.getCount() != 0) {
            file.execute(arguments);
        }
    }

    public static List<String> getApplyCpu(CPUFreq.ApplyCpu applyCpu, RootUtils.SU su) {
        return getApplyCpu(applyCpu, su, null);
    }

    private static List<String> getApplyCpu(CPUFreq.ApplyCpu applyCpu, RootUtils.SU su, Context context) {
        List<String> commands = new ArrayList<>();
        boolean cpulock = Utils.existFile(CPUFreq.CPU_LOCK_FREQ, su);
        if (cpulock) {
            commands.add(Control.write("0", CPUFreq.CPU_LOCK_FREQ));
        }
        boolean mpdecision = Utils.hasProp(MPDecision.HOTPLUG_MPDEC, su)
                && Utils.isPropRunning(MPDecision.HOTPLUG_MPDEC, su);
        if (mpdecision) {
            commands.add(Control.stopService(MPDecision.HOTPLUG_MPDEC));
        }
        for (int i = applyCpu.getMin(); i <= applyCpu.getMax(); i++) {
            boolean offline = !Utils.existFile(Utils.strFormat(applyCpu.getPath(), i), su);

            List<Integer> bigCpuRange = applyCpu.getBigCpuRange();
            List<Integer> LITTLECpuRange = applyCpu.getLITTLECpuRange();
            String coreCtlMinPath = null;
            String msmPerformanceMinPath = null;
            if (offline) {

                if (applyCpu.isBigLITTLE()) {
                    if (Utils.existFile(Utils.strFormat(CoreCtl.CORE_CTL, i), su)) {
                        coreCtlMinPath = Utils.strFormat(CoreCtl.CORE_CTL + CoreCtl.MIN_CPUS, i);
                        commands.add(Control.write(String.valueOf(bigCpuRange.size()), coreCtlMinPath));
                    }

                    if (Utils.existFile(MSMPerformance.MAX_CPUS, su)) {
                        msmPerformanceMinPath = MSMPerformance.MAX_CPUS;
                        commands.add(Control.write(LITTLECpuRange.size() + ":" + bigCpuRange.size(),
                                msmPerformanceMinPath));
                    }
                }

                commands.add(Control.write("1", Utils.strFormat(CPUFreq.CPU_ONLINE, i)));
            }
            commands.add(Control.chmod("644", Utils.strFormat(applyCpu.getPath(), i)));
            commands.add(Control.write(applyCpu.getValue(), Utils.strFormat(applyCpu.getPath(), i)));
            commands.add(Control.chmod("444", Utils.strFormat(applyCpu.getPath(), i)));
            if (offline) {

                if (coreCtlMinPath != null) {
                    commands.add(Control.write(String.valueOf(context == null ?
                                    CPUFreq.getInstance().mCoreCtlMinCpu :
                                    AppSettings.getCoreCtlMinCpusBig(context)),
                            coreCtlMinPath));
                }
                if (msmPerformanceMinPath != null) {
                    commands.add(Control.write("-1:-1", msmPerformanceMinPath));
                }

                commands.add(Control.write("0", Utils.strFormat(CPUFreq.CPU_ONLINE, i)));
            }
        }
        if (mpdecision) {
            commands.add(Control.startService(MPDecision.HOTPLUG_MPDEC));
        }
        if (cpulock) {
            commands.add(Control.write("1", CPUFreq.CPU_LOCK_FREQ));
        }
        return commands;
    }

    public static class CancelReceiver extends BroadcastReceiver {

        @Override
        public void onReceive(Context context, Intent intent) {
            CountDownLatch canceled = sActiveApply.get();
            if (canceled != null) {
                canceled.countDown();
            }
        }

    }

}
