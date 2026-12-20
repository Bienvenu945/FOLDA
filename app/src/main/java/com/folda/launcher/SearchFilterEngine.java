package com.folda.launcher;

import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pure in-memory search & advanced filter engine for FOLDA shortcuts and recent folders.
 * Zero permissions, zero database overhead, sub-millisecond evaluation.
 */
public final class SearchFilterEngine {
    public enum Scope {
        ALL, SYSTEM, CUSTOM, RECENTS
    }

    public enum SortMode {
        DEFAULT, NAME_ASC, PATH_ASC, RECENT
    }

    public enum MatchField {
        BOTH, NAME, PATH
    }

    public static final class FilterState {
        public String query = "";
        public Scope scope = Scope.ALL;
        public SortMode sort = SortMode.DEFAULT;
        public MatchField matchField = MatchField.BOTH;

        public String normalizedQuery() {
            return query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        }

        public int activeFilterCount() {
            int count = 0;
            if (scope != Scope.ALL) count++;
            if (sort != SortMode.DEFAULT) count++;
            if (matchField != MatchField.BOTH) count++;
            return count;
        }

        public boolean isFiltering() {
            return !normalizedQuery().isEmpty() || activeFilterCount() > 0;
        }

        public void reset() {
            query = "";
            scope = Scope.ALL;
            sort = SortMode.DEFAULT;
            matchField = MatchField.BOTH;
        }
    }

    public static final class Item {
        public final String label;
        public final String folderPath;
        public final int iconRes;
        public final boolean isCustom;
        public final int customIndex;
        public final int recentRank;

        public Item(String label, String folderPath, int iconRes, boolean isCustom, int customIndex, int recentRank) {
            this.label = label;
            this.folderPath = folderPath == null ? "" : folderPath;
            this.iconRes = iconRes;
            this.isCustom = isCustom;
            this.customIndex = customIndex;
            this.recentRank = recentRank;
        }
    }

    public static final class Result {
        public final List<Item> shortcuts;
        public final List<Item> recents;
        public final int totalCount;

        Result(List<Item> shortcuts, List<Item> recents) {
            this.shortcuts = shortcuts;
            this.recents = recents;
            this.totalCount = shortcuts.size() + recents.size();
        }
    }

    private SearchFilterEngine() {}

    public static Result apply(
            List<Item> systemAndCustom,
            List<PrefsStore.ShortcutEntry> recentEntries,
            FilterState state) {
        String q = state.normalizedQuery();

        // Build lookup of recent rank by lowercase path so SortMode.RECENT works across all shortcuts
        Map<String, Integer> recentRanks = new HashMap<>();
        List<Item> allRecentItems = new ArrayList<>(recentEntries.size());
        for (int i = 0; i < recentEntries.size(); i++) {
            PrefsStore.ShortcutEntry entry = recentEntries.get(i);
            String pathKey = (entry.folderPath == null ? "" : entry.folderPath).toLowerCase(Locale.ROOT);
            if (!recentRanks.containsKey(pathKey)) {
                recentRanks.put(pathKey, i);
            }
            allRecentItems.add(new Item(entry.label, entry.folderPath, R.drawable.ic_glyph_folder, false, -1, i));
        }

        List<Item> filteredShortcuts = new ArrayList<>();
        if (state.scope != Scope.RECENTS) {
            for (Item item : systemAndCustom) {
                if (state.scope == Scope.SYSTEM && item.isCustom) continue;
                if (state.scope == Scope.CUSTOM && !item.isCustom) continue;
                if (!matches(item.label, item.folderPath, q, state.matchField)) continue;
                int rank = recentRanks.getOrDefault(item.folderPath.toLowerCase(Locale.ROOT), Integer.MAX_VALUE);
                filteredShortcuts.add(new Item(
                        item.label, item.folderPath, item.iconRes, item.isCustom, item.customIndex, rank));
            }
            sortItems(filteredShortcuts, state.sort);
        }

        List<Item> filteredRecents = new ArrayList<>();
        boolean includeRecents = (state.scope == Scope.ALL || state.scope == Scope.RECENTS);
        if (includeRecents) {
            for (Item entry : allRecentItems) {
                if (!matches(entry.label, entry.folderPath, q, state.matchField)) continue;
                filteredRecents.add(entry);
            }
            if (state.sort != SortMode.DEFAULT && state.sort != SortMode.RECENT) {
                sortItems(filteredRecents, state.sort);
            }
        }

        return new Result(filteredShortcuts, filteredRecents);
    }

    private static boolean matches(String label, String path, String query, MatchField field) {
        if (query.isEmpty()) return true;
        String lowerLabel = label == null ? "" : label.toLowerCase(Locale.ROOT);
        String lowerPath = path == null ? "" : path.toLowerCase(Locale.ROOT);
        if (field == MatchField.NAME) {
            return lowerLabel.contains(query);
        }
        if (field == MatchField.PATH) {
            return lowerPath.contains(query);
        }
        return lowerLabel.contains(query) || lowerPath.contains(query);
    }

    private static void sortItems(List<Item> list, SortMode sort) {
        if (sort == SortMode.NAME_ASC) {
            list.sort(Comparator.comparing(a -> a.label.toLowerCase(Locale.ROOT)));
        } else if (sort == SortMode.PATH_ASC) {
            list.sort(Comparator.comparing(a -> a.folderPath.toLowerCase(Locale.ROOT)));
        } else if (sort == SortMode.RECENT) {
            list.sort((a, b) -> {
                int cmp = Integer.compare(a.recentRank, b.recentRank);
                if (cmp != 0) return cmp;
                return a.label.toLowerCase(Locale.ROOT).compareTo(b.label.toLowerCase(Locale.ROOT));
            });
        }
    }

    /** Highlight matching query substring softly without altering text layout. */
    public static CharSequence highlight(String text, String normalizedQuery, int bgColor, int fgColor) {
        if (text == null || text.isEmpty() || normalizedQuery == null || normalizedQuery.isEmpty()) {
            return text == null ? "" : text;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        int idx = lower.indexOf(normalizedQuery);
        if (idx < 0) return text;

        SpannableString span = new SpannableString(text);
        int end = Math.min(idx + normalizedQuery.length(), text.length());
        span.setSpan(new BackgroundColorSpan(bgColor), idx, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        span.setSpan(new ForegroundColorSpan(fgColor), idx, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return span;
    }
}
