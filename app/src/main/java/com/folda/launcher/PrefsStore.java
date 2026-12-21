package com.folda.launcher;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Pure local SharedPreferences store for FOLDA v2.0.0 — zero permissions, offline only. */
public final class PrefsStore {
    public static final String THEME_SYSTEM = "system";
    public static final String THEME_DARK = "dark";
    public static final String THEME_LIGHT = "light";

    public static final String VIEW_LIST = "list";
    public static final String VIEW_GRID = "grid";

    public static final String SORT_NAME = "name";
    public static final String SORT_SIZE = "size";
    public static final String SORT_DATE = "date";
    public static final String SORT_TYPE = "type";

    private static final String PREFS_NAME = "folda_prefs";
    private static final String KEY_LOCALE = "locale";
    private static final String KEY_THEME_MODE = "theme_mode";
    private static final String KEY_VIEW_MODE = "explorer_view_mode";
    private static final String KEY_SORT_BY = "explorer_sort_by";
    private static final String KEY_SORT_ASC = "explorer_sort_asc";
    private static final String KEY_CUSTOM_SHORTCUTS = "custom_shortcuts";
    private static final String KEY_RECENTS = "recent_folders";
    private static final String KEY_RECENT_SEARCHES = "recent_searches";
    private static final String KEY_RECENT_TOOLS = "recent_tools";

    public static final int MAX_RECENTS_STORED = 12;
    public static final int MAX_RECENTS_HOME = 6;
    public static final int MAX_RECENT_SEARCHES = 6;
    public static final int MAX_RECENT_TOOLS = 4;

    public static final class ShortcutEntry {
        public final String label;
        public final String folderPath;
        public final String uriString;
        public final int itemCount;       // -1 when never calculated
        public final long lastOpenedMs;   // 0 when unknown

        public ShortcutEntry(String label, String folderPath) {
            this(label, folderPath, "", -1, 0L);
        }

        public ShortcutEntry(String label, String folderPath, String uriString) {
            this(label, folderPath, uriString, -1, 0L);
        }

        public ShortcutEntry(String label, String folderPath, String uriString, int itemCount, long lastOpenedMs) {
            this.label = label;
            this.folderPath = folderPath == null ? "" : folderPath;
            this.uriString = uriString == null ? "" : uriString;
            this.itemCount = itemCount;
            this.lastOpenedMs = lastOpenedMs;
        }

        public boolean hasUri() {
            return !uriString.isEmpty();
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

    public static String getThemeMode(Context context) {
        String mode = prefs(context).getString(KEY_THEME_MODE, THEME_SYSTEM);
        if (THEME_DARK.equals(mode) || THEME_LIGHT.equals(mode)) {
            return mode;
        }
        return THEME_SYSTEM;
    }

    public static void setThemeMode(Context context, String mode) {
        String safe = (THEME_DARK.equals(mode) || THEME_LIGHT.equals(mode)) ? mode : THEME_SYSTEM;
        prefs(context).edit().putString(KEY_THEME_MODE, safe).apply();
    }

    public static String getViewMode(Context context) {
        String m = prefs(context).getString(KEY_VIEW_MODE, VIEW_LIST);
        return VIEW_GRID.equals(m) ? VIEW_GRID : VIEW_LIST;
    }

    public static void setViewMode(Context context, String mode) {
        prefs(context).edit().putString(KEY_VIEW_MODE, VIEW_GRID.equals(mode) ? VIEW_GRID : VIEW_LIST).apply();
    }

    public static String getSortBy(Context context) {
        String s = prefs(context).getString(KEY_SORT_BY, SORT_NAME);
        if (SORT_SIZE.equals(s) || SORT_DATE.equals(s) || SORT_TYPE.equals(s)) {
            return s;
        }
        return SORT_NAME;
    }

    public static void setSortBy(Context context, String sort) {
        String safe = (SORT_SIZE.equals(sort) || SORT_DATE.equals(sort) || SORT_TYPE.equals(sort))
                ? sort : SORT_NAME;
        prefs(context).edit().putString(KEY_SORT_BY, safe).apply();
    }

    public static boolean isSortAsc(Context context) {
        return prefs(context).getBoolean(KEY_SORT_ASC, true);
    }

    public static void setSortAsc(Context context, boolean asc) {
        prefs(context).edit().putBoolean(KEY_SORT_ASC, asc).apply();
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
                String uri = obj.optString("uri", "").trim();
                if (!label.isEmpty() && (!path.isEmpty() || !uri.isEmpty())) {
                    list.add(new ShortcutEntry(label, path, uri));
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
                if (!item.uriString.isEmpty()) {
                    obj.put("uri", item.uriString);
                }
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
                String uri = obj.optString("uri", "").trim();
                int count = obj.optInt("count", -1);
                long ts = obj.optLong("ts", 0L);
                if (!label.isEmpty()) {
                    list.add(new ShortcutEntry(label, path, uri, count, ts));
                }
            }
        } catch (JSONException ignored) {
        }
        return list;
    }

    public static void clearRecents(Context context) {
        prefs(context).edit().putString(KEY_RECENTS, "[]").apply();
    }

    public static void recordRecent(Context context, String label, String folderPath) {
        recordRecent(context, label, folderPath, "", -1);
    }

    public static void recordRecent(Context context, String label, String folderPath, String uriString, int itemCount) {
        String safePath = folderPath == null ? "" : folderPath;
        String safeUri = uriString == null ? "" : uriString;
        List<ShortcutEntry> current = getRecents(context);
        List<ShortcutEntry> updated = new ArrayList<>();
        updated.add(new ShortcutEntry(label, safePath, safeUri, itemCount, System.currentTimeMillis()));
        for (ShortcutEntry entry : current) {
            boolean sameUri = !safeUri.isEmpty() && safeUri.equals(entry.uriString);
            boolean samePath = safeUri.isEmpty() && entry.uriString.isEmpty()
                    && entry.folderPath.equalsIgnoreCase(safePath);
            if (!sameUri && !samePath) {
                updated.add(entry);
            }
            if (updated.size() >= MAX_RECENTS_STORED) break;
        }
        JSONArray array = new JSONArray();
        for (ShortcutEntry item : updated) {
            JSONObject obj = new JSONObject();
            try {
                obj.put("label", item.label);
                obj.put("path", item.folderPath);
                if (!item.uriString.isEmpty()) obj.put("uri", item.uriString);
                obj.put("count", item.itemCount);
                obj.put("ts", item.lastOpenedMs);
                array.put(obj);
            } catch (JSONException ignored) {
            }
        }
        prefs(context).edit().putString(KEY_RECENTS, array.toString()).apply();
    }

    public static List<String> getRecentSearches(Context context) {
        return readStringList(context, KEY_RECENT_SEARCHES);
    }

    public static void recordRecentSearch(Context context, String query) {
        String cleaned = query == null ? "" : query.trim();
        if (cleaned.isEmpty()) return;
        pushStringItem(context, KEY_RECENT_SEARCHES, cleaned, MAX_RECENT_SEARCHES);
    }

    public static void clearRecentSearches(Context context) {
        prefs(context).edit().putString(KEY_RECENT_SEARCHES, "[]").apply();
    }

    public static List<String> getRecentTools(Context context) {
        return readStringList(context, KEY_RECENT_TOOLS);
    }

    public static void recordRecentTool(Context context, String toolId) {
        if (toolId == null || toolId.isEmpty()) return;
        pushStringItem(context, KEY_RECENT_TOOLS, toolId, MAX_RECENT_TOOLS);
    }

    private static List<String> readStringList(Context context, String key) {
        List<String> list = new ArrayList<>();
        String raw = prefs(context).getString(key, "[]");
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                String value = array.optString(i, "").trim();
                if (!value.isEmpty()) list.add(value);
            }
        } catch (JSONException ignored) {
        }
        return list;
    }

    private static void pushStringItem(Context context, String key, String value, int max) {
        List<String> current = readStringList(context, key);
        List<String> updated = new ArrayList<>();
        updated.add(value);
        for (String existing : current) {
            if (!existing.equalsIgnoreCase(value)) {
                updated.add(existing);
            }
            if (updated.size() >= max) break;
        }
        JSONArray array = new JSONArray();
        for (String item : updated) {
            array.put(item);
        }
        prefs(context).edit().putString(key, array.toString()).apply();
    }

    private static final String KEY_STORAGE_SCANS = "storage_scan_snapshots";

    public static final class StorageScanSnapshot {
        public final String uriString;
        public final String label;
        public final long totalBytes;
        public final int fileCount;
        public final long timestampMs;

        public StorageScanSnapshot(String uriString, String label, long totalBytes, int fileCount, long timestampMs) {
            this.uriString = uriString == null ? "" : uriString;
            this.label = label == null ? "" : label;
            this.totalBytes = Math.max(0L, totalBytes);
            this.fileCount = Math.max(0, fileCount);
            this.timestampMs = Math.max(0L, timestampMs);
        }
    }

    public static StorageScanSnapshot getStorageScan(Context context, String uriString) {
        if (uriString == null || uriString.isEmpty()) return null;
        String raw = prefs(context).getString(KEY_STORAGE_SCANS, "{}");
        try {
            JSONObject root = new JSONObject(raw);
            JSONObject obj = root.optJSONObject(uriString);
            if (obj == null) return null;
            return new StorageScanSnapshot(
                    uriString,
                    obj.optString("label", ""),
                    obj.optLong("bytes", 0L),
                    obj.optInt("files", 0),
                    obj.optLong("ts", 0L));
        } catch (JSONException ignored) {
            return null;
        }
    }

    public static void recordStorageScan(Context context, String uriString, String label, long totalBytes, int fileCount) {
        if (uriString == null || uriString.isEmpty()) return;
        String raw = prefs(context).getString(KEY_STORAGE_SCANS, "{}");
        try {
            JSONObject root = new JSONObject(raw);
            JSONObject obj = new JSONObject();
            obj.put("label", label == null ? "" : label);
            obj.put("bytes", Math.max(0L, totalBytes));
            obj.put("files", Math.max(0, fileCount));
            obj.put("ts", System.currentTimeMillis());
            root.put(uriString, obj);
            prefs(context).edit().putString(KEY_STORAGE_SCANS, root.toString()).apply();
        } catch (JSONException ignored) {
        }
    }
}
