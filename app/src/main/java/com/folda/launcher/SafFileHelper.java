package com.folda.launcher;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.UriPermission;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.text.format.DateFormat;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Real Storage Access Framework (SAF) & ContentResolver file engine.
 * Zero broad storage permissions, zero fabricated filesystem paths.
 */
public final class SafFileHelper {
    public enum Category {
        ALL, IMAGES, DOCUMENTS, MEDIA, CODE, ARCHIVES, OTHER
    }

    public static final class DocEntry {
        public final Uri uri;
        public final String documentId;
        public final String name;
        public final String mimeType;
        public final long size;
        public final long lastModified;
        public final int flags;
        public final boolean isDirectory;
        public final String extension;
        public final Category category;
        public final String relativePath;

        public DocEntry(
                Uri uri,
                String documentId,
                String name,
                String mimeType,
                long size,
                long lastModified,
                int flags,
                String relativePath) {
            this.uri = uri;
            this.documentId = documentId == null ? "" : documentId;
            this.name = name == null ? "" : name;
            this.mimeType = mimeType == null ? "" : mimeType;
            this.size = Math.max(0L, size);
            this.lastModified = Math.max(0L, lastModified);
            this.flags = flags;
            this.isDirectory = DocumentsContract.Document.MIME_TYPE_DIR.equals(this.mimeType);
            this.extension = this.isDirectory ? "" : getExtension(this.name);
            this.category = this.isDirectory ? Category.OTHER : categorize(this.extension, this.mimeType);
            this.relativePath = relativePath == null ? "" : relativePath;
        }

        public boolean canDelete() {
            return (flags & DocumentsContract.Document.FLAG_SUPPORTS_DELETE) != 0;
        }

        public boolean canRename() {
            return (flags & DocumentsContract.Document.FLAG_SUPPORTS_RENAME) != 0;
        }

        public boolean canWrite() {
            return (flags & DocumentsContract.Document.FLAG_SUPPORTS_WRITE) != 0;
        }

        public boolean canCreateDir() {
            return isDirectory && (flags & DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE) != 0;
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

    private SafFileHelper() {}

    public static void takePersistablePermission(Context context, Uri uri, Intent dataIntent) {
        if (uri == null || dataIntent == null) return;
        int flags = dataIntent.getFlags()
                & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        if (flags == 0) flags = Intent.FLAG_GRANT_READ_URI_PERMISSION;
        try {
            context.getContentResolver().takePersistableUriPermission(uri, flags);
        } catch (SecurityException ignored) {
        }
    }

    public static List<UriPermission> getPersistedTreePermissions(Context context) {
        List<UriPermission> out = new ArrayList<>();
        for (UriPermission perm : context.getContentResolver().getPersistedUriPermissions()) {
            if (perm.isReadPermission() && DocumentsContract.isTreeUri(perm.getUri())) {
                out.add(perm);
            }
        }
        return out;
    }

    public static String queryDisplayName(Context context, Uri uri) {
        if (uri == null) return "";
        String[] cols = {DocumentsContract.Document.COLUMN_DISPLAY_NAME};
        try (Cursor cursor = context.getContentResolver().query(uri, cols, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) {
                return cursor.getString(0);
            }
        } catch (Exception ignored) {
        }
        String docId = null;
        try {
            docId = DocumentsContract.isTreeUri(uri)
                    ? DocumentsContract.getTreeDocumentId(uri)
                    : DocumentsContract.getDocumentId(uri);
        } catch (Exception ignored) {
        }
        if (docId != null && !docId.isEmpty()) {
            int colon = docId.indexOf(':');
            String tail = colon >= 0 ? docId.substring(colon + 1) : docId;
            int slash = tail.lastIndexOf('/');
            String name = slash >= 0 ? tail.substring(slash + 1) : tail;
            if (!name.isEmpty()) return name;
            return colon >= 0 ? docId.substring(0, colon) : docId;
        }
        return uri.getLastPathSegment() == null ? "Folder" : uri.getLastPathSegment();
    }

    public static DocEntry querySingleDocument(Context context, Uri uri) {
        if (uri == null) return null;
        try (Cursor c = context.getContentResolver().query(uri, PROJECTION, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                return new DocEntry(
                        uri,
                        c.isNull(0) ? "" : c.getString(0),
                        c.isNull(1) ? queryDisplayName(context, uri) : c.getString(1),
                        c.isNull(2) ? "" : c.getString(2),
                        c.isNull(3) ? 0L : c.getLong(3),
                        c.isNull(4) ? 0L : c.getLong(4),
                        c.isNull(5) ? 0 : c.getInt(5),
                        "");
            }
        } catch (Exception ignored) {
        }
        String mime = context.getContentResolver().getType(uri);
        return new DocEntry(uri, "", queryDisplayName(context, uri), mime == null ? "" : mime, 0L, 0L, 0, "");
    }

    public static List<DocEntry> listChildren(
            Context context,
            Uri treeUri,
            String parentDocId,
            boolean recursive,
            String relativePrefix,
            int maxItems,
            AtomicBoolean cancelled) {
        List<DocEntry> out = new ArrayList<>();
        listChildrenInternal(context.getContentResolver(), treeUri, parentDocId,
                recursive, relativePrefix, maxItems, 0, cancelled, out);
        return out;
    }

    private static void listChildrenInternal(
            ContentResolver cr,
            Uri treeUri,
            String parentDocId,
            boolean recursive,
            String prefix,
            int maxItems,
            int depth,
            AtomicBoolean cancelled,
            List<DocEntry> out) {
        if ((cancelled != null && cancelled.get()) || out.size() >= maxItems || depth > 8) {
            return;
        }
        Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId);
        List<DocEntry> subDirs = new ArrayList<>();
        try (Cursor c = cr.query(childrenUri, PROJECTION, null, null, null)) {
            if (c == null) return;
            while (c.moveToNext()) {
                if ((cancelled != null && cancelled.get()) || out.size() >= maxItems) return;
                String docId = c.isNull(0) ? "" : c.getString(0);
                String name = c.isNull(1) ? "" : c.getString(1);
                String mime = c.isNull(2) ? "" : c.getString(2);
                long size = c.isNull(3) ? 0L : c.getLong(3);
                long modified = c.isNull(4) ? 0L : c.getLong(4);
                int flags = c.isNull(5) ? 0 : c.getInt(5);
                Uri docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId);
                String rel = prefix.isEmpty() ? name : (prefix + "/" + name);
                DocEntry entry = new DocEntry(docUri, docId, name, mime, size, modified, flags, rel);
                out.add(entry);
                if (recursive && entry.isDirectory) {
                    subDirs.add(entry);
                }
            }
        } catch (Exception ignored) {
        }
        if (recursive) {
            for (DocEntry dir : subDirs) {
                if ((cancelled != null && cancelled.get()) || out.size() >= maxItems) return;
                listChildrenInternal(cr, treeUri, dir.documentId, true, dir.relativePath,
                        maxItems, depth + 1, cancelled, out);
            }
        }
    }

    public static Uri createDirectory(Context context, Uri parentDocUri, String name) throws IOException {
        try {
            return DocumentsContract.createDocument(
                    context.getContentResolver(),
                    parentDocUri,
                    DocumentsContract.Document.MIME_TYPE_DIR,
                    name);
        } catch (Exception e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    public static Uri createFile(Context context, Uri parentDocUri, String mimeType, String name) throws IOException {
        try {
            return DocumentsContract.createDocument(
                    context.getContentResolver(),
                    parentDocUri,
                    mimeType == null || mimeType.isEmpty() ? "application/octet-stream" : mimeType,
                    name);
        } catch (Exception e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    public static Uri renameDocument(Context context, Uri docUri, String newName) throws IOException {
        try {
            return DocumentsContract.renameDocument(context.getContentResolver(), docUri, newName);
        } catch (Exception e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    public static boolean deleteDocument(Context context, Uri docUri) {
        try {
            return DocumentsContract.deleteDocument(context.getContentResolver(), docUri);
        } catch (Exception e) {
            return false;
        }
    }

    public static void copyStream(InputStream in, OutputStream out, AtomicBoolean cancelled) throws IOException {
        byte[] buffer = new byte[16 * 1024];
        int read;
        while ((read = in.read(buffer)) != -1) {
            if (cancelled != null && cancelled.get()) {
                throw new IOException("Cancelled");
            }
            out.write(buffer, 0, read);
        }
        out.flush();
    }

    public static Uri copyDocumentToDir(
            Context context,
            DocEntry source,
            Uri destDirDocUri,
            AtomicBoolean cancelled) throws IOException {
        if (source.isDirectory) {
            throw new IOException("Directory copy not supported directly");
        }
        Uri target = createFile(context, destDirDocUri, source.mimeType, source.name);
        if (target == null) {
            throw new IOException("Could not create destination document");
        }
        ContentResolver cr = context.getContentResolver();
        try (InputStream in = cr.openInputStream(source.uri);
             OutputStream out = cr.openOutputStream(target)) {
            if (in == null || out == null) {
                throw new IOException("Stream unavailable");
            }
            copyStream(in, out, cancelled);
        } catch (IOException e) {
            deleteDocument(context, target);
            throw e;
        }
        return target;
    }

    public static String getExtension(String name) {
        if (name == null) return "";
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || dot >= name.length() - 1) return "";
        return name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    public static Category categorize(String ext, String mime) {
        String e = ext == null ? "" : ext.toLowerCase(Locale.ROOT);
        String m = mime == null ? "" : mime.toLowerCase(Locale.ROOT);

        if (m.startsWith("image/") || e.matches("jpg|jpeg|png|webp|gif|bmp|heic|heif|svg|ico|avif")) {
            return Category.IMAGES;
        }
        if (m.startsWith("audio/") || m.startsWith("video/")
                || e.matches("mp3|wav|flac|aac|ogg|m4a|opus|mp4|mkv|avi|mov|webm|3gp")) {
            return Category.MEDIA;
        }
        if (e.matches("zip|rar|7z|tar|gz|bz2|xz|tgz|apk|jar")
                || m.contains("zip") || m.contains("compressed") || m.contains("archive")) {
            return Category.ARCHIVES;
        }
        if (e.matches("java|kt|kts|xml|json|js|ts|jsx|tsx|py|c|cpp|h|hpp|cs|go|rs|php|rb|sh|yaml|yml|toml|ini|gradle|sql|html|css|scss")) {
            return Category.CODE;
        }
        if (e.matches("pdf|txt|md|doc|docx|xls|xlsx|ppt|pptx|csv|rtf|odt|ods|odp|epub")
                || m.equals("application/pdf") || m.startsWith("text/")) {
            return Category.DOCUMENTS;
        }
        return Category.OTHER;
    }

    public static boolean isTextEditable(DocEntry entry) {
        if (entry == null || entry.isDirectory) return false;
        if (entry.category == Category.CODE) return true;
        if (entry.mimeType.startsWith("text/")) return true;
        return entry.extension.matches("txt|md|json|xml|csv|log|cfg|conf|properties|yml|yaml|html|css|js|ts|java|kt|py|sh|sql");
    }

    public static boolean isPdf(DocEntry entry) {
        return entry != null && !entry.isDirectory
                && ("application/pdf".equalsIgnoreCase(entry.mimeType) || "pdf".equals(entry.extension));
    }

    public static boolean isZip(DocEntry entry) {
        return entry != null && !entry.isDirectory
                && ("zip".equals(entry.extension)
                || "application/zip".equalsIgnoreCase(entry.mimeType)
                || "application/x-zip-compressed".equalsIgnoreCase(entry.mimeType));
    }

    public static String formatBytes(long bytes) {
        if (bytes < 0) return "—";
        if (bytes < 1024) return bytes + " B";
        DecimalFormat df = new DecimalFormat("#.#");
        double kb = bytes / 1024.0;
        if (kb < 1024) return df.format(kb) + " KB";
        double mb = kb / 1024.0;
        if (mb < 1024) return df.format(mb) + " MB";
        double gb = mb / 1024.0;
        return df.format(gb) + " GB";
    }

    public static String formatDate(Context context, long timestampMs) {
        if (timestampMs <= 0) return "—";
        Calendar now = Calendar.getInstance();
        Calendar then = Calendar.getInstance();
        then.setTimeInMillis(timestampMs);
        if (now.get(Calendar.YEAR) == then.get(Calendar.YEAR)
                && now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)) {
            return DateFormat.getTimeFormat(context).format(new Date(timestampMs));
        }
        return DateFormat.getMediumDateFormat(context).format(new Date(timestampMs));
    }

    public static String sanitizeFileName(String raw) {
        if (raw == null) return null;
        String cleaned = raw.trim().replace('/', '_').replace('\\', '_');
        if (cleaned.isEmpty() || ".".equals(cleaned) || "..".equals(cleaned)) {
            return null;
        }
        return cleaned;
    }

    public static void shareUri(Context context, Uri uri, String mimeType, String chooserTitle) {
        if (uri == null) return;
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType(mimeType == null || mimeType.isEmpty() ? "*/*" : mimeType);
        intent.putExtra(Intent.EXTRA_STREAM, uri);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            context.startActivity(Intent.createChooser(intent, chooserTitle));
        } catch (Exception ignored) {
        }
    }

    public static void openWithSystem(Context context, Uri uri, String mimeType, String chooserTitle) {
        if (uri == null) return;
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, mimeType == null || mimeType.isEmpty() ? "*/*" : mimeType);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            context.startActivity(Intent.createChooser(intent, chooserTitle));
        } catch (Exception ignored) {
        }
    }
}
