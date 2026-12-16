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

import android.app.AlertDialog;
import android.app.settings.SettingsEnums;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.ContentResolver;
import android.content.pm.UserInfo;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.UserManager;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.widget.EditText;
import android.widget.Toast;

import androidx.preference.EditTextPreference;
import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceDataStore;

import com.android.settings.R;
import com.android.settings.SettingsPreferenceFragment;

import org.json.JSONArray;
import org.json.JSONObject;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Settings > System > Advanced features.
 *
 * Every preference is stored in {@link Settings.Secure} under its key, which SystemUI watches
 * (com.android.systemui.extras). The decoy code is never stored: only a salted hash of it.
 */
public class ExtrasSettings extends SettingsPreferenceFragment {

    private static final String KEY_ROOM_RULES = "extra_aod_room_rules";
    private static final String KEY_HOME_SSID = "extra_home_ssid";
    private static final String KEY_DECOY_HASH = "extra_decoy_hash";
    private static final String KEY_DECOY_USER = "extra_decoy_user";
    private static final String KEY_HA_TOKEN = "extra_ha_token";
    private static final String HOME_SLOT = "extra_home_slot_";

    /** Same names as SystemUI's ExtrasAod.ELEMENTS. */
    private static final String[] ELEMENTS = {
        "timeline", "art", "message", "timer", "servers", "visualizer", "pills",
    };
    private static final int[] ELEMENT_LABELS = {
        R.string.ex_el_timeline, R.string.ex_el_art, R.string.ex_el_message, R.string.ex_el_timer,
        R.string.ex_el_servers, R.string.ex_el_visualizer, R.string.ex_el_pills,
    };

    @Override
    public int getMetricsCategory() {
        return SettingsEnums.PAGE_UNKNOWN;
    }

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        getPreferenceManager().setPreferenceDataStore(new SecureStore(getContentResolver()));
        addPreferencesFromResource(R.xml.extras_settings);

        // Plain text values show their value as summary.
        for (String key : new String[] {"extra_aod_message_prefix", "extra_servers_list",
                "extra_urgent_words", "extra_pc_url", "extra_build_url", "extra_ha_url"}) {
            final EditTextPreference p = findPreference(key);
            if (p != null) {
                p.setSummaryProvider(pref -> {
                    final String v = ((EditTextPreference) pref).getText();
                    return TextUtils.isEmpty(v) ? getString(R.string.ex_empty) : v;
                });
            }
        }
        for (String key : new String[] {"extra_away_hours", "extra_auto_dismiss_min",
                "extra_alarm_check_min", "extra_smart_sleep_min", "extra_clipboard_expire",
                "extra_focus_minutes"}) {
            final ListPreference p = findPreference(key);
            if (p != null) p.setSummaryProvider(ListPreference.SimpleSummaryProvider.getInstance());
        }
        setupMuteUntil();
        setupWatch();
        setupHomeSlots();
        setupToken();
        setupRooms();
        setupHomeSsid();
        setupDecoy();
    }

    private ContentResolver cr() {
        return getContentResolver();
    }

    /** SSID of the connected Wi-Fi, or null. */
    private String currentSsid() {
        final WifiManager wm = getPrefContext().getSystemService(WifiManager.class);
        final WifiInfo info = wm != null ? wm.getConnectionInfo() : null;
        if (info == null) return null;
        String ssid = info.getSSID();
        if (ssid == null || ssid.equals(WifiManager.UNKNOWN_SSID) || ssid.isEmpty()) return null;
        if (ssid.length() > 1 && ssid.startsWith("\"") && ssid.endsWith("\"")) {
            ssid = ssid.substring(1, ssid.length() - 1);
        }
        return ssid;
    }

    private void toast(int res) {
        Toast.makeText(getPrefContext(), res, Toast.LENGTH_SHORT).show();
    }

    private void setupMuteUntil() {
        final ListPreference p = findPreference("extra_mute_until");
        final CharSequence[] labels = new CharSequence[24];
        final CharSequence[] values = new CharSequence[24];
        for (int h = 0; h < 24; h++) {
            labels[h] = h + " h";
            values[h] = String.valueOf(h);
        }
        p.setEntries(labels);
        p.setEntryValues(values);
        p.setSummaryProvider(ListPreference.SimpleSummaryProvider.getInstance());
    }

    private void setupWatch() {
        final ListPreference p = findPreference("extra_watch_address");
        final List<CharSequence> labels = new ArrayList<>();
        final List<CharSequence> values = new ArrayList<>();
        try {
            final BluetoothManager bm = getPrefContext().getSystemService(BluetoothManager.class);
            final BluetoothAdapter adapter = bm != null ? bm.getAdapter() : null;
            if (adapter != null && adapter.getBondedDevices() != null) {
                for (BluetoothDevice d : adapter.getBondedDevices()) {
                    final String name = d.getAlias() != null ? d.getAlias() : d.getName();
                    labels.add((name != null ? name : "?") + " (" + d.getAddress() + ")");
                    values.add(d.getAddress());
                }
            }
        } catch (SecurityException e) {
            // No Bluetooth permission: the list stays empty.
        }
        p.setEntries(labels.toArray(new CharSequence[0]));
        p.setEntryValues(values.toArray(new CharSequence[0]));
        p.setSummaryProvider(pref -> {
            final CharSequence e = ((ListPreference) pref).getEntry();
            return e != null ? e : getString(R.string.ex_empty);
        });
    }

    private void setupHomeSlots() {
        for (int i = 1; i <= 8; i++) {
            final EditTextPreference p = findPreference(HOME_SLOT + i);
            p.setTitle(getString(R.string.ex_home_slot, i));
            p.setDependency("extra_home_menu");
            p.setSummaryProvider(pref -> {
                final String v = ((EditTextPreference) pref).getText();
                return TextUtils.isEmpty(v) ? getString(R.string.ex_empty) : v;
            });
        }
    }

    private void setupToken() {
        final EditTextPreference p = findPreference(KEY_HA_TOKEN);
        p.setSummaryProvider(pref -> TextUtils.isEmpty(((EditTextPreference) pref).getText())
                ? getString(R.string.ex_ha_token_unset) : getString(R.string.ex_ha_token_set));
        p.setOnBindEditTextListener(edit -> edit.setInputType(
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD));
    }

    private void setupHomeSsid() {
        final Preference p = findPreference("extra_home_ssid_set");
        updateHomeSsid(p);
        p.setOnPreferenceClickListener(pref -> {
            final String ssid = currentSsid();
            if (ssid == null) {
                toast(R.string.ex_no_wifi);
                return true;
            }
            Settings.Secure.putString(cr(), KEY_HOME_SSID, ssid);
            updateHomeSsid(pref);
            return true;
        });
    }

    private void updateHomeSsid(Preference p) {
        final String ssid = Settings.Secure.getString(cr(), KEY_HOME_SSID);
        p.setSummary(TextUtils.isEmpty(ssid) ? getString(R.string.ex_home_ssid_none) : ssid);
    }

    // Rooms ------------------------------------------------------------------------------------

    private JSONObject rules() {
        try {
            final String s = Settings.Secure.getString(cr(), KEY_ROOM_RULES);
            return new JSONObject(TextUtils.isEmpty(s) ? "{}" : s);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private void setupRooms() {
        final Preference configure = findPreference("extra_room_configure");
        configure.setDependency("extra_aod_rooms");
        updateRoomsSummary(configure);
        configure.setOnPreferenceClickListener(pref -> {
            final String ssid = currentSsid();
            if (ssid == null) {
                toast(R.string.ex_no_wifi);
                return true;
            }
            final JSONObject rules = rules();
            final JSONArray current = rules.optJSONArray(ssid);
            final Set<String> shown = new HashSet<>();
            if (current != null) {
                for (int i = 0; i < current.length(); i++) shown.add(current.optString(i));
            }
            final boolean[] checked = new boolean[ELEMENTS.length];
            final CharSequence[] labels = new CharSequence[ELEMENTS.length];
            for (int i = 0; i < ELEMENTS.length; i++) {
                checked[i] = current == null || shown.contains(ELEMENTS[i]);
                labels[i] = getString(ELEMENT_LABELS[i]);
            }
            new AlertDialog.Builder(getPrefContext())
                    .setTitle(ssid)
                    .setMultiChoiceItems(labels, checked, (d, which, isChecked) ->
                            checked[which] = isChecked)
                    .setPositiveButton(android.R.string.ok, (d, w) -> {
                        try {
                            final JSONArray list = new JSONArray();
                            for (int i = 0; i < ELEMENTS.length; i++) {
                                if (checked[i]) list.put(ELEMENTS[i]);
                            }
                            rules.put(ssid, list);
                            Settings.Secure.putString(cr(), KEY_ROOM_RULES, rules.toString());
                            updateRoomsSummary(pref);
                        } catch (Exception e) {
                            // Nothing saved.
                        }
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
            return true;
        });
        final Preference clear = findPreference("extra_room_clear");
        clear.setDependency("extra_aod_rooms");
        clear.setOnPreferenceClickListener(pref -> {
            Settings.Secure.putString(cr(), KEY_ROOM_RULES, null);
            updateRoomsSummary(configure);
            return true;
        });
    }

    private void updateRoomsSummary(Preference p) {
        final JSONObject rules = rules();
        final List<String> names = new ArrayList<>();
        final java.util.Iterator<String> it = rules.keys();
        while (it.hasNext()) names.add(it.next());
        p.setSummary(names.isEmpty() ? getString(R.string.ex_empty) : TextUtils.join(", ", names));
    }

    // Decoy code -------------------------------------------------------------------------------

    private void setupDecoy() {
        final Preference set = findPreference("extra_decoy_set");
        set.setDependency("extra_decoy_pin");
        updateDecoySummary(set);
        set.setOnPreferenceClickListener(pref -> {
            final EditText input = new EditText(getPrefContext());
            input.setInputType(InputType.TYPE_CLASS_NUMBER
                    | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
            new AlertDialog.Builder(getPrefContext())
                    .setTitle(R.string.ex_decoy_set)
                    .setView(input)
                    .setPositiveButton(android.R.string.ok, (d, w) -> {
                        final String code = input.getText().toString().trim();
                        if (code.length() < 4) {
                            toast(R.string.ex_decoy_same);
                            return;
                        }
                        final byte[] saltBytes = new byte[8];
                        new SecureRandom().nextBytes(saltBytes);
                        final String salt = hex(saltBytes);
                        Settings.Secure.putString(cr(), KEY_DECOY_HASH,
                                salt + ":" + hash(salt, code));
                        updateDecoySummary(pref);
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
            return true;
        });
        final Preference create = findPreference("extra_decoy_create");
        create.setDependency("extra_decoy_pin");
        updateDecoyUser(create);
        create.setOnPreferenceClickListener(pref -> {
            final UserManager um = getPrefContext().getSystemService(UserManager.class);
            UserInfo user = null;
            try {
                user = um.createUser("Espace", UserManager.USER_TYPE_FULL_SECONDARY, 0);
            } catch (Exception e) {
                // Handled below.
            }
            if (user == null) {
                toast(R.string.ex_decoy_user_fail);
                return true;
            }
            Settings.Secure.putInt(cr(), KEY_DECOY_USER, user.id);
            updateDecoyUser(pref);
            return true;
        });
    }

    private void updateDecoySummary(Preference p) {
        p.setSummary(TextUtils.isEmpty(Settings.Secure.getString(cr(), KEY_DECOY_HASH))
                ? R.string.ex_decoy_set_none : R.string.ex_decoy_set_done);
    }

    private void updateDecoyUser(Preference p) {
        final int id = Settings.Secure.getInt(cr(), KEY_DECOY_USER, -1);
        if (id > 0) {
            p.setSummary(getString(R.string.ex_decoy_user_ok, id));
        } else {
            p.setSummary(R.string.ex_decoy_create_sum);
        }
    }

    /** Same as SystemUI's ExtrasHooks.hash: hex(sha256(salt + ":" + code)). */
    private static String hash(String salt, String code) {
        try {
            return hex(MessageDigest.getInstance("SHA-256").digest(
                    (salt + ":" + code).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static String hex(byte[] bytes) {
        final StringBuilder sb = new StringBuilder();
        for (byte b : bytes) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    /** Maps preferences to Settings.Secure: booleans as 1/0, lists and texts as strings. */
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
