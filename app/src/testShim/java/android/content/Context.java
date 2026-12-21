// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

package android.content;

import android.content.res.Resources;
import android.os.Looper;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public class Context {
    public static final int MODE_PRIVATE = 0;

    private final Resources resources = new Resources();
    private final ConcurrentHashMap<String, InMemoryPrefs> prefsMap = new ConcurrentHashMap<>();

    public Context getApplicationContext() { return this; }
    public Resources getResources() { return resources; }
    public String getPackageName() { return "com.airgames"; }
    public Looper getMainLooper() { return Looper.getMainLooper(); }
    public Object getSystemService(String name) { return null; }
    public int checkSelfPermission(String permission) { return 0; }
    public ComponentName startService(Intent service) { return null; }
    public ComponentName startForegroundService(Intent service) { return null; }

    public SharedPreferences getSharedPreferences(String name, int mode) {
        return prefsMap.computeIfAbsent(name == null ? "default" : name, k -> new InMemoryPrefs());
    }

    private static final class InMemoryPrefs implements SharedPreferences {
        private final ConcurrentHashMap<String, Object> data = new ConcurrentHashMap<>();

        @Override public Map<String, ?> getAll() { return new HashMap<>(data); }
        @Override public String getString(String key, String defValue) {
            Object v = data.get(key);
            return v instanceof String ? (String) v : defValue;
        }
        @SuppressWarnings("unchecked")
        @Override public Set<String> getStringSet(String key, Set<String> defValues) {
            Object v = data.get(key);
            return v instanceof Set<?> ? (Set<String>) v : defValues;
        }
        @Override public int getInt(String key, int defValue) {
            Object v = data.get(key);
            return v instanceof Integer ? (Integer) v : defValue;
        }
        @Override public long getLong(String key, long defValue) {
            Object v = data.get(key);
            return v instanceof Long ? (Long) v : defValue;
        }
        @Override public float getFloat(String key, float defValue) {
            Object v = data.get(key);
            return v instanceof Float ? (Float) v : defValue;
        }
        @Override public boolean getBoolean(String key, boolean defValue) {
            Object v = data.get(key);
            return v instanceof Boolean ? (Boolean) v : defValue;
        }
        @Override public boolean contains(String key) { return data.containsKey(key); }
        @Override public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {}
        @Override public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {}
        @Override public Editor edit() {
            return new Editor() {
                private final HashMap<String, Object> staged = new HashMap<>();
                private boolean clearFirst = false;

                @Override public Editor putString(String k, String v) { staged.put(k, v); return this; }
                @Override public Editor putStringSet(String k, Set<String> v) { staged.put(k, v); return this; }
                @Override public Editor putInt(String k, int v) { staged.put(k, v); return this; }
                @Override public Editor putLong(String k, long v) { staged.put(k, v); return this; }
                @Override public Editor putFloat(String k, float v) { staged.put(k, v); return this; }
                @Override public Editor putBoolean(String k, boolean v) { staged.put(k, v); return this; }
                @Override public Editor remove(String k) { staged.put(k, this); return this; }
                @Override public Editor clear() { clearFirst = true; staged.clear(); return this; }
                @Override public boolean commit() { apply(); return true; }
                @Override public void apply() {
                    if (clearFirst) data.clear();
                    for (Map.Entry<String, Object> e : staged.entrySet()) {
                        if (e.getValue() == this || e.getValue() == null) data.remove(e.getKey());
                        else data.put(e.getKey(), e.getValue());
                    }
                }
            };
        }
    }
}
