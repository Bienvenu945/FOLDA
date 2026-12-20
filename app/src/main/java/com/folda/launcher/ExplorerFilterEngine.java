package com.folda.launcher;

import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Spec §6.2–6.5 Explorer search, operator parser & advanced filter engine.
 * Supports accent-insensitive matching, ext:, type:, in:, >size, <size,
 * dynamic top-12 extensions, category counters, size/date buckets, and relevance sort.
 */
public final class ExplorerFilterEngine {
    public enum SizeBucket { ALL, SMALL, MEDIUM, LARGE, XLARGE }
    public enum DateBucket { ALL, TODAY, WEEK, MONTH, YEAR }
    public enum SortField { NAME, SIZE, DATE, TYPE }

    public static final class FilterState {
        public String query = "";
        public SafFileHelper.Category category = SafFileHelper.Category.ALL;
        public SizeBucket sizeBucket = SizeBucket.ALL;
        public DateBucket dateBucket = DateBucket.ALL;
        public boolean recursive = false;
        public final Set<String> selectedExtensions = new HashSet<>();
        public SortField sortField = SortField.NAME;
        public boolean sortAsc = true;

        public int activeFilterCount() {
            int c = 0;
            if (sizeBucket != SizeBucket.ALL) c++;
            if (dateBucket != DateBucket.ALL) c++;
            if (recursive) c++;
            c += selectedExtensions.size();
            return c;
        }

        public void resetFilters() {
            category = SafFileHelper.Category.ALL;
            sizeBucket = SizeBucket.ALL;
            dateBucket = DateBucket.ALL;
            recursive = false;
            selectedExtensions.clear();
        }

        public void resetAll() {
            query = "";
            resetFilters();
        }
    }

    public static final class ParsedQuery {
        public final List<String> terms = new ArrayList<>();
        public final Set<String> extFilters = new HashSet<>();
        public final Set<String> typeFilters = new HashSet<>();
        public final List<String> inFilters = new ArrayList<>();
        public long minBytes = -1L;
        public long maxBytes = -1L;
    }

    public static final class Result {
        public final List<SafFileHelper.DocEntry> items;
        public final Map<SafFileHelper.Category, Integer> categoryCounts;
        public final List<Map.Entry<String, Integer>> topExtensions;
        public final long totalBytes;
        public final ParsedQuery parsedQuery;

        Result(
                List<SafFileHelper.DocEntry> items,
                Map<SafFileHelper.Category, Integer> categoryCounts,
                List<Map.Entry<String, Integer>> topExtensions,
                long totalBytes,
                ParsedQuery parsedQuery) {
            this.items = items;
            this.categoryCounts = categoryCounts;
            this.topExtensions = topExtensions;
            this.totalBytes = totalBytes;
            this.parsedQuery = parsedQuery;
        }
    }

    private static final Pattern SIZE_OP_PATTERN = Pattern.compile("^([<>])\\s*(\\d+(?:[.,]\\d+)?)\\s*(b|o|kb|ko|mb|mo|gb|go)$");
    private static final long ONE_MB = 1024L * 1024L;

    private ExplorerFilterEngine() {}

    public static String normalize(String input) {
        if (input == null) return "";
        String nfd = Normalizer.normalize(input.toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        return nfd.replaceAll("\\p{M}", "");
    }

    public static ParsedQuery parseQuery(String raw) {
        ParsedQuery pq = new ParsedQuery();
        if (raw == null || raw.trim().isEmpty()) return pq;
        String[] tokens = raw.trim().split("\\s+");
        for (String token : tokens) {
            String low = normalize(token);
            if (low.startsWith("ext:") && low.length() > 4) {
                pq.extFilters.add(low.substring(4).replace(".", ""));
                continue;
            }
            if (low.startsWith("type:") && low.length() > 5) {
                pq.typeFilters.add(low.substring(5));
                continue;
            }
            if (low.startsWith("in:") && low.length() > 3) {
                pq.inFilters.add(low.substring(3));
                continue;
            }
            Matcher m = SIZE_OP_PATTERN.matcher(low);
            if (m.matches()) {
                long bytes = parseSizeBytes(m.group(2), m.group(3));
                if (">".equals(m.group(1))) {
                    pq.minBytes = Math.max(pq.minBytes, bytes);
                } else {
                    pq.maxBytes = pq.maxBytes < 0 ? bytes : Math.min(pq.maxBytes, bytes);
                }
                continue;
            }
            pq.terms.add(low);
        }
        return pq;
    }

    private static long parseSizeBytes(String numStr, String unit) {
        double val;
        try {
            val = Double.parseDouble(numStr.replace(',', '.'));
        } catch (NumberFormatException e) {
            return 0L;
        }
        if ("kb".equals(unit) || "ko".equals(unit)) return Math.round(val * 1024L);
        if ("mb".equals(unit) || "mo".equals(unit)) return Math.round(val * 1024L * 1024L);
        if ("gb".equals(unit) || "go".equals(unit)) return Math.round(val * 1024L * 1024L * 1024L);
        return Math.round(val);
    }

    public static Result apply(List<SafFileHelper.DocEntry> source, FilterState state) {
        ParsedQuery pq = parseQuery(state.query);
        Map<SafFileHelper.Category, Integer> catCounts = new HashMap<>();
        for (SafFileHelper.Category c : SafFileHelper.Category.values()) {
            catCounts.put(c, 0);
        }
        Map<String, Integer> extCounts = new HashMap<>();

        List<SafFileHelper.DocEntry> afterBase = new ArrayList<>();
        for (SafFileHelper.DocEntry entry : source) {
            if (!matchesQueryAndFacets(entry, pq, state)) continue;
            afterBase.add(entry);
            catCounts.put(SafFileHelper.Category.ALL, catCounts.get(SafFileHelper.Category.ALL) + 1);
            if (!entry.isDirectory) {
                catCounts.put(entry.category, catCounts.get(entry.category) + 1);
                if (!entry.extension.isEmpty()) {
                    extCounts.put(entry.extension, extCounts.getOrDefault(entry.extension, 0) + 1);
                }
            }
        }

        // Dynamic Top-12 extensions
        List<Map.Entry<String, Integer>> sortedExts = new ArrayList<>(extCounts.entrySet());
        sortedExts.sort((a, b) -> {
            int cmp = Integer.compare(b.getValue(), a.getValue());
            return cmp != 0 ? cmp : a.getKey().compareTo(b.getKey());
        });
        if (sortedExts.size() > 12) {
            sortedExts = new ArrayList<>(sortedExts.subList(0, 12));
        }

        List<SafFileHelper.DocEntry> filtered = new ArrayList<>();
        long totalBytes = 0L;
        for (SafFileHelper.DocEntry entry : afterBase) {
            if (state.category != SafFileHelper.Category.ALL) {
                if (entry.isDirectory || entry.category != state.category) continue;
            }
            if (!state.selectedExtensions.isEmpty()) {
                if (entry.isDirectory || !state.selectedExtensions.contains(entry.extension)) continue;
            }
            filtered.add(entry);
            if (!entry.isDirectory) totalBytes += entry.size;
        }

        // Sort (directories first unless searching by text relevance)
        boolean hasTerms = !pq.terms.isEmpty();
        filtered.sort((a, b) -> {
            if (hasTerms) {
                int rel = Integer.compare(relevanceScore(b, pq.terms), relevanceScore(a, pq.terms));
                if (rel != 0) return rel;
            }
            if (a.isDirectory != b.isDirectory) {
                return a.isDirectory ? -1 : 1;
            }
            int cmp;
            if (state.sortField == SortField.SIZE) {
                cmp = Long.compare(a.size, b.size);
            } else if (state.sortField == SortField.DATE) {
                cmp = Long.compare(a.lastModified, b.lastModified);
            } else if (state.sortField == SortField.TYPE) {
                cmp = a.extension.compareTo(b.extension);
                if (cmp == 0) cmp = a.name.toLowerCase(Locale.ROOT).compareTo(b.name.toLowerCase(Locale.ROOT));
            } else {
                cmp = a.name.toLowerCase(Locale.ROOT).compareTo(b.name.toLowerCase(Locale.ROOT));
            }
            return state.sortAsc ? cmp : -cmp;
        });

        return new Result(filtered, catCounts, sortedExts, totalBytes, pq);
    }

    private static int relevanceScore(SafFileHelper.DocEntry entry, List<String> terms) {
        String name = normalize(entry.name);
        String path = normalize(entry.relativePath);
        int score = 0;
        for (String term : terms) {
            if (name.startsWith(term)) score += 3;
            else if (name.contains(term)) score += 2;
            else if (path.contains(term)) score += 1;
        }
        return score;
    }

    private static boolean matchesQueryAndFacets(SafFileHelper.DocEntry entry, ParsedQuery pq, FilterState state) {
        String normName = normalize(entry.name);
        String normPath = normalize(entry.relativePath);

        for (String term : pq.terms) {
            if (!normName.contains(term) && !normPath.contains(term)) return false;
        }
        if (!pq.extFilters.isEmpty()) {
            if (entry.isDirectory || !pq.extFilters.contains(entry.extension)) return false;
        }
        if (!pq.typeFilters.isEmpty()) {
            if (entry.isDirectory) return false;
            boolean ok = false;
            for (String type : pq.typeFilters) {
                if (matchesTypeToken(entry, type)) {
                    ok = true;
                    break;
                }
            }
            if (!ok) return false;
        }
        for (String folder : pq.inFilters) {
            if (!normPath.contains(folder)) return false;
        }
        if (pq.minBytes >= 0 && (entry.isDirectory || entry.size <= pq.minBytes)) return false;
        if (pq.maxBytes >= 0 && (entry.isDirectory || entry.size >= pq.maxBytes)) return false;

        if (state.sizeBucket != SizeBucket.ALL) {
            if (entry.isDirectory) return false;
            long s = entry.size;
            if (state.sizeBucket == SizeBucket.SMALL && s >= ONE_MB) return false;
            if (state.sizeBucket == SizeBucket.MEDIUM && (s < ONE_MB || s >= 10L * ONE_MB)) return false;
            if (state.sizeBucket == SizeBucket.LARGE && (s < 10L * ONE_MB || s >= 100L * ONE_MB)) return false;
            if (state.sizeBucket == SizeBucket.XLARGE && s < 100L * ONE_MB) return false;
        }

        if (state.dateBucket != DateBucket.ALL) {
            if (entry.lastModified <= 0) return false;
            long now = System.currentTimeMillis();
            long age = now - entry.lastModified;
            long dayMs = 24L * 60L * 60L * 1000L;
            if (state.dateBucket == DateBucket.TODAY && age > dayMs) return false;
            if (state.dateBucket == DateBucket.WEEK && age > 7L * dayMs) return false;
            if (state.dateBucket == DateBucket.MONTH && age > 30L * dayMs) return false;
            if (state.dateBucket == DateBucket.YEAR) {
                Calendar cNow = Calendar.getInstance();
                Calendar cFile = Calendar.getInstance();
                cFile.setTimeInMillis(entry.lastModified);
                if (cNow.get(Calendar.YEAR) != cFile.get(Calendar.YEAR)) return false;
            }
        }
        return true;
    }

    private static boolean matchesTypeToken(SafFileHelper.DocEntry entry, String token) {
        switch (token) {
            case "image": case "images": case "img":
                return entry.category == SafFileHelper.Category.IMAGES;
            case "doc": case "document": case "documents":
                return entry.category == SafFileHelper.Category.DOCUMENTS;
            case "pdf":
                return "pdf".equals(entry.extension) || "application/pdf".equalsIgnoreCase(entry.mimeType);
            case "media":
                return entry.category == SafFileHelper.Category.MEDIA;
            case "audio": case "music":
                return entry.mimeType.startsWith("audio/")
                        || entry.extension.matches("mp3|wav|flac|aac|ogg|m4a|opus");
            case "video":
                return entry.mimeType.startsWith("video/")
                        || entry.extension.matches("mp4|mkv|avi|mov|webm|3gp");
            case "code": case "dev":
                return entry.category == SafFileHelper.Category.CODE;
            case "archive": case "zip":
                return entry.category == SafFileHelper.Category.ARCHIVES;
            case "other": case "autre":
                return entry.category == SafFileHelper.Category.OTHER;
            default:
                return false;
        }
    }

    public static CharSequence highlightTerms(String text, List<String> terms, int bgColor, int fgColor) {
        if (text == null || text.isEmpty() || terms == null || terms.isEmpty()) {
            return text == null ? "" : text;
        }
        String normText = normalize(text);
        if (normText.length() != text.length()) {
            normText = text.toLowerCase(Locale.ROOT);
        }
        SpannableString span = new SpannableString(text);
        boolean modified = false;
        for (String term : terms) {
            if (term.isEmpty()) continue;
            int idx = normText.indexOf(term);
            if (idx >= 0) {
                int end = Math.min(idx + term.length(), text.length());
                span.setSpan(new BackgroundColorSpan(bgColor), idx, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                span.setSpan(new ForegroundColorSpan(fgColor), idx, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                modified = true;
            }
        }
        return modified ? span : text;
    }

    public static Map<SafFileHelper.Category, String> emptyMap() {
        return new LinkedHashMap<>();
    }
}
