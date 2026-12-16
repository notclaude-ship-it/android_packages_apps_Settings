/*
 * Copyright (C) 2026 The LineageOS Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.settings.system;

import android.app.settings.SettingsEnums;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.BatteryConsumer;
import android.os.BatteryStatsManager;
import android.os.BatteryUsageStats;
import android.os.BatteryUsageStatsQuery;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.UidBatteryConsumer;
import android.util.Log;

import androidx.preference.Preference;
import androidx.preference.PreferenceScreen;

import com.android.settings.R;
import com.android.settings.SettingsPreferenceFragment;

import java.util.ArrayList;
import java.util.List;

/**
 * Settings > System > Advanced features > Battery explained: what used the battery since the
 * last full charge, as sentences ("Discord kept the phone awake 47 min").
 */
public class ExtrasBatterySettings extends SettingsPreferenceFragment {
    private static final String TAG = "ExtrasBattery";
    private static final int MAX_APPS = 10;

    private static final class Line {
        final String title;
        final String text;
        final double power;

        Line(String title, String text, double power) {
            this.title = title;
            this.text = text;
            this.power = power;
        }
    }

    @Override
    public int getMetricsCategory() {
        return SettingsEnums.PAGE_UNKNOWN;
    }

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        final PreferenceScreen screen =
                getPreferenceManager().createPreferenceScreen(getPrefContext());
        screen.setTitle(R.string.ex_battery);
        setPreferenceScreen(screen);
        final Preference loading = new Preference(getPrefContext());
        loading.setTitle(R.string.ex_battery_loading);
        loading.setSelectable(false);
        screen.addPreference(loading);
        final Context app = getPrefContext().getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            final List<Line> lines = load(app);
            main.post(() -> show(lines));
        }, "ExtrasBattery").start();
    }

    private void show(List<Line> lines) {
        final PreferenceScreen screen = getPreferenceScreen();
        if (screen == null || getContext() == null) return;
        screen.removeAll();
        if (lines.isEmpty()) {
            final Preference p = new Preference(getPrefContext());
            p.setTitle(R.string.ex_battery_none);
            p.setSelectable(false);
            screen.addPreference(p);
            return;
        }
        for (Line l : lines) {
            final Preference p = new Preference(getPrefContext());
            p.setTitle(l.title);
            p.setSummary(l.text);
            p.setSelectable(false);
            screen.addPreference(p);
        }
    }

    private static String duration(long ms) {
        final long min = ms / 60_000;
        if (min < 60) return min + " min";
        final long h = min / 60;
        final long m = min % 60;
        return m == 0 ? h + " h" : h + " h " + (m < 10 ? "0" : "") + m;
    }

    private static String percent(double part, double total) {
        if (total <= 0) return "0 %";
        final double p = part * 100 / total;
        return p < 1 ? "< 1 %" : Math.round(p) + " %";
    }

    private static String label(PackageManager pm, int uid) {
        if (uid < Process.FIRST_APPLICATION_UID) return "Système Android";
        final String[] pkgs = pm.getPackagesForUid(uid);
        if (pkgs == null || pkgs.length == 0) return "Appli supprimée";
        try {
            final ApplicationInfo ai = pm.getApplicationInfo(pkgs[0], 0);
            return ai.loadLabel(pm).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return pkgs[0];
        }
    }

    private static List<Line> load(Context context) {
        final List<Line> out = new ArrayList<>();
        final BatteryStatsManager bsm = context.getSystemService(BatteryStatsManager.class);
        if (bsm == null) return out;
        try (BatteryUsageStats stats = bsm.getBatteryUsageStats(
                new BatteryUsageStatsQuery.Builder().includeProcessStateData().build())) {
            final double total = stats.getConsumedPower();
            if (total <= 0) return out;
            final long since = System.currentTimeMillis() - stats.getStatsStartTimestamp();
            out.add(new Line(context.getString(R.string.ex_battery_since),
                    "Il y a " + duration(since) + ", " + Math.round(total) + " mAh consommés.",
                    Double.MAX_VALUE));

            final BatteryConsumer device = stats.getAggregateBatteryConsumer(
                    BatteryUsageStats.AGGREGATE_BATTERY_CONSUMER_SCOPE_DEVICE);
            final double screen = device.getConsumedPower(BatteryConsumer.POWER_COMPONENT_SCREEN);
            final long screenMs = device.getUsageDurationMillis(
                    BatteryConsumer.POWER_COMPONENT_SCREEN);
            if (screen > 0) {
                out.add(new Line("Écran", "L'écran a pris " + percent(screen, total)
                        + " de la batterie en " + duration(screenMs) + " allumé.", screen));
            }
            final double radio = device.getConsumedPower(
                    BatteryConsumer.POWER_COMPONENT_MOBILE_RADIO);
            if (radio * 100 / total >= 3) {
                out.add(new Line("Réseau mobile", "Le réseau mobile a pris "
                        + percent(radio, total) + " (signal faible ou données).", radio));
            }

            final PackageManager pm = context.getPackageManager();
            final List<Line> apps = new ArrayList<>();
            for (UidBatteryConsumer u : stats.getUidBatteryConsumers()) {
                final double power = u.getConsumedPower();
                if (power * 100 / total < 0.5) continue;
                final long fg = u.getTimeInStateMs(UidBatteryConsumer.STATE_FOREGROUND);
                final long bg = u.getTimeInStateMs(UidBatteryConsumer.STATE_BACKGROUND);
                final long wake = u.getUsageDurationMillis(
                        BatteryConsumer.POWER_COMPONENT_WAKELOCK);
                final long gps = u.getUsageDurationMillis(BatteryConsumer.POWER_COMPONENT_GNSS);
                final String name = label(pm, u.getUid());
                final StringBuilder sb = new StringBuilder();
                sb.append(name).append(" a pris ").append(percent(power, total));
                final List<String> parts = new ArrayList<>();
                if (fg >= 60_000) parts.add(duration(fg) + " à l'écran");
                if (bg >= 60_000) parts.add(duration(bg) + " en arrière-plan");
                if (!parts.isEmpty()) sb.append(" : ").append(String.join(", ", parts));
                if (wake >= 5 * 60_000) {
                    sb.append(parts.isEmpty() ? " : " : ", dont ")
                            .append(duration(wake)).append(" à garder le téléphone éveillé");
                }
                if (gps >= 60_000) {
                    sb.append(". Localisation GPS pendant ").append(duration(gps));
                }
                sb.append('.');
                apps.add(new Line(name, sb.toString(), power));
            }
            apps.sort((a, b) -> Double.compare(b.power, a.power));
            out.addAll(apps.subList(0, Math.min(MAX_APPS, apps.size())));
        } catch (Exception e) {
            Log.w(TAG, "Battery usage", e);
        }
        return out;
    }
}
