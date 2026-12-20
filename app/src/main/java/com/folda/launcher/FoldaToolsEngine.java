package com.folda.launcher;

import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.pdf.PdfDocument;
import android.net.Uri;
import android.os.Environment;
import android.os.StatFs;
import android.provider.DocumentsContract;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Real local tool engines for FOLDA v2.0.0:
 * - Streamed MD5 / SHA-1 / SHA-256 hashing
 * - ZIP creation, inspection & safe extraction (Zip-Slip protected)
 * - StatFs + SAF Storage Intelligence & SHA-256 duplicate finder
 * - CSV/TXT folder manifest export
 * - Images → PDF conversion via native android.graphics.pdf.PdfDocument
 */
public final class FoldaToolsEngine {
    public interface ProgressListener {
        void onProgress(String label, int current, int total);
    }

    public static final class HashResult {
        public final String md5;
        public final String sha1;
        public final String sha256;
        public final long bytesRead;

        HashResult(String md5, String sha1, String sha256, long bytesRead) {
            this.md5 = md5;
            this.sha1 = sha1;
            this.sha256 = sha256;
            this.bytesRead = bytesRead;
        }
    }

    public static final class ZipItem {
        public final String name;
        public final long size;
        public final long compressedSize;
        public final boolean isDirectory;

        ZipItem(String name, long size, long compressedSize, boolean isDirectory) {
            this.name = name;
            this.size = Math.max(0L, size);
            this.compressedSize = Math.max(0L, compressedSize);
            this.isDirectory = isDirectory;
        }
    }

    public static final class StorageSummary {
        public final long totalBytes;
        public final long freeBytes;
        public final long usedBytes;

        StorageSummary(long totalBytes, long freeBytes) {
            this.totalBytes = Math.max(0L, totalBytes);
            this.freeBytes = Math.max(0L, freeBytes);
            this.usedBytes = Math.max(0L, this.totalBytes - this.freeBytes);
        }
    }

    public static final class AnalysisReport {
        public final int totalFiles;
        public final int totalDirs;
        public final long totalBytes;
        public final Map<SafFileHelper.Category, Long> bytesByCategory;
        public final Map<SafFileHelper.Category, Integer> countByCategory;
        public final List<SafFileHelper.DocEntry> largestFiles;
        public final List<List<SafFileHelper.DocEntry>> duplicateGroups;

        AnalysisReport(
                int totalFiles,
                int totalDirs,
                long totalBytes,
                Map<SafFileHelper.Category, Long> bytesByCategory,
                Map<SafFileHelper.Category, Integer> countByCategory,
                List<SafFileHelper.DocEntry> largestFiles,
                List<List<SafFileHelper.DocEntry>> duplicateGroups) {
            this.totalFiles = totalFiles;
            this.totalDirs = totalDirs;
            this.totalBytes = totalBytes;
            this.bytesByCategory = bytesByCategory;
            this.countByCategory = countByCategory;
            this.largestFiles = largestFiles;
            this.duplicateGroups = duplicateGroups;
        }
    }

    private FoldaToolsEngine() {}

    /** Real accessible primary storage numbers via public StatFs API. */
    public static StorageSummary readPrimaryStorage() {
        try {
            StatFs stat = new StatFs(Environment.getExternalStorageDirectory().getPath());
            long total = stat.getTotalBytes();
            long free = stat.getAvailableBytes();
            return new StorageSummary(total, free);
        } catch (Exception e) {
            return new StorageSummary(0L, 0L);
        }
    }

    /** Streamed multi-algorithm hash computation (never loads whole file into memory). */
    public static HashResult computeHashes(
            Context context,
            Uri uri,
            AtomicBoolean cancelled) throws IOException {
        try {
            MessageDigest md5 = MessageDigest.getInstance("MD5");
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            long totalRead = 0L;
            byte[] buf = new byte[16 * 1024];
            try (InputStream in = context.getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("Stream unavailable");
                int read;
                while ((read = in.read(buf)) != -1) {
                    if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                    md5.update(buf, 0, read);
                    sha1.update(buf, 0, read);
                    sha256.update(buf, 0, read);
                    totalRead += read;
                }
            }
            return new HashResult(toHex(md5.digest()), toHex(sha1.digest()), toHex(sha256.digest()), totalRead);
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("Digest algorithm unavailable", e);
        }
    }

    public static String computeSha256(Context context, Uri uri, AtomicBoolean cancelled) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[16 * 1024];
            try (InputStream in = context.getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("Stream unavailable");
                int read;
                while ((read = in.read(buf)) != -1) {
                    if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                    md.update(buf, 0, read);
                }
            }
            return toHex(md.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    private static String toHex(byte[] digest) {
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            sb.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        }
        return sb.toString();
    }

    /** Create a ZIP archive from a list of SAF files into destination output URI. */
    public static int createZip(
            Context context,
            List<SafFileHelper.DocEntry> entries,
            Uri outputZipUri,
            ProgressListener listener,
            AtomicBoolean cancelled) throws IOException {
        ContentResolver cr = context.getContentResolver();
        int written = 0;
        int total = entries.size();
        byte[] buf = new byte[16 * 1024];

        try (OutputStream os = cr.openOutputStream(outputZipUri);
             ZipOutputStream zos = os != null ? new ZipOutputStream(new BufferedOutputStream(os)) : null) {
            if (zos == null) throw new IOException("Cannot open destination ZIP");
            for (SafFileHelper.DocEntry entry : entries) {
                if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                if (entry.isDirectory) continue;
                String zipName = entry.relativePath.isEmpty() ? entry.name : entry.relativePath;
                zipName = zipName.replace('\\', '/');
                while (zipName.startsWith("/")) zipName = zipName.substring(1);
                if (zipName.isEmpty() || zipName.contains("..")) continue;

                if (listener != null) listener.onProgress(entry.name, written + 1, total);
                try (InputStream in = cr.openInputStream(entry.uri)) {
                    if (in == null) continue;
                    zos.putNextEntry(new ZipEntry(zipName));
                    int read;
                    while ((read = in.read(buf)) != -1) {
                        if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                        zos.write(buf, 0, read);
                    }
                    zos.closeEntry();
                    written++;
                }
            }
            zos.finish();
        }
        return written;
    }

    /** Inspect ZIP entries without extracting (reads metadata headers safely). */
    public static List<ZipItem> inspectZip(Context context, Uri zipUri, AtomicBoolean cancelled) throws IOException {
        List<ZipItem> items = new ArrayList<>();
        try (InputStream raw = context.getContentResolver().openInputStream(zipUri);
             ZipInputStream zis = raw != null ? new ZipInputStream(new BufferedInputStream(raw)) : null) {
            if (zis == null) throw new IOException("Cannot open ZIP");
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null && items.size() < 500) {
                if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                items.add(new ZipItem(entry.getName(), entry.getSize(), entry.getCompressedSize(), entry.isDirectory()));
                zis.closeEntry();
            }
        }
        return items;
    }

    /** Safe ZIP extraction to a SAF destination directory with Zip-Slip protection. */
    public static int extractZip(
            Context context,
            Uri zipUri,
            Uri destTreeUri,
            String destRootDocId,
            ProgressListener listener,
            AtomicBoolean cancelled) throws IOException {
        ContentResolver cr = context.getContentResolver();
        int count = 0;
        Map<String, String> dirCache = new HashMap<>();
        dirCache.put("", destRootDocId);
        byte[] buf = new byte[16 * 1024];

        try (InputStream raw = cr.openInputStream(zipUri);
             ZipInputStream zis = raw != null ? new ZipInputStream(new BufferedInputStream(raw)) : null) {
            if (zis == null) throw new IOException("Cannot open ZIP");
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                String safePath = sanitizeZipPath(entry.getName());
                if (safePath == null) {
                    zis.closeEntry();
                    continue;
                }
                if (entry.isDirectory()) {
                    ensureSafDirs(context, destTreeUri, safePath, dirCache);
                } else {
                    int slash = safePath.lastIndexOf('/');
                    String parentRel = slash >= 0 ? safePath.substring(0, slash) : "";
                    String fileName = slash >= 0 ? safePath.substring(slash + 1) : safePath;
                    String parentDocId = ensureSafDirs(context, destTreeUri, parentRel, dirCache);
                    Uri parentUri = DocumentsContract.buildDocumentUriUsingTree(destTreeUri, parentDocId);
                    Uri outUri = SafFileHelper.createFile(context, parentUri, guessMime(fileName), fileName);
                    if (outUri != null) {
                        if (listener != null) listener.onProgress(fileName, count + 1, 0);
                        try (OutputStream out = cr.openOutputStream(outUri)) {
                            if (out != null) {
                                int read;
                                while ((read = zis.read(buf)) != -1) {
                                    if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                                    out.write(buf, 0, read);
                                }
                                count++;
                            }
                        }
                    }
                }
                zis.closeEntry();
            }
        }
        return count;
    }

    private static String sanitizeZipPath(String raw) {
        if (raw == null) return null;
        String cleaned = raw.replace('\\', '/').trim();
        while (cleaned.startsWith("/")) cleaned = cleaned.substring(1);
        while (cleaned.endsWith("/")) cleaned = cleaned.substring(0, cleaned.length() - 1);
        if (cleaned.isEmpty() || cleaned.contains("..") || cleaned.contains("//")) return null;
        return cleaned;
    }

    private static String ensureSafDirs(
            Context context,
            Uri treeUri,
            String relativePath,
            Map<String, String> cache) throws IOException {
        if (relativePath == null || relativePath.isEmpty()) return cache.get("");
        if (cache.containsKey(relativePath)) return cache.get(relativePath);
        String[] parts = relativePath.split("/");
        String currentPath = "";
        String parentDocId = cache.get("");
        for (String part : parts) {
            if (part.isEmpty()) continue;
            currentPath = currentPath.isEmpty() ? part : currentPath + "/" + part;
            if (cache.containsKey(currentPath)) {
                parentDocId = cache.get(currentPath);
                continue;
            }
            String existing = findChildDir(context, treeUri, parentDocId, part);
            if (existing != null) {
                parentDocId = existing;
            } else {
                Uri parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId);
                Uri created = SafFileHelper.createDirectory(context, parentUri, part);
                if (created == null) throw new IOException("Could not create directory: " + part);
                parentDocId = DocumentsContract.getDocumentId(created);
            }
            cache.put(currentPath, parentDocId);
        }
        return parentDocId;
    }

    private static String findChildDir(Context context, Uri treeUri, String parentDocId, String name) {
        List<SafFileHelper.DocEntry> children =
                SafFileHelper.listChildren(context, treeUri, parentDocId, false, "", 500, null);
        for (SafFileHelper.DocEntry entry : children) {
            if (entry.isDirectory && entry.name.equalsIgnoreCase(name)) {
                return entry.documentId;
            }
        }
        return null;
    }

    /** Analyze a SAF folder: category totals, largest files, and optional SHA-256 duplicate groups. */
    public static AnalysisReport analyzeFolder(
            Context context,
            Uri treeUri,
            String rootDocId,
            boolean detectDuplicates,
            ProgressListener listener,
            AtomicBoolean cancelled) {
        List<SafFileHelper.DocEntry> all = SafFileHelper.listChildren(
                context, treeUri, rootDocId, true, "", 1500, cancelled);

        int fileCount = 0;
        int dirCount = 0;
        long totalBytes = 0L;
        Map<SafFileHelper.Category, Long> catBytes = new HashMap<>();
        Map<SafFileHelper.Category, Integer> catCount = new HashMap<>();
        for (SafFileHelper.Category c : SafFileHelper.Category.values()) {
            catBytes.put(c, 0L);
            catCount.put(c, 0);
        }

        List<SafFileHelper.DocEntry> files = new ArrayList<>();
        Map<Long, List<SafFileHelper.DocEntry>> bySize = new HashMap<>();
        for (SafFileHelper.DocEntry e : all) {
            if (e.isDirectory) {
                dirCount++;
            } else {
                fileCount++;
                totalBytes += e.size;
                catBytes.put(e.category, catBytes.get(e.category) + e.size);
                catCount.put(e.category, catCount.get(e.category) + 1);
                files.add(e);
                if (e.size > 0L) {
                    bySize.computeIfAbsent(e.size, k -> new ArrayList<>()).add(e);
                }
            }
        }

        files.sort((a, b) -> Long.compare(b.size, a.size));
        List<SafFileHelper.DocEntry> largest = files.size() > 12 ? new ArrayList<>(files.subList(0, 12)) : files;

        List<List<SafFileHelper.DocEntry>> dupGroups = new ArrayList<>();
        if (detectDuplicates) {
            List<SafFileHelper.DocEntry> candidates = new ArrayList<>();
            for (List<SafFileHelper.DocEntry> bucket : bySize.values()) {
                if (bucket.size() > 1) candidates.addAll(bucket);
            }
            Map<String, List<SafFileHelper.DocEntry>> byHash = new HashMap<>();
            int idx = 0;
            for (SafFileHelper.DocEntry c : candidates) {
                if (cancelled != null && cancelled.get()) break;
                idx++;
                if (listener != null) listener.onProgress(c.name, idx, candidates.size());
                try {
                    String hash = computeSha256(context, c.uri, cancelled);
                    byHash.computeIfAbsent(hash, k -> new ArrayList<>()).add(c);
                } catch (IOException ignored) {
                }
            }
            for (List<SafFileHelper.DocEntry> group : byHash.values()) {
                if (group.size() > 1) {
                    group.sort(Comparator.comparing(a -> a.relativePath));
                    dupGroups.add(group);
                }
            }
        }

        return new AnalysisReport(fileCount, dirCount, totalBytes, catBytes, catCount, largest, dupGroups);
    }

    /** Export folder listing as CSV or plain TXT into destination SAF URI. */
    public static void writeManifest(
            Context context,
            List<SafFileHelper.DocEntry> entries,
            Uri destUri,
            boolean csv) throws IOException {
        StringBuilder sb = new StringBuilder();
        if (csv) {
            sb.append("Name,Path,Type,SizeBytes,LastModified\n");
            for (SafFileHelper.DocEntry e : entries) {
                sb.append(csvCell(e.name)).append(',')
                        .append(csvCell(e.relativePath)).append(',')
                        .append(csvCell(e.isDirectory ? "folder" : e.extension)).append(',')
                        .append(e.size).append(',')
                        .append(e.lastModified).append('\n');
            }
        } else {
            for (SafFileHelper.DocEntry e : entries) {
                sb.append(e.isDirectory ? "[DIR] " : "[FILE] ")
                        .append(e.relativePath.isEmpty() ? e.name : e.relativePath)
                        .append("  (").append(e.isDirectory ? "—" : SafFileHelper.formatBytes(e.size)).append(")\n");
            }
        }
        try (OutputStream out = context.getContentResolver().openOutputStream(destUri)) {
            if (out == null) throw new IOException("Cannot write manifest");
            out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            out.flush();
        }
    }

    /** Convert one or more selected images to a single multi-page PDF via native PdfDocument. */
    public static int convertImagesToPdf(
            Context context,
            List<Uri> imageUris,
            Uri destPdfUri,
            ProgressListener listener,
            AtomicBoolean cancelled) throws IOException {
        PdfDocument doc = new PdfDocument();
        int pages = 0;
        try {
            for (int i = 0; i < imageUris.size(); i++) {
                if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                Uri uri = imageUris.get(i);
                if (listener != null) {
                    listener.onProgress(SafFileHelper.queryDisplayName(context, uri), i + 1, imageUris.size());
                }
                Bitmap bmp = decodeScaledBitmap(context, uri, 1600);
                if (bmp == null) continue;
                int pageW = 595; // A4 portrait points (72 dpi)
                int pageH = 842;
                if (bmp.getWidth() > bmp.getHeight()) {
                    pageW = 842;
                    pageH = 595;
                }
                PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(pageW, pageH, pages + 1).create();
                PdfDocument.Page page = doc.startPage(info);
                Canvas canvas = page.getCanvas();
                canvas.drawColor(Color.WHITE);
                float scale = Math.min((pageW - 36f) / bmp.getWidth(), (pageH - 36f) / bmp.getHeight());
                float drawW = bmp.getWidth() * scale;
                float drawH = bmp.getHeight() * scale;
                float left = (pageW - drawW) / 2f;
                float top = (pageH - drawH) / 2f;
                Bitmap scaled = Bitmap.createScaledBitmap(bmp, Math.max(1, Math.round(drawW)),
                        Math.max(1, Math.round(drawH)), true);
                canvas.drawBitmap(scaled, left, top, null);
                if (scaled != bmp) scaled.recycle();
                bmp.recycle();
                doc.finishPage(page);
                pages++;
            }
            if (pages == 0) throw new IOException("No valid images selected");
            try (OutputStream out = context.getContentResolver().openOutputStream(destPdfUri)) {
                if (out == null) throw new IOException("Cannot write PDF");
                doc.writeTo(out);
            }
        } finally {
            doc.close();
        }
        return pages;
    }

    private static Bitmap decodeScaledBitmap(Context context, Uri uri, int maxDim) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = context.getContentResolver().openInputStream(uri)) {
                if (in == null) return null;
                BitmapFactory.decodeStream(in, null, bounds);
            }
            int sample = 1;
            int max = Math.max(bounds.outWidth, bounds.outHeight);
            while (max / sample > maxDim) sample *= 2;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            try (InputStream in = context.getContentResolver().openInputStream(uri)) {
                if (in == null) return null;
                return BitmapFactory.decodeStream(in, null, opts);
            }
        } catch (Exception e) {
            return null;
        }
    }

    private static String csvCell(String s) {
        if (s == null) return "\"\"";
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }

    private static String guessMime(String name) {
        String ext = SafFileHelper.getExtension(name);
        switch (ext) {
            case "jpg": case "jpeg": return "image/jpeg";
            case "png": return "image/png";
            case "webp": return "image/webp";
            case "pdf": return "application/pdf";
            case "txt": case "md": case "log": return "text/plain";
            case "json": return "application/json";
            case "xml": return "application/xml";
            case "csv": return "text/csv";
            case "zip": return "application/zip";
            case "mp3": return "audio/mpeg";
            case "mp4": return "video/mp4";
            default: return "application/octet-stream";
        }
    }
}
