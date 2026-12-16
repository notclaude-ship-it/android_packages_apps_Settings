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
import android.content.ContentResolver;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.util.Pair;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import android.os.Bundle;
import android.provider.Settings;

import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceDataStore;
import androidx.preference.PreferenceScreen;

import com.android.settings.R;
import com.android.settings.SettingsPreferenceFragment;

/**
 * Settings > System > AOD audio visualizer.
 *
 * Every preference is stored in {@link Settings.Secure} under its key, which SystemUI watches
 * (com.android.systemui.aodvisualizer.AodVisualizerConfig).
 */
public class AodVisualizerSettings extends SettingsPreferenceFragment {

    private static final String KEY_COLOR_MODE = "aod_visualizer_color_mode";
    private static final String KEY_HUE = "aod_visualizer_hue";
    private static final String KEY_HUE2 = "aod_visualizer_hue2";
    private static final String KEY_SATURATION = "aod_visualizer_saturation";
    private static final String KEY_RESET = "aod_visualizer_reset";
    private static final String KEY_NIGHT_START = "night_start";
    private static final String KEY_NIGHT_END = "night_end";
    private static final String KEY_RADIAL_SLOT = "radial_menu_slot_";
    private static final int RADIAL_SLOTS = 8;
    private static final String APP_PREFIX = "app:";
    /** Built-in radial menu actions, as SystemUI's RadialMenuController names them. */
    private static final String[] RADIAL_ACTIONS = {
        "none", "torch", "camera", "music", "dnd", "messages", "timer", "screenshot",
        "wifi", "data", "rotation", "song", "clipboard", "search", "focus", "lend",
    };
    private static final int[] RADIAL_ACTION_LABELS = {
        R.string.radial_action_none, R.string.radial_action_torch,
        R.string.radial_action_camera, R.string.radial_action_music,
        R.string.radial_action_dnd, R.string.radial_action_messages,
        R.string.radial_action_timer, R.string.radial_action_screenshot,
        R.string.radial_action_wifi, R.string.radial_action_data,
        R.string.radial_action_rotation, R.string.radial_action_song,
        R.string.radial_action_clipboard, R.string.radial_action_search,
        R.string.radial_action_focus, R.string.radial_action_lend,
    };

    // Color modes, see AodVisualizerConfig.
    private static final int COLOR_CUSTOM = 2;
    private static final int COLOR_GRADIENT = 5;

    /** Every option except the main switch: cleared by "Restore defaults". */
    private static final String[] OPTIONS = {
        "aod_visualizer_style", "aod_visualizer_bars", "aod_visualizer_position",
        "aod_visualizer_height", "aod_visualizer_margin", "aod_visualizer_spacing",
        "aod_visualizer_rounded", KEY_COLOR_MODE, KEY_HUE, KEY_HUE2, KEY_SATURATION,
        "aod_visualizer_opacity", "aod_visualizer_sensitivity", "aod_visualizer_smoothing",
        "aod_visualizer_fps", "aod_visualizer_peaks", "aod_visualizer_glow",
        "aod_visualizer_center_bass", "aod_visualizer_log_scale",
        "aod_visualizer_only_playing", "aod_visualizer_burn_in",
    };

    @Override
    public int getMetricsCategory() {
        return SettingsEnums.PAGE_UNKNOWN;
    }

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        // Must be set before inflating so that every preference reads and writes Settings.Secure.
        getPreferenceManager().setPreferenceDataStore(new SecureStore(getContentResolver()));
        inflate();
    }

    private void inflate() {
        final PreferenceScreen screen = getPreferenceScreen();
        if (screen != null) {
            screen.removeAll();
        }
        addPreferencesFromResource(R.xml.aod_visualizer_settings);
        setupNightTimes();
        setupRadialSlots();

        final ListPreference colorMode = findPreference(KEY_COLOR_MODE);
        colorMode.setOnPreferenceChangeListener((pref, value) -> {
            updateColorOptions(parse((String) value));
            return true;
        });
        updateColorOptions(parse(colorMode.getValue()));

        final Preference reset = findPreference(KEY_RESET);
        reset.setOnPreferenceClickListener(pref -> {
            final ContentResolver cr = getContentResolver();
            for (String key : OPTIONS) {
                Settings.Secure.putString(cr, key, null);
            }
            // Re-inflating reads the defaults back from the XML.
            inflate();
            return true;
        });
    }

    /** Night start / end: every half hour, stored in minutes of the day. */
    private void setupNightTimes() {
        final java.text.DateFormat fmt =
                android.text.format.DateFormat.getTimeFormat(getPrefContext());
        final Calendar cal = Calendar.getInstance();
        final CharSequence[] labels = new CharSequence[48];
        final CharSequence[] values = new CharSequence[48];
        for (int i = 0; i < 48; i++) {
            cal.set(Calendar.HOUR_OF_DAY, i / 2);
            cal.set(Calendar.MINUTE, (i % 2) * 30);
            labels[i] = fmt.format(cal.getTime());
            values[i] = String.valueOf(i * 30);
        }
        for (String key : new String[] {KEY_NIGHT_START, KEY_NIGHT_END}) {
            final ListPreference pref = findPreference(key);
            pref.setEntries(labels);
            pref.setEntryValues(values);
            pref.setSummaryProvider(ListPreference.SimpleSummaryProvider.getInstance());
        }
    }

    /** Radial menu slots: the built-in actions, then every launchable app. */
    private void setupRadialSlots() {
        final List<CharSequence> labels = new ArrayList<>();
        final List<CharSequence> values = new ArrayList<>();
        for (int i = 0; i < RADIAL_ACTIONS.length; i++) {
            labels.add(getString(RADIAL_ACTION_LABELS[i]));
            values.add(RADIAL_ACTIONS[i]);
        }
        final PackageManager pm = getPrefContext().getPackageManager();
        final List<ResolveInfo> apps = pm.queryIntentActivities(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0);
        final List<Pair<String, String>> sorted = new ArrayList<>();
        final Set<String> seen = new HashSet<>();
        for (ResolveInfo ri : apps) {
            final String pkg = ri.activityInfo.packageName;
            if (seen.add(pkg)) {
                sorted.add(Pair.create(ri.loadLabel(pm).toString(), pkg));
            }
        }
        sorted.sort((a, b) -> a.first.compareToIgnoreCase(b.first));
        for (Pair<String, String> app : sorted) {
            labels.add(app.first);
            values.add(APP_PREFIX + app.second);
        }
        final CharSequence[] l = labels.toArray(new CharSequence[0]);
        final CharSequence[] v = values.toArray(new CharSequence[0]);
        for (int i = 1; i <= RADIAL_SLOTS; i++) {
            final ListPreference pref = findPreference(KEY_RADIAL_SLOT + i);
            pref.setEntries(l);
            pref.setEntryValues(v);
            pref.setSummaryProvider(ListPreference.SimpleSummaryProvider.getInstance());
        }
    }

    /** Only show the color controls that the chosen mode uses. */
    private void updateColorOptions(int mode) {
        final boolean custom = mode >= COLOR_CUSTOM && mode <= COLOR_GRADIENT;
        setVisible(KEY_HUE, custom);
        setVisible(KEY_HUE2, mode == COLOR_GRADIENT);
        setVisible(KEY_SATURATION, custom);
    }

    private void setVisible(String key, boolean visible) {
        final Preference pref = findPreference(key);
        if (pref != null) {
            pref.setVisible(visible);
        }
    }

    private static int parse(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException | NullPointerException e) {
            return 0;
        }
    }

    /** Maps preferences to Settings.Secure: booleans as 1/0, lists as their string value. */
    private static final class SecureStore extends PreferenceDataStore {
        private final ContentResolver mResolver;

        SecureStore(ContentResolver resolver) {
            mResolver = resolver;
        }

        @Override
        public void putBoolean(String key, boolean value) {
            Settings.Secure.putInt(mResolver, key, value ? 1 : 0);
        }

        @Override
        public boolean getBoolean(String key, boolean defValue) {
            return Settings.Secure.getInt(mResolver, key, defValue ? 1 : 0) != 0;
        }

        @Override
        public void putInt(String key, int value) {
            Settings.Secure.putInt(mResolver, key, value);
        }

        @Override
        public int getInt(String key, int defValue) {
            return Settings.Secure.getInt(mResolver, key, defValue);
        }

        @Override
        public void putString(String key, String value) {
            Settings.Secure.putString(mResolver, key, value);
        }

        @Override
        public String getString(String key, String defValue) {
            final String value = Settings.Secure.getString(mResolver, key);
            return value != null ? value : defValue;
        }
    }
}
