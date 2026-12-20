package com.folda.launcher;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Pure local SharedPreferences store for language, custom shortcuts, and recent folders. */
public final class PrefsStore {
    private static final String PREFS_NAME = "folda_prefs";
    private static final String KEY_LOCALE = "locale";
    private static final String KEY_CUSTOM_SHORTCUTS = "custom_shortcuts";
    private static final String KEY_RECENTS = "recent_folders";
    private static final int MAX_RECENTS = 6;

    public static final class ShortcutEntry {
        public final String label;
        public final String folderPath;

        public ShortcutEntry(String label, String folderPath) {
            this.label = label;
            this.folderPath = folderPath;
        }
    }

    private PrefsStore() {}

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static String getLocale(Context context) {
        return prefs(context).getString(KEY_LOCALE, "");
    }

    public static void setLocale(Context context, String tag) {
        prefs(context).edit().putString(KEY_LOCALE, tag == null ? "" : tag).apply();
    }

    public static List<ShortcutEntry> getCustomShortcuts(Context context) {
        List<ShortcutEntry> list = new ArrayList<>();
        String raw = prefs(context).getString(KEY_CUSTOM_SHORTCUTS, "[]");
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.optJSONObject(i);
                if (obj == null) continue;
                String label = obj.optString("label", "").trim();
                String path = obj.optString("path", "").trim();
                if (!label.isEmpty() && !path.isEmpty()) {
                    list.add(new ShortcutEntry(label, path));
                }
            }
        } catch (JSONException ignored) {
        }
        return list;
    }

    public static void saveCustomShortcuts(Context context, List<ShortcutEntry> items) {
        JSONArray array = new JSONArray();
        for (ShortcutEntry item : items) {
            JSONObject obj = new JSONObject();
            try {
                obj.put("label", item.label);
                obj.put("path", item.folderPath);
                array.put(obj);
            } catch (JSONException ignored) {
            }
        }
        prefs(context).edit().putString(KEY_CUSTOM_SHORTCUTS, array.toString()).apply();
    }

    public static List<ShortcutEntry> getRecents(Context context) {
        List<ShortcutEntry> list = new ArrayList<>();
        String raw = prefs(context).getString(KEY_RECENTS, "[]");
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.optJSONObject(i);
                if (obj == null) continue;
                String label = obj.optString("label", "").trim();
                String path = obj.optString("path", "").trim();
                if (!label.isEmpty()) {
                    list.add(new ShortcutEntry(label, path));
                }
            }
        } catch (JSONException ignored) {
        }
        return list;
    }

    public static void recordRecent(Context context, String label, String folderPath) {
        List<ShortcutEntry> current = getRecents(context);
        List<ShortcutEntry> updated = new ArrayList<>();
        updated.add(new ShortcutEntry(label, folderPath == null ? "" : folderPath));
        for (ShortcutEntry entry : current) {
            if (!entry.folderPath.equalsIgnoreCase(folderPath == null ? "" : folderPath)) {
                updated.add(entry);
            }
            if (updated.size() >= MAX_RECENTS) break;
        }
        JSONArray array = new JSONArray();
        for (ShortcutEntry item : updated) {
            JSONObject obj = new JSONObject();
            try {
                obj.put("label", item.label);
                obj.put("path", item.folderPath);
                array.put(obj);
            } catch (JSONException ignored) {
            }
        }
        prefs(context).edit().putString(KEY_RECENTS, array.toString()).apply();
    }
}
