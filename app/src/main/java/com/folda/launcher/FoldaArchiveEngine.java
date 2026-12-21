package com.folda.launcher;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import android.provider.DocumentsContract;

import com.github.junrar.Archive;
import com.github.junrar.rarfile.FileHeader;

import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry;
import org.apache.commons.compress.archivers.sevenz.SevenZFile;
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream;
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Flagship multi-format archive engine for FOLDA:
 * - Magic-byte format detection (ZIP, 7z, RAR4, RAR5 detection, TAR, TAR.GZ, TAR.BZ2, TAR.XZ)
 * - Multi-format creation from files or recursive SAF folders (ZIP with compression level, 7z, TAR, TAR.GZ)
 * - Deep tree inspection up to 5,000 entries with size & ratio telemetry
 * - Selective / full extraction with Zip-Slip protection & conflict policies (Rename / Skip / Overwrite)
 * - Streamed integrity verification & 1-tap conversion to ZIP
 * - Isolated single-entry cache extraction for instant QuickPreviewSheet
 */
public final class FoldaArchiveEngine {
    public static final int MAX_INSPECT_ENTRIES = 5_000;
    public static final long MAX_PREVIEW_BYTES = 15L * 1024L * 1024L;

    public enum ArchiveFormat {
        ZIP("ZIP", "application/zip", ".zip"),
        SEVEN_Z("7Z", "application/x-7z-compressed", ".7z"),
        RAR4("RAR4", "application/vnd.rar", ".rar"),
        RAR5("RAR5", "application/vnd.rar", ".rar"),
        TAR("TAR", "application/x-tar", ".tar"),
        TAR_GZ("TAR.GZ", "application/gzip", ".tar.gz"),
        TAR_BZ2("TAR.BZ2", "application/x-bzip2", ".tar.bz2"),
        TAR_XZ("TAR.XZ", "application/x-xz", ".tar.xz"),
        UNKNOWN("ARCHIVE", "application/octet-stream", "");

        public final String label;
        public final String mime;
        public final String ext;

        ArchiveFormat(String label, String mime, String ext) {
            this.label = label;
            this.mime = mime;
            this.ext = ext;
        }
    }

    public enum ConflictPolicy {
        RENAME, SKIP, OVERWRITE
    }

    public static final class ArchiveItem {
        public final String cleanPath;
        public final String name;
        public final String parentPath;
        public final long size;
        public final long compressedSize;
        public final long lastModifiedMs;
        public final boolean isDirectory;

        ArchiveItem(String rawName, long size, long compressedSize, long lastModifiedMs, boolean isDirectory) {
            String sanitized = sanitizePath(rawName);
            this.cleanPath = sanitized != null ? sanitized : (rawName == null ? "" : rawName);
            int slash = this.cleanPath.lastIndexOf('/');
            this.parentPath = slash > 0 ? this.cleanPath.substring(0, slash) : "";
            this.name = slash >= 0 ? this.cleanPath.substring(slash + 1) : this.cleanPath;
            this.size = Math.max(0L, size);
            this.compressedSize = Math.max(0L, compressedSize);
            this.lastModifiedMs = Math.max(0L, lastModifiedMs);
            this.isDirectory = isDirectory;
        }
    }

    public static final class ArchiveNode {
        public final String path;
        public long totalSize;
        public int totalFiles;
        public final List<ArchiveItem> directFiles = new ArrayList<>();
        public final List<String> childDirs = new ArrayList<>();

        ArchiveNode(String path) {
            this.path = path;
        }
    }

    public static final class ArchiveReport {
        public final ArchiveFormat format;
        public final String archiveName;
        public final long archiveBytes;
        public final long totalUncompressed;
        public final long totalCompressed;
        public final int totalFiles;
        public final int totalDirs;
        public final boolean truncated;
        public final List<ArchiveItem> items;
        public final Map<String, ArchiveNode> tree;

        ArchiveReport(
                ArchiveFormat format,
                String archiveName,
                long archiveBytes,
                long totalUncompressed,
                long totalCompressed,
                int totalFiles,
                int totalDirs,
                boolean truncated,
                List<ArchiveItem> items,
                Map<String, ArchiveNode> tree) {
            this.format = format;
            this.archiveName = archiveName;
            this.archiveBytes = archiveBytes;
            this.totalUncompressed = totalUncompressed;
            this.totalCompressed = totalCompressed;
            this.totalFiles = totalFiles;
            this.totalDirs = totalDirs;
            this.truncated = truncated;
            this.items = items;
            this.tree = tree;
        }
    }

    public static final class IntegrityReport {
        public final int testedFiles;
        public final int failedFiles;
        public final long bytesVerified;
        public final List<String> errorMessages;

        IntegrityReport(int testedFiles, int failedFiles, long bytesVerified, List<String> errorMessages) {
            this.testedFiles = testedFiles;
            this.failedFiles = failedFiles;
            this.bytesVerified = bytesVerified;
            this.errorMessages = errorMessages;
        }
    }

    private FoldaArchiveEngine() {}

    /** Reliable archive format detection using magic bytes first, then filename extension fallback. */
    public static ArchiveFormat detectFormat(Context context, Uri uri, String displayName) {
        byte[] hdr = new byte[265];
        int read = 0;
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in != null) {
                while (read < hdr.length) {
                    int r = in.read(hdr, read, hdr.length - read);
                    if (r == -1) break;
                    read += r;
                }
            }
        } catch (Exception ignored) {
        }

        if (read >= 4 && hdr[0] == 0x50 && hdr[1] == 0x4B
                && ((hdr[2] == 0x03 && hdr[3] == 0x04)
                || (hdr[2] == 0x05 && hdr[3] == 0x06)
                || (hdr[2] == 0x07 && hdr[3] == 0x08))) {
            return ArchiveFormat.ZIP;
        }
        if (read >= 6 && hdr[0] == 0x37 && hdr[1] == 0x7A && (hdr[2] & 0xFF) == 0xBC
                && (hdr[3] & 0xFF) == 0xAF && hdr[4] == 0x27 && hdr[5] == 0x1C) {
            return ArchiveFormat.SEVEN_Z;
        }
        if (read >= 8 && hdr[0] == 0x52 && hdr[1] == 0x61 && hdr[2] == 0x72 && hdr[3] == 0x21
                && hdr[4] == 0x1A && hdr[5] == 0x07 && hdr[6] == 0x01 && hdr[7] == 0x00) {
            return ArchiveFormat.RAR5;
        }
        if (read >= 7 && hdr[0] == 0x52 && hdr[1] == 0x61 && hdr[2] == 0x72 && hdr[3] == 0x21
                && hdr[4] == 0x1A && hdr[5] == 0x07 && hdr[6] == 0x00) {
            return ArchiveFormat.RAR4;
        }
        if (read >= 2 && hdr[0] == 0x1F && (hdr[1] & 0xFF) == 0x8B) {
            return ArchiveFormat.TAR_GZ;
        }
        if (read >= 3 && hdr[0] == 0x42 && hdr[1] == 0x5A && hdr[2] == 0x68) {
            return ArchiveFormat.TAR_BZ2;
        }
        if (read >= 6 && (hdr[0] & 0xFF) == 0xFD && hdr[1] == 0x37 && hdr[2] == 0x7A
                && hdr[3] == 0x58 && hdr[4] == 0x5A && hdr[5] == 0x00) {
            return ArchiveFormat.TAR_XZ;
        }
        if (read >= 262) {
            String magic = new String(hdr, 257, 5, StandardCharsets.US_ASCII);
            if ("ustar".equals(magic)) {
                return ArchiveFormat.TAR;
            }
        }

        String lower = displayName == null ? "" : displayName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".7z")) return ArchiveFormat.SEVEN_Z;
        if (lower.endsWith(".rar")) return ArchiveFormat.RAR4;
        if (lower.endsWith(".tar.gz") || lower.endsWith(".tgz")) return ArchiveFormat.TAR_GZ;
        if (lower.endsWith(".tar.bz2") || lower.endsWith(".tbz2")) return ArchiveFormat.TAR_BZ2;
        if (lower.endsWith(".tar.xz") || lower.endsWith(".txz")) return ArchiveFormat.TAR_XZ;
        if (lower.endsWith(".tar")) return ArchiveFormat.TAR;
        if (lower.endsWith(".zip") || lower.endsWith(".apk") || lower.endsWith(".jar")) {
            return ArchiveFormat.ZIP;
        }
        return ArchiveFormat.ZIP;
    }

    /** Inspects an archive up to 5,000 entries and builds a navigable directory tree. */
    public static ArchiveReport inspectReport(
            Context context,
            Uri uri,
            AtomicBoolean cancelled) throws Exception {
        SafFileHelper.DocEntry meta = SafFileHelper.querySingleDocument(context, uri);
        String name = meta != null && !meta.name.isEmpty() ? meta.name : SafFileHelper.queryDisplayName(context, uri);
        long archiveBytes = meta != null ? meta.size : 0L;
        ArchiveFormat format = detectFormat(context, uri, name);

        if (format == ArchiveFormat.RAR5) {
            throw new IOException("RAR5 format is not supported (only RAR4, ZIP, 7z, and TAR variants).");
        }

        List<ArchiveItem> items = new ArrayList<>();
        boolean[] truncated = {false};

        switch (format) {
            case SEVEN_Z:
                inspect7z(context, uri, items, truncated, cancelled);
                break;
            case RAR4:
                inspectRar(context, uri, items, truncated, cancelled);
                break;
            case TAR:
            case TAR_GZ:
            case TAR_BZ2:
            case TAR_XZ:
                inspectTar(context, uri, format, items, truncated, cancelled);
                break;
            case ZIP:
            default:
                inspectZip(context, uri, items, truncated, cancelled);
                break;
        }

        long totalUncompressed = 0L;
        long totalCompressed = 0L;
        int files = 0;
        int dirs = 0;
        Map<String, ArchiveNode> tree = new LinkedHashMap<>();
        tree.put("", new ArchiveNode(""));

        for (ArchiveItem item : items) {
            if (item.cleanPath.isEmpty()) continue;
            ensureTreeAncestors(tree, item.isDirectory ? item.cleanPath : item.parentPath);
            if (item.isDirectory) {
                dirs++;
            } else {
                files++;
                totalUncompressed += item.size;
                totalCompressed += item.compressedSize;
                ArchiveNode parent = tree.get(item.parentPath);
                if (parent != null) parent.directFiles.add(item);

                String walk = item.parentPath;
                while (true) {
                    ArchiveNode node = tree.get(walk);
                    if (node != null) {
                        node.totalSize += item.size;
                        node.totalFiles++;
                    }
                    if (walk.isEmpty()) break;
                    int s = walk.lastIndexOf('/');
                    walk = s > 0 ? walk.substring(0, s) : "";
                }
            }
        }

        if (totalCompressed <= 0L && archiveBytes > 0L) {
            totalCompressed = archiveBytes;
        }

        return new ArchiveReport(format, name, archiveBytes, totalUncompressed, totalCompressed,
                files, dirs, truncated[0], items, tree);
    }

    private static void ensureTreeAncestors(Map<String, ArchiveNode> tree, String dirPath) {
        if (dirPath == null || dirPath.isEmpty()) return;
        String[] parts = dirPath.split("/");
        String cur = "";
        for (String part : parts) {
            if (part.isEmpty()) continue;
            String parentPath = cur;
            cur = cur.isEmpty() ? part : (cur + "/" + part);
            if (!tree.containsKey(cur)) {
                tree.put(cur, new ArchiveNode(cur));
                ArchiveNode parent = tree.get(parentPath);
                if (parent != null && !parent.childDirs.contains(cur)) {
                    parent.childDirs.add(cur);
                }
            }
        }
    }

    /** Creates a ZIP, 7z, TAR, or TAR.GZ archive from SAF files/folder entries. */
    public static int createArchive(
            Context context,
            List<SafFileHelper.DocEntry> entries,
            ArchiveFormat format,
            int zipLevel,
            Uri destUri,
            FoldaToolsEngine.ProgressListener listener,
            AtomicBoolean cancelled) throws Exception {
        ContentResolver cr = context.getContentResolver();
        List<SafFileHelper.DocEntry> filesOnly = new ArrayList<>();
        for (SafFileHelper.DocEntry e : entries) {
            if (e != null && !e.isDirectory) filesOnly.add(e);
        }
        if (filesOnly.isEmpty()) throw new IOException("No files selected");

        if (format == ArchiveFormat.SEVEN_Z) {
            return create7z(context, filesOnly, destUri, listener, cancelled);
        }
        if (format == ArchiveFormat.TAR || format == ArchiveFormat.TAR_GZ) {
            return createTar(context, filesOnly, format == ArchiveFormat.TAR_GZ, destUri, listener, cancelled);
        }

        // Default: ZIP with selectable level
        int written = 0;
        byte[] buf = new byte[16 * 1024];
        try (OutputStream os = cr.openOutputStream(destUri);
             ZipOutputStream zos = os != null ? new ZipOutputStream(new BufferedOutputStream(os)) : null) {
            if (zos == null) throw new IOException("Cannot open destination ZIP");
            zos.setLevel(Math.max(0, Math.min(9, zipLevel)));
            for (SafFileHelper.DocEntry entry : filesOnly) {
                if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                String path = safeEntryName(entry);
                if (path == null) continue;
                if (listener != null) listener.onProgress(path, written + 1, filesOnly.size());
                try (InputStream in = cr.openInputStream(entry.uri)) {
                    if (in == null) continue;
                    ZipEntry ze = new ZipEntry(path);
                    if (entry.lastModified > 0L) ze.setTime(entry.lastModified);
                    zos.putNextEntry(ze);
                    int r;
                    while ((r = in.read(buf)) != -1) {
                        if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                        zos.write(buf, 0, r);
                    }
                    zos.closeEntry();
                    written++;
                }
            }
            zos.finish();
        }
        return written;
    }

    private static int create7z(
            Context context,
            List<SafFileHelper.DocEntry> filesOnly,
            Uri destUri,
            FoldaToolsEngine.ProgressListener listener,
            AtomicBoolean cancelled) throws Exception {
        File tmp = File.createTempFile("folda_create_", ".7z", context.getCacheDir());
        int written = 0;
        byte[] buf = new byte[16 * 1024];
        ContentResolver cr = context.getContentResolver();
        try {
            try (SevenZOutputFile sevenZ = new SevenZOutputFile(tmp)) {
                for (SafFileHelper.DocEntry entry : filesOnly) {
                    if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                    String path = safeEntryName(entry);
                    if (path == null) continue;
                    if (listener != null) listener.onProgress(path, written + 1, filesOnly.size());
                    try (InputStream in = cr.openInputStream(entry.uri)) {
                        if (in == null) continue;
                        SevenZArchiveEntry ze = new SevenZArchiveEntry();
                        ze.setName(path);
                        ze.setDirectory(false);
                        if (entry.lastModified > 0L) ze.setLastModifiedDate(new Date(entry.lastModified));
                        sevenZ.putArchiveEntry(ze);
                        int r;
                        while ((r = in.read(buf)) != -1) {
                            if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                            sevenZ.write(buf, 0, r);
                        }
                        sevenZ.closeArchiveEntry();
                        written++;
                    }
                }
                sevenZ.finish();
            }
            try (FileInputStream fis = new FileInputStream(tmp);
                 OutputStream out = cr.openOutputStream(destUri)) {
                if (out == null) throw new IOException("Cannot write 7z destination");
                SafFileHelper.copyStream(fis, out, cancelled);
            }
        } finally {
            tmp.delete();
        }
        return written;
    }

    private static int createTar(
            Context context,
            List<SafFileHelper.DocEntry> filesOnly,
            boolean gzip,
            Uri destUri,
            FoldaToolsEngine.ProgressListener listener,
            AtomicBoolean cancelled) throws Exception {
        int written = 0;
        byte[] buf = new byte[16 * 1024];
        ContentResolver cr = context.getContentResolver();
        try (OutputStream raw = cr.openOutputStream(destUri);
             BufferedOutputStream bos = raw != null ? new BufferedOutputStream(raw) : null;
             OutputStream comp = (bos != null && gzip) ? new GzipCompressorOutputStream(bos) : bos;
             TarArchiveOutputStream tar = comp != null ? new TarArchiveOutputStream(comp) : null) {
            if (tar == null) throw new IOException("Cannot open TAR destination");
            tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
            tar.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX);
            for (SafFileHelper.DocEntry entry : filesOnly) {
                if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                String path = safeEntryName(entry);
                if (path == null) continue;
                if (listener != null) listener.onProgress(path, written + 1, filesOnly.size());
                try (InputStream in = cr.openInputStream(entry.uri)) {
                    if (in == null) continue;
                    TarArchiveEntry te = new TarArchiveEntry(path);
                    te.setSize(entry.size);
                    if (entry.lastModified > 0L) te.setModTime(entry.lastModified);
                    tar.putArchiveEntry(te);
                    int r;
                    while ((r = in.read(buf)) != -1) {
                        if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                        tar.write(buf, 0, r);
                    }
                    tar.closeArchiveEntry();
                    written++;
                }
            }
            tar.finish();
        }
        return written;
    }

    /** Full or selective extraction with Zip-Slip protection, optional subfolder, and conflict policy. */
    public static int extractSelected(
            Context context,
            Uri uri,
            ArchiveFormat format,
            Uri destTreeUri,
            String destRootDocId,
            String subfolderName,
            Set<String> selectedPathsOrNull,
            ConflictPolicy policy,
            FoldaToolsEngine.ProgressListener listener,
            AtomicBoolean cancelled) throws Exception {
        if (format == ArchiveFormat.RAR5) {
            throw new IOException("RAR5 format is not supported");
        }
        Map<String, String> dirCache = new HashMap<>();
        dirCache.put("", destRootDocId);
        String activeRoot = destRootDocId;
        if (subfolderName != null && !subfolderName.trim().isEmpty()) {
            String safeSub = SafFileHelper.sanitizeFileName(subfolderName.trim());
            if (safeSub != null) {
                activeRoot = ensureDirs(context, destTreeUri, safeSub, dirCache);
                dirCache.clear();
                dirCache.put("", activeRoot);
            }
        }

        switch (format) {
            case SEVEN_Z:
                return extract7z(context, uri, destTreeUri, dirCache, selectedPathsOrNull, policy, listener, cancelled);
            case RAR4:
                return extractRar(context, uri, destTreeUri, dirCache, selectedPathsOrNull, policy, listener, cancelled);
            case TAR:
            case TAR_GZ:
            case TAR_BZ2:
            case TAR_XZ:
                return extractTar(context, uri, format, destTreeUri, dirCache, selectedPathsOrNull, policy, listener, cancelled);
            case ZIP:
            default:
                return extractZip(context, uri, destTreeUri, dirCache, selectedPathsOrNull, policy, listener, cancelled);
        }
    }

    /** Verifies every readable entry stream without writing anything to storage. */
    public static IntegrityReport verifyIntegrity(
            Context context,
            Uri uri,
            ArchiveFormat format,
            FoldaToolsEngine.ProgressListener listener,
            AtomicBoolean cancelled) throws Exception {
        int tested = 0;
        int failed = 0;
        long verifiedBytes = 0L;
        List<String> errors = new ArrayList<>();
        byte[] buf = new byte[16 * 1024];

        if (format == ArchiveFormat.ZIP) {
            try (InputStream raw = context.getContentResolver().openInputStream(uri);
                 ZipInputStream zis = raw != null ? new ZipInputStream(new BufferedInputStream(raw)) : null) {
                if (zis == null) throw new IOException("Cannot open ZIP");
                ZipEntry e;
                while ((e = zis.getNextEntry()) != null) {
                    if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                    if (!e.isDirectory()) {
                        tested++;
                        if (listener != null) listener.onProgress(e.getName(), tested, 0);
                        try {
                            int r;
                            while ((r = zis.read(buf)) != -1) {
                                if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                                verifiedBytes += r;
                            }
                        } catch (Exception ex) {
                            failed++;
                            errors.add(e.getName() + ": " + ex.getMessage());
                        }
                    }
                    zis.closeEntry();
                }
            }
        } else if (format == ArchiveFormat.SEVEN_Z) {
            File tmp = copyToTemp(context, uri, ".7z", cancelled);
            try (SevenZFile sevenZ = SevenZFile.builder().setFile(tmp).get()) {
                SevenZArchiveEntry e;
                while ((e = sevenZ.getNextEntry()) != null) {
                    if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                    if (!e.isDirectory()) {
                        tested++;
                        if (listener != null) listener.onProgress(e.getName(), tested, 0);
                        try {
                            int r;
                            while ((r = sevenZ.read(buf)) != -1) {
                                if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                                verifiedBytes += r;
                            }
                        } catch (Exception ex) {
                            failed++;
                            errors.add(e.getName() + ": " + ex.getMessage());
                        }
                    }
                }
            } finally {
                tmp.delete();
            }
        } else if (format == ArchiveFormat.RAR4) {
            File tmp = copyToTemp(context, uri, ".rar", cancelled);
            OutputStream sink = new OutputStream() {
                @Override public void write(int b) {}
                @Override public void write(byte[] b, int off, int len) {}
            };
            try (Archive arc = new Archive(tmp)) {
                for (FileHeader h : arc.getFileHeaders()) {
                    if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                    if (!h.isDirectory()) {
                        tested++;
                        if (listener != null) listener.onProgress(h.getFileName(), tested, 0);
                        try {
                            arc.extractFile(h, sink);
                            verifiedBytes += Math.max(0L, h.getFullUnpackSize());
                        } catch (Exception ex) {
                            failed++;
                            errors.add(h.getFileName() + ": " + ex.getMessage());
                        }
                    }
                }
            } finally {
                tmp.delete();
            }
        } else {
            try (TarArchiveInputStream tar = openTarStream(context, uri, format)) {
                TarArchiveEntry e;
                while ((e = tar.getNextEntry()) != null) {
                    if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                    if (!e.isDirectory()) {
                        tested++;
                        if (listener != null) listener.onProgress(e.getName(), tested, 0);
                        try {
                            int r;
                            while ((r = tar.read(buf)) != -1) {
                                if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                                verifiedBytes += r;
                            }
                        } catch (Exception ex) {
                            failed++;
                            errors.add(e.getName() + ": " + ex.getMessage());
                        }
                    }
                }
            }
        }

        return new IntegrityReport(tested, failed, verifiedBytes, errors);
    }

    /** Repacks any supported archive format into a clean universal ZIP via SAF. */
    public static int convertToZip(
            Context context,
            Uri sourceUri,
            ArchiveFormat sourceFormat,
            Uri destZipUri,
            FoldaToolsEngine.ProgressListener listener,
            AtomicBoolean cancelled) throws Exception {
        int written = 0;
        byte[] buf = new byte[16 * 1024];
        try (OutputStream os = context.getContentResolver().openOutputStream(destZipUri);
             ZipOutputStream zos = os != null ? new ZipOutputStream(new BufferedOutputStream(os)) : null) {
            if (zos == null) throw new IOException("Cannot write destination ZIP");

            if (sourceFormat == ArchiveFormat.SEVEN_Z) {
                File tmp = copyToTemp(context, sourceUri, ".7z", cancelled);
                try (SevenZFile sevenZ = SevenZFile.builder().setFile(tmp).get()) {
                    SevenZArchiveEntry e;
                    while ((e = sevenZ.getNextEntry()) != null) {
                        if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                        String safe = sanitizePath(e.getName());
                        if (safe == null || e.isDirectory()) continue;
                        if (listener != null) listener.onProgress(safe, written + 1, 0);
                        zos.putNextEntry(new ZipEntry(safe));
                        int r;
                        while ((r = sevenZ.read(buf)) != -1) zos.write(buf, 0, r);
                        zos.closeEntry();
                        written++;
                    }
                } finally {
                    tmp.delete();
                }
            } else if (sourceFormat == ArchiveFormat.RAR4) {
                File tmp = copyToTemp(context, sourceUri, ".rar", cancelled);
                try (Archive arc = new Archive(tmp)) {
                    for (FileHeader h : arc.getFileHeaders()) {
                        if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                        String safe = sanitizePath(h.getFileName());
                        if (safe == null || h.isDirectory()) continue;
                        if (listener != null) listener.onProgress(safe, written + 1, 0);
                        zos.putNextEntry(new ZipEntry(safe));
                        arc.extractFile(h, zos);
                        zos.closeEntry();
                        written++;
                    }
                } finally {
                    tmp.delete();
                }
            } else if (sourceFormat == ArchiveFormat.ZIP) {
                try (InputStream raw = context.getContentResolver().openInputStream(sourceUri);
                     ZipInputStream zis = raw != null ? new ZipInputStream(new BufferedInputStream(raw)) : null) {
                    if (zis == null) throw new IOException("Cannot read source ZIP");
                    ZipEntry e;
                    while ((e = zis.getNextEntry()) != null) {
                        if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                        String safe = sanitizePath(e.getName());
                        if (safe != null && !e.isDirectory()) {
                            if (listener != null) listener.onProgress(safe, written + 1, 0);
                            zos.putNextEntry(new ZipEntry(safe));
                            int r;
                            while ((r = zis.read(buf)) != -1) zos.write(buf, 0, r);
                            zos.closeEntry();
                            written++;
                        }
                        zis.closeEntry();
                    }
                }
            } else {
                try (TarArchiveInputStream tar = openTarStream(context, sourceUri, sourceFormat)) {
                    TarArchiveEntry e;
                    while ((e = tar.getNextEntry()) != null) {
                        if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                        String safe = sanitizePath(e.getName());
                        if (safe == null || e.isDirectory()) continue;
                        if (listener != null) listener.onProgress(safe, written + 1, 0);
                        zos.putNextEntry(new ZipEntry(safe));
                        int r;
                        while ((r = tar.read(buf)) != -1) zos.write(buf, 0, r);
                        zos.closeEntry();
                        written++;
                    }
                }
            }
            zos.finish();
        }
        return written;
    }

    /** Extracts a single archive entry into an ephemeral cache file for QuickPreviewSheet. */
    public static File extractEntryToCache(
            Context context,
            Uri archiveUri,
            ArchiveFormat format,
            String targetCleanPath,
            AtomicBoolean cancelled) throws Exception {
        String safeFile = SafFileHelper.sanitizeFileName(
                targetCleanPath.contains("/") ? targetCleanPath.substring(targetCleanPath.lastIndexOf('/') + 1) : targetCleanPath);
        if (safeFile == null) safeFile = "preview.bin";
        File outFile = new File(context.getCacheDir(), "folda_arc_prev_" + System.currentTimeMillis() + "_" + safeFile);
        byte[] buf = new byte[16 * 1024];
        boolean found = false;

        try {
            if (format == ArchiveFormat.ZIP) {
                try (InputStream raw = context.getContentResolver().openInputStream(archiveUri);
                     ZipInputStream zis = raw != null ? new ZipInputStream(new BufferedInputStream(raw)) : null) {
                    if (zis == null) throw new IOException("Cannot open ZIP");
                    ZipEntry e;
                    while ((e = zis.getNextEntry()) != null) {
                        if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                        if (!e.isDirectory() && targetCleanPath.equals(sanitizePath(e.getName()))) {
                            copyLimited(zis, outFile, buf, cancelled);
                            found = true;
                            break;
                        }
                        zis.closeEntry();
                    }
                }
            } else if (format == ArchiveFormat.SEVEN_Z) {
                File tmp = copyToTemp(context, archiveUri, ".7z", cancelled);
                try (SevenZFile sevenZ = SevenZFile.builder().setFile(tmp).get()) {
                    SevenZArchiveEntry e;
                    while ((e = sevenZ.getNextEntry()) != null) {
                        if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                        if (!e.isDirectory() && targetCleanPath.equals(sanitizePath(e.getName()))) {
                            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                                long total = 0L;
                                int r;
                                while ((r = sevenZ.read(buf)) != -1) {
                                    if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                                    total += r;
                                    if (total > MAX_PREVIEW_BYTES) throw new IOException("File > 15 MB preview limit");
                                    fos.write(buf, 0, r);
                                }
                            }
                            found = true;
                            break;
                        }
                    }
                } finally {
                    tmp.delete();
                }
            } else if (format == ArchiveFormat.RAR4) {
                File tmp = copyToTemp(context, archiveUri, ".rar", cancelled);
                try (Archive arc = new Archive(tmp)) {
                    for (FileHeader h : arc.getFileHeaders()) {
                        if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                        if (!h.isDirectory() && targetCleanPath.equals(sanitizePath(h.getFileName()))) {
                            if (h.getFullUnpackSize() > MAX_PREVIEW_BYTES) {
                                throw new IOException("File > 15 MB preview limit");
                            }
                            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                                arc.extractFile(h, fos);
                            }
                            found = true;
                            break;
                        }
                    }
                } finally {
                    tmp.delete();
                }
            } else {
                try (TarArchiveInputStream tar = openTarStream(context, archiveUri, format)) {
                    TarArchiveEntry e;
                    while ((e = tar.getNextEntry()) != null) {
                        if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                        if (!e.isDirectory() && targetCleanPath.equals(sanitizePath(e.getName()))) {
                            copyLimited(tar, outFile, buf, cancelled);
                            found = true;
                            break;
                        }
                    }
                }
            }
        } catch (Exception e) {
            outFile.delete();
            throw e;
        }
        if (!found) {
            outFile.delete();
            throw new IOException("Entry not found");
        }
        return outFile;
    }

    private static void copyLimited(InputStream in, File dest, byte[] buf, AtomicBoolean cancelled) throws IOException {
        try (FileOutputStream fos = new FileOutputStream(dest)) {
            long total = 0L;
            int r;
            while ((r = in.read(buf)) != -1) {
                if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                total += r;
                if (total > MAX_PREVIEW_BYTES) throw new IOException("File > 15 MB preview limit");
                fos.write(buf, 0, r);
            }
        }
    }

    // ---- Internal Format Inspectors ----

    private static void inspectZip(Context context, Uri uri, List<ArchiveItem> out,
                                   boolean[] truncated, AtomicBoolean cancelled) throws IOException {
        try (InputStream raw = context.getContentResolver().openInputStream(uri);
             ZipInputStream zis = raw != null ? new ZipInputStream(new BufferedInputStream(raw)) : null) {
            if (zis == null) throw new IOException("Cannot open ZIP");
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (cancelled != null && cancelled.get()) break;
                if (out.size() >= MAX_INSPECT_ENTRIES) {
                    truncated[0] = true;
                    break;
                }
                out.add(new ArchiveItem(entry.getName(), entry.getSize(), entry.getCompressedSize(),
                        entry.getTime(), entry.isDirectory()));
                zis.closeEntry();
            }
        }
    }

    private static void inspect7z(Context context, Uri uri, List<ArchiveItem> out,
                                  boolean[] truncated, AtomicBoolean cancelled) throws Exception {
        File tmp = copyToTemp(context, uri, ".7z", cancelled);
        try (SevenZFile sevenZ = SevenZFile.builder().setFile(tmp).get()) {
            SevenZArchiveEntry entry;
            while ((entry = sevenZ.getNextEntry()) != null) {
                if (cancelled != null && cancelled.get()) break;
                if (out.size() >= MAX_INSPECT_ENTRIES) {
                    truncated[0] = true;
                    break;
                }
                long mod = entry.getHasLastModifiedDate() ? entry.getLastModifiedDate().getTime() : 0L;
                out.add(new ArchiveItem(entry.getName(), entry.getSize(), 0L, mod, entry.isDirectory()));
            }
        } finally {
            tmp.delete();
        }
    }

    private static void inspectRar(Context context, Uri uri, List<ArchiveItem> out,
                                   boolean[] truncated, AtomicBoolean cancelled) throws Exception {
        File tmp = copyToTemp(context, uri, ".rar", cancelled);
        try (Archive archive = new Archive(tmp)) {
            for (FileHeader h : archive.getFileHeaders()) {
                if (cancelled != null && cancelled.get()) break;
                if (out.size() >= MAX_INSPECT_ENTRIES) {
                    truncated[0] = true;
                    break;
                }
                long mod = h.getMTime() != null ? h.getMTime().getTime() : 0L;
                out.add(new ArchiveItem(h.getFileName(), h.getFullUnpackSize(), h.getFullPackSize(),
                        mod, h.isDirectory()));
            }
        } finally {
            tmp.delete();
        }
    }

    private static void inspectTar(Context context, Uri uri, ArchiveFormat format, List<ArchiveItem> out,
                                   boolean[] truncated, AtomicBoolean cancelled) throws Exception {
        try (TarArchiveInputStream tar = openTarStream(context, uri, format)) {
            TarArchiveEntry entry;
            while ((entry = tar.getNextEntry()) != null) {
                if (cancelled != null && cancelled.get()) break;
                if (out.size() >= MAX_INSPECT_ENTRIES) {
                    truncated[0] = true;
                    break;
                }
                long mod = entry.getModTime() != null ? entry.getModTime().getTime() : 0L;
                out.add(new ArchiveItem(entry.getName(), entry.getSize(), 0L, mod, entry.isDirectory()));
            }
        }
    }

    // ---- Internal Selective Extractors ----

    private static int extractZip(
            Context context, Uri uri, Uri destTreeUri, Map<String, String> dirCache,
            Set<String> selected, ConflictPolicy policy,
            FoldaToolsEngine.ProgressListener listener, AtomicBoolean cancelled) throws IOException {
        int count = 0;
        byte[] buf = new byte[16 * 1024];
        try (InputStream raw = context.getContentResolver().openInputStream(uri);
             ZipInputStream zis = raw != null ? new ZipInputStream(new BufferedInputStream(raw)) : null) {
            if (zis == null) throw new IOException("Cannot open ZIP");
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                String safePath = sanitizePath(entry.getName());
                if (safePath != null && matchesSelection(safePath, selected)) {
                    if (entry.isDirectory()) {
                        ensureDirs(context, destTreeUri, safePath, dirCache);
                    } else {
                        Uri outUri = createTargetFile(context, destTreeUri, safePath, dirCache, policy);
                        if (outUri != null) {
                            if (listener != null) listener.onProgress(safePath, count + 1, 0);
                            try (OutputStream out = context.getContentResolver().openOutputStream(outUri)) {
                                if (out != null) {
                                    int r;
                                    while ((r = zis.read(buf)) != -1) {
                                        if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                                        out.write(buf, 0, r);
                                    }
                                    count++;
                                }
                            }
                        }
                    }
                }
                zis.closeEntry();
            }
        }
        return count;
    }

    private static int extract7z(
            Context context, Uri uri, Uri destTreeUri, Map<String, String> dirCache,
            Set<String> selected, ConflictPolicy policy,
            FoldaToolsEngine.ProgressListener listener, AtomicBoolean cancelled) throws Exception {
        File tmp = copyToTemp(context, uri, ".7z", cancelled);
        int count = 0;
        byte[] buf = new byte[16 * 1024];
        try (SevenZFile sevenZ = SevenZFile.builder().setFile(tmp).get()) {
            SevenZArchiveEntry entry;
            while ((entry = sevenZ.getNextEntry()) != null) {
                if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                String safePath = sanitizePath(entry.getName());
                if (safePath == null || !matchesSelection(safePath, selected)) continue;
                if (entry.isDirectory()) {
                    ensureDirs(context, destTreeUri, safePath, dirCache);
                } else {
                    Uri outUri = createTargetFile(context, destTreeUri, safePath, dirCache, policy);
                    if (outUri != null) {
                        if (listener != null) listener.onProgress(safePath, count + 1, 0);
                        try (OutputStream out = context.getContentResolver().openOutputStream(outUri)) {
                            if (out != null) {
                                int r;
                                while ((r = sevenZ.read(buf)) != -1) {
                                    if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                                    out.write(buf, 0, r);
                                }
                                count++;
                            }
                        }
                    }
                }
            }
        } finally {
            tmp.delete();
        }
        return count;
    }

    private static int extractRar(
            Context context, Uri uri, Uri destTreeUri, Map<String, String> dirCache,
            Set<String> selected, ConflictPolicy policy,
            FoldaToolsEngine.ProgressListener listener, AtomicBoolean cancelled) throws Exception {
        File tmp = copyToTemp(context, uri, ".rar", cancelled);
        int count = 0;
        try (Archive archive = new Archive(tmp)) {
            for (FileHeader h : archive.getFileHeaders()) {
                if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                String safePath = sanitizePath(h.getFileName());
                if (safePath == null || !matchesSelection(safePath, selected)) continue;
                if (h.isDirectory()) {
                    ensureDirs(context, destTreeUri, safePath, dirCache);
                } else {
                    Uri outUri = createTargetFile(context, destTreeUri, safePath, dirCache, policy);
                    if (outUri != null) {
                        if (listener != null) listener.onProgress(safePath, count + 1, 0);
                        try (OutputStream out = context.getContentResolver().openOutputStream(outUri)) {
                            if (out != null) {
                                archive.extractFile(h, out);
                                count++;
                            }
                        }
                    }
                }
            }
        } finally {
            tmp.delete();
        }
        return count;
    }

    private static int extractTar(
            Context context, Uri uri, ArchiveFormat format, Uri destTreeUri, Map<String, String> dirCache,
            Set<String> selected, ConflictPolicy policy,
            FoldaToolsEngine.ProgressListener listener, AtomicBoolean cancelled) throws Exception {
        int count = 0;
        byte[] buf = new byte[16 * 1024];
        try (TarArchiveInputStream tar = openTarStream(context, uri, format)) {
            TarArchiveEntry entry;
            while ((entry = tar.getNextEntry()) != null) {
                if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                String safePath = sanitizePath(entry.getName());
                if (safePath == null || !matchesSelection(safePath, selected)) continue;
                if (entry.isDirectory()) {
                    ensureDirs(context, destTreeUri, safePath, dirCache);
                } else {
                    Uri outUri = createTargetFile(context, destTreeUri, safePath, dirCache, policy);
                    if (outUri != null) {
                        if (listener != null) listener.onProgress(safePath, count + 1, 0);
                        try (OutputStream out = context.getContentResolver().openOutputStream(outUri)) {
                            if (out != null) {
                                int r;
                                while ((r = tar.read(buf)) != -1) {
                                    if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                                    out.write(buf, 0, r);
                                }
                                count++;
                            }
                        }
                    }
                }
            }
        }
        return count;
    }

    private static TarArchiveInputStream openTarStream(Context context, Uri uri, ArchiveFormat format) throws IOException {
        InputStream raw = context.getContentResolver().openInputStream(uri);
        if (raw == null) throw new IOException("Cannot open TAR archive");
        InputStream buffered = new BufferedInputStream(raw);
        InputStream decomp = buffered;
        if (format == ArchiveFormat.TAR_GZ) decomp = new GzipCompressorInputStream(buffered);
        else if (format == ArchiveFormat.TAR_BZ2) decomp = new BZip2CompressorInputStream(buffered);
        else if (format == ArchiveFormat.TAR_XZ) decomp = new XZCompressorInputStream(buffered);
        return new TarArchiveInputStream(decomp);
    }

    private static boolean matchesSelection(String cleanPath, Set<String> selected) {
        if (selected == null || selected.isEmpty()) return true;
        if (selected.contains(cleanPath)) return true;
        for (String sel : selected) {
            if (cleanPath.startsWith(sel + "/")) return true;
        }
        return false;
    }

    private static String safeEntryName(SafFileHelper.DocEntry entry) {
        String raw = entry.relativePath.isEmpty() ? entry.name : entry.relativePath;
        return sanitizePath(raw);
    }

    private static File copyToTemp(Context context, Uri uri, String ext, AtomicBoolean cancelled) throws IOException {
        File tmp = File.createTempFile("folda_arc_", ext, context.getCacheDir());
        try (InputStream in = context.getContentResolver().openInputStream(uri);
             FileOutputStream fos = new FileOutputStream(tmp)) {
            if (in == null) throw new IOException("Stream unavailable");
            SafFileHelper.copyStream(in, fos, cancelled);
        } catch (IOException e) {
            tmp.delete();
            throw e;
        }
        return tmp;
    }

    public static String sanitizePath(String raw) {
        if (raw == null) return null;
        String cleaned = raw.replace('\\', '/').trim();
        while (cleaned.startsWith("/")) cleaned = cleaned.substring(1);
        while (cleaned.endsWith("/")) cleaned = cleaned.substring(0, cleaned.length() - 1);
        if (cleaned.isEmpty() || cleaned.contains("..") || cleaned.contains("//")) return null;
        return cleaned;
    }

    private static Uri createTargetFile(
            Context context, Uri treeUri, String safePath,
            Map<String, String> cache, ConflictPolicy policy) throws IOException {
        int slash = safePath.lastIndexOf('/');
        String parentRel = slash >= 0 ? safePath.substring(0, slash) : "";
        String fileName = slash >= 0 ? safePath.substring(slash + 1) : safePath;
        String parentDocId = ensureDirs(context, treeUri, parentRel, cache);
        Uri parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId);

        List<SafFileHelper.DocEntry> existing = SafFileHelper.listChildren(
                context, treeUri, parentDocId, false, "", 1000, null);
        Set<String> names = new HashSet<>();
        SafFileHelper.DocEntry conflict = null;
        for (SafFileHelper.DocEntry e : existing) {
            names.add(e.name.toLowerCase(Locale.ROOT));
            if (!e.isDirectory && e.name.equalsIgnoreCase(fileName)) conflict = e;
        }

        if (conflict != null) {
            if (policy == ConflictPolicy.SKIP) return null;
            if (policy == ConflictPolicy.OVERWRITE) {
                SafFileHelper.deleteDocument(context, conflict.uri);
            } else {
                fileName = uniqueFileName(fileName, names);
            }
        }
        return SafFileHelper.createFile(context, parentUri, "application/octet-stream", fileName);
    }

    private static String uniqueFileName(String name, Set<String> existingLower) {
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int n = 1; n < 999; n++) {
            String cand = base + " (" + n + ")" + ext;
            if (!existingLower.contains(cand.toLowerCase(Locale.ROOT))) return cand;
        }
        return base + "_" + System.currentTimeMillis() + ext;
    }

    private static String ensureDirs(
            Context context, Uri treeUri, String relativePath, Map<String, String> cache) throws IOException {
        if (relativePath == null || relativePath.isEmpty()) return cache.get("");
        if (cache.containsKey(relativePath)) return cache.get(relativePath);
        String[] parts = relativePath.split("/");
        String cur = "";
        String parentDocId = cache.get("");
        for (String part : parts) {
            if (part.isEmpty()) continue;
            cur = cur.isEmpty() ? part : cur + "/" + part;
            if (cache.containsKey(cur)) {
                parentDocId = cache.get(cur);
                continue;
            }
            String existing = null;
            for (SafFileHelper.DocEntry e : SafFileHelper.listChildren(
                    context, treeUri, parentDocId, false, "", 1000, null)) {
                if (e.isDirectory && e.name.equalsIgnoreCase(part)) {
                    existing = e.documentId;
                    break;
                }
            }
            if (existing != null) {
                parentDocId = existing;
            } else {
                Uri parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId);
                Uri created = SafFileHelper.createDirectory(context, parentUri, part);
                if (created == null) throw new IOException("Cannot create folder: " + part);
                parentDocId = DocumentsContract.getDocumentId(created);
            }
            cache.put(cur, parentDocId);
        }
        return parentDocId;
    }
}
