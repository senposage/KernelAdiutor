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
import com.grarak.kerneladiutor.utils.kernel.cpu.T227UDVFS;
import com.grarak.kerneladiutor.utils.kernel.gpu.T227GPU;
import com.grarak.kerneladiutor.utils.kernel.vm.ZRAM;
import com.grarak.kerneladiutor.utils.kernel.cpuhotplug.CoreCtl;
import com.grarak.kerneladiutor.utils.kernel.cpuhotplug.MPDecision;
import com.grarak.kerneladiutor.utils.kernel.gpu.GameRenderScale;
import com.grarak.kerneladiutor.utils.kernel.gpu.SurfaceFlingerUpscaler;
import com.grarak.kerneladiutor.utils.root.Control;
import com.grarak.kerneladiutor.utils.root.RootFile;
import com.grarak.kerneladiutor.utils.root.RootUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * Created by willi on 24.11.17.
 */

public class ApplyOnBoot {

    private static final String TAG = ApplyOnBoot.class.getSimpleName();
    private static boolean sCancel;

    public interface ApplyOnBootListener {
        void onFinish();
    }

    public static boolean apply(ApplyOnBootService service, final ApplyOnBootListener listener) {
        if (!AppSettings.getBoolean(ApplyOnBootFragment
                .getAssignment(CPUHotplugFragment.class), false, service)) {
            AppSettings.resetCoreCtlMinCpusBig(service);
        }

        Control.removeLegacyT227USettings(service);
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
                boolean categoryEnabled = GameRenderScale.BOOT_CATEGORY.equals(item.getCategory())
                        ? Build.VERSION.SDK_INT >= 34
                        : AppSettings.getBoolean(item.getCategory(), false, service);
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

        new Thread(new Runnable() {
            @Override
            public void run() {
                sCancel = false;
                for (int i = 0; i < seconds; i++) {
                    if (!hideNotification) {
                        if (sCancel) {
                            break;
                        }
                        builder.setContentText(service.getString(R.string.apply_on_boot_text, seconds - i));
                        builder.setProgress(seconds, i, false);
                        service.startForeground(NotificationId.APPLY_ON_BOOT, builder.build());
                    }
                    try {
                        Thread.sleep(1000);
                    } catch (InterruptedException e) {
                        e.printStackTrace();
                    }
                }
                if (!hideNotification) {
                    if (confirmationNotification) {
                        builderComplete.setContentText(service.getString(sCancel ? R.string.apply_on_boot_canceled :
                                R.string.apply_on_boot_complete));

                        NotificationManager manager = (NotificationManager)
                                service.getSystemService(Context.NOTIFICATION_SERVICE);
                        manager.notify(NotificationId.APPLY_ON_BOOT_CONFIRMATION, builderComplete.build());
                    }

                    if (sCancel) {
                        sCancel = false;
                        listener.onFinish();
                        return;
                    }
                }
                RootUtils.SU su = new RootUtils.SU(true, TAG);

                if (initdEnabled) {
                    RootUtils.mount(true, "/system", su);
                    su.runCommand("for i in `ls /system/etc/init.d`;do chmod 755 $i;done");
                    su.runCommand("[ -d /system/etc/init.d ] && run-parts /system/etc/init.d");
                    RootUtils.mount(false, "/system", su);
                }

                List<String> commands = new ArrayList<>();
                List<Settings.SettingsItem> savedSettings = settings.getAllSettings();
                String zramBootCommand = null;
                String gpuRailTargets = null;
                String gpuClockCommand = null;
                for (Settings.SettingsItem item : savedSettings) {
                    if (ApplyOnBootFragment.VM.equals(item.getCategory())
                            && ZRAM.isSizeSetting(item.getId())) {
                        zramBootCommand = ZRAM.bootCommand(item.getSetting(), service);
                    }
                    if (ApplyOnBootFragment.GPU.equals(item.getCategory())
                            && Boolean.TRUE.equals(mCategoryEnabled.get(item.getCategory()))) {
                        if (T227GPU.RAILS_SETTING.equals(item.getId())) {
                            gpuRailTargets = item.getSetting();
                        } else if (T227GPU.isMaximumFrequencySetting(item.getId())) {
                            gpuClockCommand = item.getSetting();
                        }
                    }
                }
                boolean zramQueued = false;
                boolean t227u = T227UDVFS.supported();
                boolean sharedVcore = T227GPU.hasVcoreControl();
                for (Settings.SettingsItem item : savedSettings) {
                    String category = item.getCategory();
                    String setting = item.getSetting();
                    String id = item.getId();
                    CPUFreq.ApplyCpu applyCpu;
                    if (Boolean.TRUE.equals(mCategoryEnabled.get(category))) {
                        if (GameRenderScale.BOOT_CATEGORY.equals(category)) {
                            boolean restored = SurfaceFlingerUpscaler.BOOT_SETTING.equals(id)
                                    ? SurfaceFlingerUpscaler.restore(setting, su)
                                    : GameRenderScale.restore(id, setting, su);
                            if (!restored) Log.e(TAG, "Could not verify display setting " + id);
                            continue;
                        }
                        if (ApplyOnBootFragment.GPU.equals(category)
                                && (T227GPU.RAILS_SETTING.equals(id)
                                || (sharedVcore && T227GPU.isLegacyPerBinVoltageSetting(id))
                                || (gpuRailTargets != null && T227GPU.isMaximumFrequencySetting(id)))) {
                            continue;
                        }
                        if (t227u && ApplyOnBootFragment.CPU.equals(category)
                                && T227UDVFS.isLegacyOnlineCommand(setting)) {
                            continue;
                        }
                        if (zramBootCommand != null && ApplyOnBootFragment.VM.equals(category)
                                && ZRAM.isSetupSetting(id)) {
                            if (!zramQueued && ZRAM.isSizeSetting(id)) {
                                if (!script) commands.add(zramBootCommand);
                                zramQueued = true;
                            }
                            continue;
                        }
                        /* Old generic CPU entries may contain a per-core
                         * policy action.  On suez that helper toggles CPU
                         * online state while restoring a value, which is not
                         * safe with MTK HPS.  New suez entries are direct
                         * per-cluster settings and do not use this format. */
                        if (SuezDVFS.supported() && category.equals(ApplyOnBootFragment.CPU)
                                && setting.startsWith("#")) {
                            continue;
                        }
                        if (category.equals(ApplyOnBootFragment.CPU)
                                && id.contains("%d")
                                && setting.startsWith("#")
                                && ((applyCpu =
                                new CPUFreq.ApplyCpu(setting.substring(1))).toString() != null)) {
                            synchronized (this) {
                                commands.addAll(getApplyCpu(applyCpu, su, service));
                            }
                        } else {
                            commands.add(setting);
                        }
                    }
                }

                if (script) {
                    StringBuilder s = new StringBuilder("#!/system/bin/sh\n\n");
                    for (String command : commands) {
                        s.append(command).append("\n");
                    }
                    RootFile file = new RootFile("/data/local/tmp/kerneladiutortmp.sh", su);
                    file.mkdir();
                    file.write(s.toString(), false);
                    file.execute();
                    // RootFile's line-by-line writer does not preserve the
                    // quoting of this multi-line shell transaction.
                    if (zramQueued) su.runCommand(zramBootCommand);
                } else {
                    for (String command : commands) {
                        synchronized (this) {
                            su.runCommand(command);
                        }
                    }
                }
                if (gpuRailTargets != null) {
                    if (T227GPU.restoreRails(su, gpuRailTargets)) {
                        if (gpuClockCommand != null) su.runCommand(gpuClockCommand);
                    } else {
                        Log.e(TAG, "T227U GPU rail restore failed. Skipped the saved clock ceiling.");
                    }
                }
                for (String script : mCustomControls.keySet()) {
                    RootFile file = new RootFile("/data/local/tmp/kerneladiutortmp.sh", su);
                    file.mkdir();
                    file.write(script, false);
                    file.execute(mCustomControls.get(script));
                }

                List<String> profileCommands = new ArrayList<>();
                for (String command : mProfiles) {
                    if (t227u && T227UDVFS.isLegacyOnlineCommand(command)) {
                        continue;
                    }
                    CPUFreq.ApplyCpu applyCpu;
                    if (command.startsWith("#")
                            && ((applyCpu =
                            new CPUFreq.ApplyCpu(command.substring(1))).toString() != null)) {
                        synchronized (this) {
                            profileCommands.addAll(getApplyCpu(applyCpu, su, service));
                        }
                    }
                    profileCommands.add(command);
                }

                if (script) {
                    StringBuilder s = new StringBuilder("#!/system/bin/sh\n\n");
                    for (String command : profileCommands) {
                        s.append(command).append("\n");
                    }
                    RootFile file = new RootFile("/data/local/tmp/kerneladiutortmp.sh", su);
                    file.mkdir();
                    file.write(s.toString(), false);
                    file.execute();
                } else {
                    for (String command : profileCommands) {
                        synchronized (this) {
                            su.runCommand(command);
                        }
                    }
                }

                su.close();

                if (toast) {
                    handler.post(() -> Utils.toast(R.string.apply_on_boot_complete, service));
                }

                listener.onFinish();
            }
        }).start();
        return true;
    }

    public static List<String> getApplyCpu(CPUFreq.ApplyCpu applyCpu, RootUtils.SU su) {
        return getApplyCpu(applyCpu, su, null);
    }

    private static List<String> getApplyCpu(CPUFreq.ApplyCpu applyCpu, RootUtils.SU su, Context context) {
        List<String> commands = new ArrayList<>();
        if (T227UDVFS.supported() && T227UDVFS.isLegacyGovernorPath(applyCpu.getPath())) {
            commands.add(Control.write(applyCpu.getValue(), T227UDVFS.getGovernorPath(applyCpu.getMin())));
            if (T227UDVFS.isLPolicy(applyCpu.getMin()) && !T227UDVFS.isLPolicy(applyCpu.getMax())) {
                commands.add(Control.write(applyCpu.getValue(), T227UDVFS.getGovernorPath(applyCpu.getMax())));
            }
            return commands;
        }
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
            sCancel = true;
        }

    }

}
