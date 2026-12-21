package com.folda.launcher;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * High-performance offline Storage Intelligence audit engine:
 * - Iterative BFS traversal up to 15,000 entries (zero stack overflow, honest truncation flag)
 * - Hierarchical subfolder cumulative weight aggregation for instant in-memory drill-down
 * - 3-stage duplicate detection (exact size -> 64KB head+tail fingerprint -> full SHA-256)
 * - Hygiene anomaly detection (0 B files, empty folders, temp/log files, stale files)
 * - Live in-memory post-deletion recalculation & TXT/CSV/JSON multi-format export
 */
public final class StorageAuditEngine {
    public static final int MAX_ENTRIES = 15_000;
    public static final int MAX_DEPTH = 16;
    private static final long PARTIAL_HASH_THRESHOLD = 256L * 1024L;
    private static final int PARTIAL_CHUNK_BYTES = 64 * 1024;
    public static final long TINY_DUPLICATE_THRESHOLD = 4096L;

    public interface AuditProgressListener {
        void onPhase(String phaseLabel, String itemLabel, int current, int total);
    }

    public static final class ScanOptions {
        public final boolean detectDuplicates;
        public final boolean ignoreTinyDuplicates;
        public final int staleDays;

        public ScanOptions(boolean detectDuplicates, boolean ignoreTinyDuplicates, int staleDays) {
            this.detectDuplicates = detectDuplicates;
            this.ignoreTinyDuplicates = ignoreTinyDuplicates;
            this.staleDays = Math.max(1, staleDays);
        }
    }

    public static final class FolderNode {
        public final String relativePath; // "" for root
        public final String name;
        public final SafFileHelper.DocEntry dirEntry; // null for root
        public long directBytes;
        public int directFiles;
        public long cumulativeBytes;
        public int cumulativeFiles;
        public int directSubdirs;
        public boolean hasDescendantFolder;
        public final List<SafFileHelper.DocEntry> childFiles = new ArrayList<>();
        public final List<String> childDirPaths = new ArrayList<>();

        FolderNode(String relativePath, String name, SafFileHelper.DocEntry dirEntry) {
            this.relativePath = relativePath;
            this.name = name;
            this.dirEntry = dirEntry;
        }
    }

    public static final class DuplicateGroup {
        public final String sha256;
        public final long fileSize;
        public final List<SafFileHelper.DocEntry> members;

        DuplicateGroup(String sha256, long fileSize, List<SafFileHelper.DocEntry> members) {
            this.sha256 = sha256;
            this.fileSize = Math.max(0L, fileSize);
            this.members = members;
        }

        public long wastedBytes() {
            return members.size() > 1 ? fileSize * (members.size() - 1L) : 0L;
        }
    }

    public static final class AuditReport {
        public final String rootLabel;
        public final String treeUriString;
        public int totalFiles;
        public int totalDirs;
        public long totalBytes;
        public final long scanDurationMs;
        public final boolean truncated;
        public final boolean duplicatesScanned;
        public final int staleDays;
        public final Map<SafFileHelper.Category, Long> bytesByCategory;
        public final Map<SafFileHelper.Category, Integer> countByCategory;
        public final Map<String, FolderNode> folderMap;
        public List<FolderNode> topSubfolders;
        public final List<SafFileHelper.DocEntry> allFiles;
        public List<SafFileHelper.DocEntry> largestFiles;
        public final List<DuplicateGroup> duplicateGroups;
        public long totalReclaimableBytes;
        public final List<SafFileHelper.DocEntry> emptyFiles;
        public final List<FolderNode> emptyDirs;
        public final List<SafFileHelper.DocEntry> tempFiles;
        public final List<SafFileHelper.DocEntry> staleFiles;

        AuditReport(
                String rootLabel,
                String treeUriString,
                int totalFiles,
                int totalDirs,
                long totalBytes,
                long scanDurationMs,
                boolean truncated,
                boolean duplicatesScanned,
                int staleDays,
                Map<SafFileHelper.Category, Long> bytesByCategory,
                Map<SafFileHelper.Category, Integer> countByCategory,
                Map<String, FolderNode> folderMap,
                List<FolderNode> topSubfolders,
                List<SafFileHelper.DocEntry> allFiles,
                List<SafFileHelper.DocEntry> largestFiles,
                List<DuplicateGroup> duplicateGroups,
                long totalReclaimableBytes,
                List<SafFileHelper.DocEntry> emptyFiles,
                List<FolderNode> emptyDirs,
                List<SafFileHelper.DocEntry> tempFiles,
                List<SafFileHelper.DocEntry> staleFiles) {
            this.rootLabel = rootLabel;
            this.treeUriString = treeUriString;
            this.totalFiles = totalFiles;
            this.totalDirs = totalDirs;
            this.totalBytes = totalBytes;
            this.scanDurationMs = scanDurationMs;
            this.truncated = truncated;
            this.duplicatesScanned = duplicatesScanned;
            this.staleDays = staleDays;
            this.bytesByCategory = bytesByCategory;
            this.countByCategory = countByCategory;
            this.folderMap = folderMap;
            this.topSubfolders = topSubfolders;
            this.allFiles = allFiles;
            this.largestFiles = largestFiles;
            this.duplicateGroups = duplicateGroups;
            this.totalReclaimableBytes = totalReclaimableBytes;
            this.emptyFiles = emptyFiles;
            this.emptyDirs = emptyDirs;
            this.tempFiles = tempFiles;
            this.staleFiles = staleFiles;
        }

        public long hygieneBytes() {
            long sum = 0L;
            for (SafFileHelper.DocEntry e : tempFiles) sum += e.size;
            return sum;
        }

        public int totalAnomaliesCount() {
            return emptyFiles.size() + emptyDirs.size() + tempFiles.size() + staleFiles.size();
        }
    }

    private static final class DirTask {
        final String docId;
        final String relPath;
        final int depth;

        DirTask(String docId, String relPath, int depth) {
            this.docId = docId;
            this.relPath = relPath;
            this.depth = depth;
        }
    }

    private static final String[] PROJECTION = {
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_FLAGS
    };

    private StorageAuditEngine() {}

    public static AuditReport analyzeFolder(
            Context context,
            Uri treeUri,
            String rootDocId,
            String rootLabel,
            ScanOptions options,
            String phaseIndexLabel,
            String phasePreHashLabel,
            String phaseShaLabel,
            AuditProgressListener listener,
            AtomicBoolean cancelled) {
        long startMs = System.currentTimeMillis();
        ContentResolver cr = context.getContentResolver();

        Map<String, FolderNode> folderMap = new LinkedHashMap<>();
        FolderNode rootNode = new FolderNode("", rootLabel, null);
        folderMap.put("", rootNode);

        List<SafFileHelper.DocEntry> allFiles = new ArrayList<>();
        Map<SafFileHelper.Category, Long> catBytes = new HashMap<>();
        Map<SafFileHelper.Category, Integer> catCount = new HashMap<>();
        for (SafFileHelper.Category c : SafFileHelper.Category.values()) {
            catBytes.put(c, 0L);
            catCount.put(c, 0);
        }

        List<SafFileHelper.DocEntry> emptyFiles = new ArrayList<>();
        List<SafFileHelper.DocEntry> tempFiles = new ArrayList<>();
        List<SafFileHelper.DocEntry> staleFiles = new ArrayList<>();
        Map<Long, List<SafFileHelper.DocEntry>> bySize = new HashMap<>();

        long staleCutoffMs = System.currentTimeMillis() - (options.staleDays * 86_400_000L);
        int fileCount = 0;
        int dirCount = 0;
        long totalBytes = 0L;
        int indexedEntries = 0;
        boolean truncated = false;

        ArrayDeque<DirTask> queue = new ArrayDeque<>();
        queue.add(new DirTask(rootDocId, "", 0));

        while (!queue.isEmpty()) {
            if (cancelled != null && cancelled.get()) break;
            if (indexedEntries >= MAX_ENTRIES) {
                truncated = true;
                break;
            }
            DirTask task = queue.poll();
            if (task == null) continue;
            FolderNode currentFolder = folderMap.get(task.relPath);
            if (currentFolder == null) continue;

            Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, task.docId);
            try (Cursor c = cr.query(childrenUri, PROJECTION, null, null, null)) {
                if (c == null) continue;
                while (c.moveToNext()) {
                    if (cancelled != null && cancelled.get()) break;
                    if (indexedEntries >= MAX_ENTRIES) {
                        truncated = true;
                        break;
                    }
                    String docId = c.isNull(0) ? "" : c.getString(0);
                    String name = c.isNull(1) ? "" : c.getString(1);
                    String mime = c.isNull(2) ? "" : c.getString(2);
                    long size = c.isNull(3) ? 0L : c.getLong(3);
                    long modified = c.isNull(4) ? 0L : c.getLong(4);
                    int flags = c.isNull(5) ? 0 : c.getInt(5);

                    Uri docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId);
                    String rel = task.relPath.isEmpty() ? name : (task.relPath + "/" + name);
                    SafFileHelper.DocEntry entry = new SafFileHelper.DocEntry(
                            docUri, docId, name, mime, size, modified, flags, rel);
                    indexedEntries++;

                    if (entry.isDirectory) {
                        dirCount++;
                        currentFolder.directSubdirs++;
                        currentFolder.hasDescendantFolder = true;
                        currentFolder.childDirPaths.add(rel);
                        FolderNode childNode = new FolderNode(rel, name, entry);
                        folderMap.put(rel, childNode);
                        if (task.depth + 1 <= MAX_DEPTH) {
                            queue.add(new DirTask(docId, rel, task.depth + 1));
                        } else {
                            truncated = true;
                        }
                    } else {
                        fileCount++;
                        totalBytes += entry.size;
                        allFiles.add(entry);
                        currentFolder.directFiles++;
                        currentFolder.directBytes += entry.size;
                        currentFolder.childFiles.add(entry);

                        catBytes.put(entry.category, catBytes.get(entry.category) + entry.size);
                        catCount.put(entry.category, catCount.get(entry.category) + 1);

                        if (entry.size == 0L) {
                            emptyFiles.add(entry);
                        } else if (!options.ignoreTinyDuplicates || entry.size >= TINY_DUPLICATE_THRESHOLD) {
                            bySize.computeIfAbsent(entry.size, k -> new ArrayList<>()).add(entry);
                        }

                        if (isTempOrLog(entry)) {
                            tempFiles.add(entry);
                        } else if (entry.lastModified > 0L && entry.lastModified <= staleCutoffMs) {
                            staleFiles.add(entry);
                        }
                    }

                    if (listener != null && (indexedEntries % 25 == 0 || indexedEntries == 1)) {
                        listener.onPhase(phaseIndexLabel,
                                fileCount + " · " + SafFileHelper.formatBytes(totalBytes),
                                0, 0);
                    }
                }
            } catch (Exception ignored) {
            }
        }

        // Propagate cumulative folder metrics bottom-up
        List<FolderNode> allNodes = new ArrayList<>(folderMap.values());
        allNodes.sort((a, b) -> Integer.compare(depthOf(b.relativePath), depthOf(a.relativePath)));
        for (FolderNode node : allNodes) {
            node.cumulativeBytes += node.directBytes;
            node.cumulativeFiles += node.directFiles;
            if (!node.relativePath.isEmpty()) {
                String parentPath = parentPathOf(node.relativePath);
                FolderNode parent = folderMap.get(parentPath);
                if (parent != null) {
                    parent.cumulativeBytes += node.cumulativeBytes;
                    parent.cumulativeFiles += node.cumulativeFiles;
                    if (node.cumulativeFiles > 0 || node.hasDescendantFolder) {
                        parent.hasDescendantFolder = true;
                    }
                }
            }
        }

        List<FolderNode> topSubfolders = new ArrayList<>();
        List<FolderNode> emptyDirs = new ArrayList<>();
        for (FolderNode node : folderMap.values()) {
            if (node.relativePath.isEmpty()) continue;
            if (node.cumulativeBytes > 0L || node.cumulativeFiles > 0) {
                topSubfolders.add(node);
            }
            if (node.cumulativeFiles == 0 && node.directSubdirs == 0) {
                emptyDirs.add(node);
            }
        }
        topSubfolders.sort((a, b) -> Long.compare(b.cumulativeBytes, a.cumulativeBytes));
        emptyDirs.sort(Comparator.comparing(a -> a.relativePath));

        allFiles.sort((a, b) -> Long.compare(b.size, a.size));
        List<SafFileHelper.DocEntry> largest = allFiles.size() > 50
                ? new ArrayList<>(allFiles.subList(0, 50))
                : new ArrayList<>(allFiles);

        tempFiles.sort((a, b) -> Long.compare(b.size, a.size));
        staleFiles.sort((a, b) -> Long.compare(b.size, a.size));
        if (staleFiles.size() > 150) {
            staleFiles = new ArrayList<>(staleFiles.subList(0, 150));
        }

        // Stage 2 & 3 Duplicate Detection
        List<DuplicateGroup> dupGroups = new ArrayList<>();
        long reclaimableTotal = 0L;
        if (options.detectDuplicates && (cancelled == null || !cancelled.get())) {
            List<SafFileHelper.DocEntry> sizeMatches = new ArrayList<>();
            for (List<SafFileHelper.DocEntry> bucket : bySize.values()) {
                if (bucket.size() > 1) sizeMatches.addAll(bucket);
            }

            List<SafFileHelper.DocEntry> shaCandidates = new ArrayList<>();
            Map<String, List<SafFileHelper.DocEntry>> preBuckets = new HashMap<>();
            List<SafFileHelper.DocEntry> largeSizeMatches = new ArrayList<>();
            for (SafFileHelper.DocEntry e : sizeMatches) {
                if (e.size > PARTIAL_HASH_THRESHOLD) {
                    largeSizeMatches.add(e);
                } else {
                    shaCandidates.add(e);
                }
            }

            for (int i = 0; i < largeSizeMatches.size(); i++) {
                if (cancelled != null && cancelled.get()) break;
                SafFileHelper.DocEntry e = largeSizeMatches.get(i);
                if (listener != null) {
                    listener.onPhase(phasePreHashLabel, e.name, i + 1, largeSizeMatches.size());
                }
                String pre = computePartialFingerprint(context, e.uri, e.size, cancelled);
                if (pre != null) {
                    preBuckets.computeIfAbsent(e.size + ":" + pre, k -> new ArrayList<>()).add(e);
                }
            }
            for (List<SafFileHelper.DocEntry> bucket : preBuckets.values()) {
                if (bucket.size() > 1) shaCandidates.addAll(bucket);
            }

            Map<String, List<SafFileHelper.DocEntry>> bySha = new HashMap<>();
            for (int i = 0; i < shaCandidates.size(); i++) {
                if (cancelled != null && cancelled.get()) break;
                SafFileHelper.DocEntry c = shaCandidates.get(i);
                if (listener != null) {
                    listener.onPhase(phaseShaLabel, c.name, i + 1, shaCandidates.size());
                }
                try {
                    String sha = FoldaToolsEngine.computeSha256(context, c.uri, cancelled);
                    bySha.computeIfAbsent(c.size + ":" + sha, k -> new ArrayList<>()).add(c);
                } catch (IOException ignored) {
                }
            }

            for (Map.Entry<String, List<SafFileHelper.DocEntry>> entry : bySha.entrySet()) {
                List<SafFileHelper.DocEntry> group = entry.getValue();
                if (group.size() > 1) {
                    group.sort((a, b) -> Long.compare(b.lastModified, a.lastModified));
                    String sha = entry.getKey().substring(entry.getKey().indexOf(':') + 1);
                    DuplicateGroup dg = new DuplicateGroup(sha, group.get(0).size, group);
                    reclaimableTotal += dg.wastedBytes();
                    dupGroups.add(dg);
                }
            }
            dupGroups.sort((a, b) -> Long.compare(b.wastedBytes(), a.wastedBytes()));
        }

        long durationMs = Math.max(1L, System.currentTimeMillis() - startMs);
        return new AuditReport(
                rootLabel,
                treeUri.toString(),
                fileCount,
                dirCount,
                totalBytes,
                durationMs,
                truncated,
                options.detectDuplicates,
                options.staleDays,
                catBytes,
                catCount,
                folderMap,
                topSubfolders,
                allFiles,
                largest,
                dupGroups,
                reclaimableTotal,
                emptyFiles,
                emptyDirs,
                tempFiles,
                staleFiles);
    }

    /** Fast 64 KB head + 64 KB tail fingerprint for large duplicate candidates. */
    private static String computePartialFingerprint(
            Context context,
            Uri uri,
            long fileSize,
            AtomicBoolean cancelled) {
        if (cancelled != null && cancelled.get()) return null;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[PARTIAL_CHUNK_BYTES];
            ContentResolver cr = context.getContentResolver();
            try (ParcelFileDescriptor pfd = cr.openFileDescriptor(uri, "r")) {
                if (pfd != null) {
                    try (FileInputStream fis = new FileInputStream(pfd.getFileDescriptor());
                         FileChannel ch = fis.getChannel()) {
                        ByteBuffer bb = ByteBuffer.wrap(buf);
                        int headRead = ch.read(bb);
                        if (headRead > 0) md.update(buf, 0, headRead);
                        long tailPos = Math.max(0L, fileSize - PARTIAL_CHUNK_BYTES);
                        if (tailPos > headRead) {
                            ch.position(tailPos);
                            bb.clear();
                            int tailRead = ch.read(bb);
                            if (tailRead > 0) md.update(buf, 0, tailRead);
                        }
                        return bytesToHex(md.digest());
                    } catch (Exception ignored) {
                        // Fall through to stream fallback if FileChannel is non-seekable
                    }
                }
            } catch (Exception ignored) {
            }

            try (InputStream in = cr.openInputStream(uri)) {
                if (in == null) return null;
                int totalHead = 0;
                while (totalHead < PARTIAL_CHUNK_BYTES) {
                    if (cancelled != null && cancelled.get()) return null;
                    int r = in.read(buf, totalHead, PARTIAL_CHUNK_BYTES - totalHead);
                    if (r == -1) break;
                    totalHead += r;
                }
                if (totalHead > 0) md.update(buf, 0, totalHead);
                return bytesToHex(md.digest());
            }
        } catch (Exception e) {
            return null;
        }
    }

    /** Mutates the in-memory AuditReport immediately after user deletes entries via SAF. */
    public static void removeDeletedEntries(AuditReport report, Set<String> deletedUriStrings) {
        if (report == null || deletedUriStrings == null || deletedUriStrings.isEmpty()) return;

        List<SafFileHelper.DocEntry> removedFiles = new ArrayList<>();
        for (int i = report.allFiles.size() - 1; i >= 0; i--) {
            SafFileHelper.DocEntry e = report.allFiles.get(i);
            if (deletedUriStrings.contains(e.uri.toString())) {
                removedFiles.add(e);
                report.allFiles.remove(i);
            }
        }

        for (SafFileHelper.DocEntry e : removedFiles) {
            report.totalFiles = Math.max(0, report.totalFiles - 1);
            report.totalBytes = Math.max(0L, report.totalBytes - e.size);
            long prevCatBytes = report.bytesByCategory.getOrDefault(e.category, 0L);
            int prevCatCount = report.countByCategory.getOrDefault(e.category, 0);
            report.bytesByCategory.put(e.category, Math.max(0L, prevCatBytes - e.size));
            report.countByCategory.put(e.category, Math.max(0, prevCatCount - 1));

            String parentPath = parentPathOf(e.relativePath);
            FolderNode directParent = report.folderMap.get(parentPath);
            if (directParent != null) {
                directParent.childFiles.remove(e);
                directParent.directFiles = Math.max(0, directParent.directFiles - 1);
                directParent.directBytes = Math.max(0L, directParent.directBytes - e.size);
            }
            String walk = parentPath;
            while (true) {
                FolderNode node = report.folderMap.get(walk);
                if (node != null) {
                    node.cumulativeFiles = Math.max(0, node.cumulativeFiles - 1);
                    node.cumulativeBytes = Math.max(0L, node.cumulativeBytes - e.size);
                }
                if (walk.isEmpty()) break;
                walk = parentPathOf(walk);
            }
        }

        // Remove deleted empty directories
        for (int i = report.emptyDirs.size() - 1; i >= 0; i--) {
            FolderNode dir = report.emptyDirs.get(i);
            if (dir.dirEntry != null && deletedUriStrings.contains(dir.dirEntry.uri.toString())) {
                report.emptyDirs.remove(i);
                report.folderMap.remove(dir.relativePath);
                FolderNode parent = report.folderMap.get(parentPathOf(dir.relativePath));
                if (parent != null) {
                    parent.childDirPaths.remove(dir.relativePath);
                    parent.directSubdirs = Math.max(0, parent.directSubdirs - 1);
                }
                report.totalDirs = Math.max(0, report.totalDirs - 1);
            }
        }

        filterOutUris(report.largestFiles, deletedUriStrings);
        filterOutUris(report.emptyFiles, deletedUriStrings);
        filterOutUris(report.tempFiles, deletedUriStrings);
        filterOutUris(report.staleFiles, deletedUriStrings);

        report.largestFiles = report.allFiles.size() > 50
                ? new ArrayList<>(report.allFiles.subList(0, 50))
                : new ArrayList<>(report.allFiles);

        report.topSubfolders.removeIf(n -> n.cumulativeFiles == 0 && n.cumulativeBytes == 0L);
        report.topSubfolders.sort((a, b) -> Long.compare(b.cumulativeBytes, a.cumulativeBytes));

        long reclaimable = 0L;
        for (int i = report.duplicateGroups.size() - 1; i >= 0; i--) {
            DuplicateGroup g = report.duplicateGroups.get(i);
            filterOutUris(g.members, deletedUriStrings);
            if (g.members.size() < 2) {
                report.duplicateGroups.remove(i);
            } else {
                reclaimable += g.wastedBytes();
            }
        }
        report.totalReclaimableBytes = reclaimable;
    }

    private static void filterOutUris(List<SafFileHelper.DocEntry> list, Set<String> uris) {
        for (int i = list.size() - 1; i >= 0; i--) {
            if (uris.contains(list.get(i).uri.toString())) {
                list.remove(i);
            }
        }
    }

    private static boolean isTempOrLog(SafFileHelper.DocEntry entry) {
        String lower = entry.name.toLowerCase(Locale.ROOT);
        if ("thumbs.db".equals(lower) || ".ds_store".equals(lower) || "desktop.ini".equals(lower)) {
            return true;
        }
        return entry.extension.matches("tmp|temp|log|bak|old|part|crdownload|cache|dmp");
    }

    private static int depthOf(String relPath) {
        if (relPath == null || relPath.isEmpty()) return 0;
        int d = 1;
        for (int i = 0; i < relPath.length(); i++) {
            if (relPath.charAt(i) == '/') d++;
        }
        return d;
    }

    public static String parentPathOf(String relPath) {
        if (relPath == null || relPath.isEmpty()) return "";
        int slash = relPath.lastIndexOf('/');
        return slash > 0 ? relPath.substring(0, slash) : "";
    }

    private static String bytesToHex(byte[] digest) {
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) sb.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        return sb.toString();
    }

    public static String buildTxtReport(AuditReport r) {
        StringBuilder sb = new StringBuilder();
        sb.append("FOLDA Storage Intelligence Report\n");
        sb.append("Folder: ").append(r.rootLabel).append('\n');
        sb.append("Files: ").append(r.totalFiles).append(" | Folders: ").append(r.totalDirs);
        if (r.truncated) sb.append(" (truncated at limit)");
        sb.append('\n');
        sb.append("Total size: ").append(SafFileHelper.formatBytes(r.totalBytes)).append('\n');
        sb.append("Reclaimable duplicates: ").append(SafFileHelper.formatBytes(r.totalReclaimableBytes)).append('\n');
        sb.append("Scan duration: ").append(r.scanDurationMs).append(" ms\n\n");

        sb.append("=== Categories ===\n");
        for (SafFileHelper.Category cat : new SafFileHelper.Category[]{
                SafFileHelper.Category.IMAGES, SafFileHelper.Category.DOCUMENTS,
                SafFileHelper.Category.MEDIA, SafFileHelper.Category.CODE,
                SafFileHelper.Category.ARCHIVES, SafFileHelper.Category.OTHER}) {
            sb.append("  - ").append(cat.name()).append(": ")
                    .append(SafFileHelper.formatBytes(r.bytesByCategory.getOrDefault(cat, 0L)))
                    .append(" (").append(r.countByCategory.getOrDefault(cat, 0)).append(")\n");
        }

        sb.append("\n=== Top Subfolders ===\n");
        int subLimit = Math.min(25, r.topSubfolders.size());
        for (int i = 0; i < subLimit; i++) {
            FolderNode n = r.topSubfolders.get(i);
            sb.append("  - ").append(n.relativePath).append(" : ")
                    .append(SafFileHelper.formatBytes(n.cumulativeBytes))
                    .append(" (").append(n.cumulativeFiles).append(" files)\n");
        }

        sb.append("\n=== Largest Files ===\n");
        for (SafFileHelper.DocEntry e : r.largestFiles) {
            sb.append("  - ").append(e.relativePath).append(" (")
                    .append(SafFileHelper.formatBytes(e.size)).append(")\n");
        }

        sb.append("\n=== Duplicate Groups (").append(r.duplicateGroups.size()).append(") ===\n");
        for (int g = 0; g < r.duplicateGroups.size(); g++) {
            DuplicateGroup dg = r.duplicateGroups.get(g);
            sb.append("  #").append(g + 1).append(" [")
                    .append(SafFileHelper.formatBytes(dg.fileSize)).append(" x ")
                    .append(dg.members.size()).append(" · waste ")
                    .append(SafFileHelper.formatBytes(dg.wastedBytes())).append("]\n");
            for (SafFileHelper.DocEntry m : dg.members) {
                sb.append("      * ").append(m.relativePath).append('\n');
            }
        }
        return sb.toString();
    }

    public static String buildCsvReport(AuditReport r) {
        StringBuilder sb = new StringBuilder();
        sb.append("Section,Name,RelativePath,Category,SizeBytes,LastModifiedMs,Extra\n");
        for (FolderNode n : r.topSubfolders) {
            sb.append("SUBFOLDER,").append(csv(n.name)).append(',').append(csv(n.relativePath))
                    .append(",FOLDER,").append(n.cumulativeBytes).append(",0,")
                    .append(csv(n.cumulativeFiles + " files")).append('\n');
        }
        for (SafFileHelper.DocEntry e : r.allFiles) {
            sb.append("FILE,").append(csv(e.name)).append(',').append(csv(e.relativePath))
                    .append(',').append(e.category.name()).append(',').append(e.size)
                    .append(',').append(e.lastModified).append(',').append(csv(e.mimeType)).append('\n');
        }
        for (int i = 0; i < r.duplicateGroups.size(); i++) {
            DuplicateGroup dg = r.duplicateGroups.get(i);
            for (SafFileHelper.DocEntry m : dg.members) {
                sb.append("DUPLICATE_GROUP_").append(i + 1).append(',').append(csv(m.name))
                        .append(',').append(csv(m.relativePath)).append(',').append(m.category.name())
                        .append(',').append(m.size).append(',').append(m.lastModified)
                        .append(',').append(csv(dg.sha256)).append('\n');
            }
        }
        return sb.toString();
    }

    public static String buildJsonReport(AuditReport r) {
        try {
            JSONObject root = new JSONObject();
            root.put("folder", r.rootLabel);
            root.put("totalFiles", r.totalFiles);
            root.put("totalDirs", r.totalDirs);
            root.put("totalBytes", r.totalBytes);
            root.put("reclaimableBytes", r.totalReclaimableBytes);
            root.put("scanDurationMs", r.scanDurationMs);
            root.put("truncated", r.truncated);

            JSONObject cats = new JSONObject();
            for (SafFileHelper.Category c : SafFileHelper.Category.values()) {
                if (c == SafFileHelper.Category.ALL) continue;
                JSONObject co = new JSONObject();
                co.put("bytes", r.bytesByCategory.getOrDefault(c, 0L));
                co.put("count", r.countByCategory.getOrDefault(c, 0));
                cats.put(c.name(), co);
            }
            root.put("categories", cats);

            JSONArray subs = new JSONArray();
            int subLimit = Math.min(40, r.topSubfolders.size());
            for (int i = 0; i < subLimit; i++) {
                FolderNode n = r.topSubfolders.get(i);
                JSONObject so = new JSONObject();
                so.put("path", n.relativePath);
                so.put("bytes", n.cumulativeBytes);
                so.put("files", n.cumulativeFiles);
                subs.put(so);
            }
            root.put("topSubfolders", subs);

            JSONArray dups = new JSONArray();
            for (DuplicateGroup dg : r.duplicateGroups) {
                JSONObject go = new JSONObject();
                go.put("sha256", dg.sha256);
                go.put("fileSize", dg.fileSize);
                go.put("wastedBytes", dg.wastedBytes());
                JSONArray paths = new JSONArray();
                for (SafFileHelper.DocEntry m : dg.members) paths.put(m.relativePath);
                go.put("paths", paths);
                dups.put(go);
            }
            root.put("duplicateGroups", dups);
            return root.toString(2);
        } catch (Exception e) {
            return "{}";
        }
    }

    private static String csv(String v) {
        if (v == null) return "\"\"";
        return "\"" + v.replace("\"", "\"\"") + "\"";
    }
}
