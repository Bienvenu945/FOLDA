package com.folda.launcher;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import android.provider.DocumentsContract;

import com.github.junrar.Archive;
import com.github.junrar.rarfile.FileHeader;

import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry;
import org.apache.commons.compress.archivers.sevenz.SevenZFile;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Multi-format archive engine for FOLDA:
 * - ZIP (delegates to FoldaToolsEngine)
 * - 7z (org.apache.commons:commons-compress + org.tukaani:xz)
 * - RAR4 (com.github.junrar:junrar)
 * - TAR / TAR.GZ / TGZ (commons-compress)
 * Every extraction is strictly Zip-Slip protected and cleans up temporary cache files.
 */
public final class FoldaArchiveEngine {
    public static final class ArchiveItem {
        public final String name;
        public final long size;
        public final long compressedSize;
        public final boolean isDirectory;

        ArchiveItem(String name, long size, long compressedSize, boolean isDirectory) {
            this.name = name;
            this.size = Math.max(0L, size);
            this.compressedSize = Math.max(0L, compressedSize);
            this.isDirectory = isDirectory;
        }
    }

    private FoldaArchiveEngine() {}

    public static List<ArchiveItem> inspect(
            Context context,
            Uri uri,
            AtomicBoolean cancelled) throws Exception {
        String name = SafFileHelper.queryDisplayName(context, uri).toLowerCase(Locale.ROOT);
        if (name.endsWith(".7z")) {
            return inspect7z(context, uri, cancelled);
        }
        if (name.endsWith(".rar")) {
            return inspectRar(context, uri, cancelled);
        }
        if (name.endsWith(".tar") || name.endsWith(".tar.gz") || name.endsWith(".tgz")) {
            return inspectTar(context, uri, name.endsWith(".gz") || name.endsWith(".tgz"), cancelled);
        }
        // Default: ZIP
        List<FoldaToolsEngine.ZipItem> zipItems = FoldaToolsEngine.inspectZip(context, uri, cancelled);
        List<ArchiveItem> out = new ArrayList<>(zipItems.size());
        for (FoldaToolsEngine.ZipItem z : zipItems) {
            out.add(new ArchiveItem(z.name, z.size, z.compressedSize, z.isDirectory));
        }
        return out;
    }

    public static int extract(
            Context context,
            Uri uri,
            Uri destTreeUri,
            String destRootDocId,
            FoldaToolsEngine.ProgressListener listener,
            AtomicBoolean cancelled) throws Exception {
        String name = SafFileHelper.queryDisplayName(context, uri).toLowerCase(Locale.ROOT);
        if (name.endsWith(".7z")) {
            return extract7z(context, uri, destTreeUri, destRootDocId, listener, cancelled);
        }
        if (name.endsWith(".rar")) {
            return extractRar(context, uri, destTreeUri, destRootDocId, listener, cancelled);
        }
        if (name.endsWith(".tar") || name.endsWith(".tar.gz") || name.endsWith(".tgz")) {
            return extractTar(context, uri, destTreeUri, destRootDocId,
                    name.endsWith(".gz") || name.endsWith(".tgz"), listener, cancelled);
        }
        return FoldaToolsEngine.extractZip(context, uri, destTreeUri, destRootDocId, listener, cancelled);
    }

    private static List<ArchiveItem> inspect7z(Context context, Uri uri, AtomicBoolean cancelled) throws Exception {
        File tmp = copyToTemp(context, uri, ".7z", cancelled);
        List<ArchiveItem> out = new ArrayList<>();
        try (SevenZFile sevenZ = SevenZFile.builder().setFile(tmp).get()) {
            SevenZArchiveEntry entry;
            while ((entry = sevenZ.getNextEntry()) != null && out.size() < 500) {
                if (cancelled != null && cancelled.get()) break;
                out.add(new ArchiveItem(entry.getName(), entry.getSize(), 0L, entry.isDirectory()));
            }
        } finally {
            tmp.delete();
        }
        return out;
    }

    private static int extract7z(
            Context context,
            Uri uri,
            Uri destTreeUri,
            String destRootDocId,
            FoldaToolsEngine.ProgressListener listener,
            AtomicBoolean cancelled) throws Exception {
        File tmp = copyToTemp(context, uri, ".7z", cancelled);
        Map<String, String> cache = new HashMap<>();
        cache.put("", destRootDocId);
        int count = 0;
        byte[] buf = new byte[16 * 1024];
        try (SevenZFile sevenZ = SevenZFile.builder().setFile(tmp).get()) {
            SevenZArchiveEntry entry;
            while ((entry = sevenZ.getNextEntry()) != null) {
                if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                String safePath = sanitizePath(entry.getName());
                if (safePath == null) continue;
                if (entry.isDirectory()) {
                    ensureDirs(context, destTreeUri, safePath, cache);
                } else {
                    Uri outUri = createTargetFile(context, destTreeUri, safePath, cache);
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

    private static List<ArchiveItem> inspectRar(Context context, Uri uri, AtomicBoolean cancelled) throws Exception {
        File tmp = copyToTemp(context, uri, ".rar", cancelled);
        List<ArchiveItem> out = new ArrayList<>();
        try (Archive archive = new Archive(tmp)) {
            for (FileHeader h : archive.getFileHeaders()) {
                if ((cancelled != null && cancelled.get()) || out.size() >= 500) break;
                out.add(new ArchiveItem(h.getFileName(), h.getFullUnpackSize(), h.getFullPackSize(), h.isDirectory()));
            }
        } finally {
            tmp.delete();
        }
        return out;
    }

    private static int extractRar(
            Context context,
            Uri uri,
            Uri destTreeUri,
            String destRootDocId,
            FoldaToolsEngine.ProgressListener listener,
            AtomicBoolean cancelled) throws Exception {
        File tmp = copyToTemp(context, uri, ".rar", cancelled);
        Map<String, String> cache = new HashMap<>();
        cache.put("", destRootDocId);
        int count = 0;
        try (Archive archive = new Archive(tmp)) {
            for (FileHeader h : archive.getFileHeaders()) {
                if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                String safePath = sanitizePath(h.getFileName());
                if (safePath == null) continue;
                if (h.isDirectory()) {
                    ensureDirs(context, destTreeUri, safePath, cache);
                } else {
                    Uri outUri = createTargetFile(context, destTreeUri, safePath, cache);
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

    private static List<ArchiveItem> inspectTar(
            Context context, Uri uri, boolean gzip, AtomicBoolean cancelled) throws Exception {
        List<ArchiveItem> out = new ArrayList<>();
        try (InputStream raw = context.getContentResolver().openInputStream(uri);
             InputStream buffered = raw != null ? new BufferedInputStream(raw) : null;
             InputStream decomp = buffered != null && gzip ? new GzipCompressorInputStream(buffered) : buffered;
             TarArchiveInputStream tar = decomp != null ? new TarArchiveInputStream(decomp) : null) {
            if (tar == null) throw new IOException("Cannot open TAR archive");
            TarArchiveEntry entry;
            while ((entry = tar.getNextEntry()) != null && out.size() < 500) {
                if (cancelled != null && cancelled.get()) break;
                out.add(new ArchiveItem(entry.getName(), entry.getSize(), 0L, entry.isDirectory()));
            }
        }
        return out;
    }

    private static int extractTar(
            Context context,
            Uri uri,
            Uri destTreeUri,
            String destRootDocId,
            boolean gzip,
            FoldaToolsEngine.ProgressListener listener,
            AtomicBoolean cancelled) throws Exception {
        Map<String, String> cache = new HashMap<>();
        cache.put("", destRootDocId);
        int count = 0;
        byte[] buf = new byte[16 * 1024];
        try (InputStream raw = context.getContentResolver().openInputStream(uri);
             InputStream buffered = raw != null ? new BufferedInputStream(raw) : null;
             InputStream decomp = buffered != null && gzip ? new GzipCompressorInputStream(buffered) : buffered;
             TarArchiveInputStream tar = decomp != null ? new TarArchiveInputStream(decomp) : null) {
            if (tar == null) throw new IOException("Cannot open TAR archive");
            TarArchiveEntry entry;
            while ((entry = tar.getNextEntry()) != null) {
                if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
                String safePath = sanitizePath(entry.getName());
                if (safePath == null) continue;
                if (entry.isDirectory()) {
                    ensureDirs(context, destTreeUri, safePath, cache);
                } else {
                    Uri outUri = createTargetFile(context, destTreeUri, safePath, cache);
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

    private static File copyToTemp(Context context, Uri uri, String ext, AtomicBoolean cancelled) throws IOException {
        File tmp = File.createTempFile("folda_arc_", ext, context.getCacheDir());
        ContentResolver cr = context.getContentResolver();
        try (InputStream in = cr.openInputStream(uri);
             FileOutputStream fos = new FileOutputStream(tmp)) {
            if (in == null) throw new IOException("Stream unavailable");
            SafFileHelper.copyStream(in, fos, cancelled);
        } catch (IOException e) {
            tmp.delete();
            throw e;
        }
        return tmp;
    }

    private static String sanitizePath(String raw) {
        if (raw == null) return null;
        String cleaned = raw.replace('\\', '/').trim();
        while (cleaned.startsWith("/")) cleaned = cleaned.substring(1);
        while (cleaned.endsWith("/")) cleaned = cleaned.substring(0, cleaned.length() - 1);
        if (cleaned.isEmpty() || cleaned.contains("..") || cleaned.contains("//")) return null;
        return cleaned;
    }

    private static Uri createTargetFile(
            Context context, Uri treeUri, String safePath, Map<String, String> cache) throws IOException {
        int slash = safePath.lastIndexOf('/');
        String parentRel = slash >= 0 ? safePath.substring(0, slash) : "";
        String fileName = slash >= 0 ? safePath.substring(slash + 1) : safePath;
        String parentDocId = ensureDirs(context, treeUri, parentRel, cache);
        Uri parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId);
        return SafFileHelper.createFile(context, parentUri, "application/octet-stream", fileName);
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
            for (SafFileHelper.DocEntry e : SafFileHelper.listChildren(context, treeUri, parentDocId, false, "", 500, null)) {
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
