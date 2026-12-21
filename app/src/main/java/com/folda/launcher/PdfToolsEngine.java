package com.folda.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.pdf.PdfDocument;
import android.net.Uri;

import com.tom_roush.pdfbox.android.PDFBoxResourceLoader;
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.pdmodel.PDDocumentInformation;
import com.tom_roush.pdfbox.pdmodel.PDPage;
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle;
import com.tom_roush.pdfbox.text.PDFTextStripper;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Vector-preserving PDF engine powered by PDFBox-Android & native PdfDocument:
 * - Page slot editing (reorder, duplicate, delete, persistent 90° vector rotation)
 * - Range extraction / split ("1-3, 5, 8-10")
 * - Ordered multi-PDF vector merge
 * - Full-text search & TXT extraction via PDFTextStripper
 * - Metadata inspection & privacy stripping
 * - Calibrated Images -> PDF conversion (A4 / Letter / Fit-to-Image, margins, orientation)
 */
public final class PdfToolsEngine {
    public enum ImagePageSize {
        A4, LETTER, FIT_IMAGE
    }

    public enum ImageOrientation {
        AUTO, PORTRAIT, LANDSCAPE
    }

    public static final class PageSlot {
        public final int sourceIndex; // 0-based page index in original PDF
        public int addedRotation;     // 0, 90, 180, 270

        public PageSlot(int sourceIndex, int addedRotation) {
            this.sourceIndex = sourceIndex;
            this.addedRotation = ((addedRotation % 360) + 360) % 360;
        }
    }

    public static final class SearchHit {
        public final int pageOneBased;
        public final String snippet;

        SearchHit(int pageOneBased, String snippet) {
            this.pageOneBased = pageOneBased;
            this.snippet = snippet;
        }
    }

    public static final class PdfMetadata {
        public final String title;
        public final String author;
        public final String subject;
        public final String creator;
        public final String producer;
        public final String pdfVersion;
        public final int pageCount;
        public final String pageDimensions;

        PdfMetadata(String title, String author, String subject, String creator,
                    String producer, String pdfVersion, int pageCount, String pageDimensions) {
            this.title = title;
            this.author = author;
            this.subject = subject;
            this.creator = creator;
            this.producer = producer;
            this.pdfVersion = pdfVersion;
            this.pageCount = pageCount;
            this.pageDimensions = pageDimensions;
        }
    }

    private static volatile boolean initialized = false;

    private PdfToolsEngine() {}

    public static void ensureInit(Context context) {
        if (!initialized) {
            synchronized (PdfToolsEngine.class) {
                if (!initialized) {
                    PDFBoxResourceLoader.init(context.getApplicationContext());
                    initialized = true;
                }
            }
        }
    }

    /** Rewrite PDF preserving full vector fidelity with custom PageSlot order and persistent rotation. */
    public static void saveEditedPdf(
            Context context,
            Uri sourcePdfUri,
            List<PageSlot> slots,
            Uri destPdfUri) throws IOException {
        ensureInit(context);
        if (slots == null || slots.isEmpty()) {
            throw new IOException("PDF would be empty");
        }
        try (InputStream in = context.getContentResolver().openInputStream(sourcePdfUri);
             PDDocument source = in != null ? PDDocument.load(in) : null;
             PDDocument outDoc = new PDDocument()) {
            if (source == null) throw new IOException("Cannot read source PDF");
            int total = source.getNumberOfPages();
            for (PageSlot slot : slots) {
                if (slot != null && slot.sourceIndex >= 0 && slot.sourceIndex < total) {
                    PDPage imported = outDoc.importPage(source.getPage(slot.sourceIndex));
                    if (slot.addedRotation != 0) {
                        int base = imported.getRotation();
                        imported.setRotation((base + slot.addedRotation + 360) % 360);
                    }
                }
            }
            if (outDoc.getNumberOfPages() == 0) {
                throw new IOException("No valid pages selected");
            }
            try (OutputStream out = context.getContentResolver().openOutputStream(destPdfUri)) {
                if (out == null) throw new IOException("Cannot write destination PDF");
                outDoc.save(out);
            }
        }
    }

    /** Parse 1-based range expression like "1-3, 5, 8-10" into 0-based indices within [0, maxPages). */
    public static List<Integer> parsePageRange(String expr, int maxPages) {
        List<Integer> out = new ArrayList<>();
        if (expr == null || maxPages <= 0) return out;
        String[] parts = expr.split(",");
        for (String raw : parts) {
            String part = raw.trim();
            if (part.isEmpty()) continue;
            int dash = part.indexOf('-');
            try {
                if (dash > 0) {
                    int start = Integer.parseInt(part.substring(0, dash).trim());
                    int end = Integer.parseInt(part.substring(dash + 1).trim());
                    int step = start <= end ? 1 : -1;
                    for (int p = start; step > 0 ? p <= end : p >= end; p += step) {
                        if (p >= 1 && p <= maxPages) out.add(p - 1);
                    }
                } else {
                    int single = Integer.parseInt(part);
                    if (single >= 1 && single <= maxPages) out.add(single - 1);
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return out;
    }

    /** Extract selected PageSlots into a new vector PDF. */
    public static void extractSlots(
            Context context,
            Uri sourcePdfUri,
            List<PageSlot> selectedSlots,
            Uri destPdfUri) throws IOException {
        saveEditedPdf(context, sourcePdfUri, selectedSlots, destPdfUri);
    }

    /** Merge multiple SAF PDF URIs in exact list order into one vector PDF. */
    public static void mergePdfs(
            Context context,
            List<Uri> sourceUris,
            Uri destPdfUri) throws IOException {
        ensureInit(context);
        if (sourceUris == null || sourceUris.size() < 2) {
            throw new IOException("Select at least 2 PDF files");
        }
        PDFMergerUtility merger = new PDFMergerUtility();
        List<InputStream> streams = new ArrayList<>();
        try {
            for (Uri uri : sourceUris) {
                InputStream in = context.getContentResolver().openInputStream(uri);
                if (in != null) {
                    streams.add(in);
                    merger.addSource(in);
                }
            }
            if (streams.size() < 2) throw new IOException("Could not open PDF streams");
            try (OutputStream out = context.getContentResolver().openOutputStream(destPdfUri)) {
                if (out == null) throw new IOException("Cannot write merged PDF");
                merger.setDestinationStream(out);
                merger.mergeDocuments(null);
            }
        } finally {
            for (InputStream in : streams) {
                try { in.close(); } catch (Exception ignored) {}
            }
        }
    }

    /** Search text across all pages of a PDF using PDFTextStripper. */
    public static List<SearchHit> searchText(
            Context context,
            Uri sourcePdfUri,
            String query,
            FoldaToolsEngine.ProgressListener listener,
            AtomicBoolean cancelled) throws IOException {
        ensureInit(context);
        List<SearchHit> hits = new ArrayList<>();
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) return hits;

        try (InputStream in = context.getContentResolver().openInputStream(sourcePdfUri);
             PDDocument doc = in != null ? PDDocument.load(in) : null) {
            if (doc == null) throw new IOException("Cannot read PDF");
            PDFTextStripper stripper = new PDFTextStripper();
            int total = doc.getNumberOfPages();
            for (int p = 1; p <= total; p++) {
                if (cancelled != null && cancelled.get()) break;
                if (listener != null) listener.onProgress("Page " + p, p, total);
                stripper.setStartPage(p);
                stripper.setEndPage(p);
                String text = stripper.getText(doc);
                if (text == null || text.isEmpty()) continue;
                String lower = text.toLowerCase(Locale.ROOT);
                int idx = lower.indexOf(q);
                if (idx >= 0) {
                    int start = Math.max(0, idx - 36);
                    int end = Math.min(text.length(), idx + q.length() + 56);
                    String snippet = text.substring(start, end).replaceAll("\\s+", " ").trim();
                    if (start > 0) snippet = "…" + snippet;
                    if (end < text.length()) snippet = snippet + "…";
                    hits.add(new SearchHit(p, snippet));
                }
            }
        }
        return hits;
    }

    /** Extract full plain text of a PDF and write UTF-8 TXT to destination SAF URI. */
    public static int exportText(
            Context context,
            Uri sourcePdfUri,
            Uri destTxtUri,
            AtomicBoolean cancelled) throws IOException {
        ensureInit(context);
        try (InputStream in = context.getContentResolver().openInputStream(sourcePdfUri);
             PDDocument doc = in != null ? PDDocument.load(in) : null) {
            if (doc == null) throw new IOException("Cannot read PDF");
            if (cancelled != null && cancelled.get()) throw new IOException("Cancelled");
            PDFTextStripper stripper = new PDFTextStripper();
            String fullText = stripper.getText(doc);
            if (fullText == null) fullText = "";
            try (OutputStream out = context.getContentResolver().openOutputStream(destTxtUri)) {
                if (out == null) throw new IOException("Cannot write TXT");
                out.write(fullText.getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
            return doc.getNumberOfPages();
        }
    }

    /** Inspect internal PDF metadata & page size. */
    public static PdfMetadata readMetadata(Context context, Uri sourcePdfUri) throws IOException {
        ensureInit(context);
        try (InputStream in = context.getContentResolver().openInputStream(sourcePdfUri);
             PDDocument doc = in != null ? PDDocument.load(in) : null) {
            if (doc == null) throw new IOException("Cannot read PDF");
            PDDocumentInformation info = doc.getDocumentInformation();
            int count = doc.getNumberOfPages();
            String dims = "—";
            if (count > 0) {
                PDRectangle box = doc.getPage(0).getMediaBox();
                if (box != null) {
                    int wMm = Math.round(box.getWidth() * 25.4f / 72f);
                    int hMm = Math.round(box.getHeight() * 25.4f / 72f);
                    dims = Math.round(box.getWidth()) + " × " + Math.round(box.getHeight())
                            + " pt (" + wMm + " × " + hMm + " mm)";
                }
            }
            return new PdfMetadata(
                    safeStr(info != null ? info.getTitle() : null),
                    safeStr(info != null ? info.getAuthor() : null),
                    safeStr(info != null ? info.getSubject() : null),
                    safeStr(info != null ? info.getCreator() : null),
                    safeStr(info != null ? info.getProducer() : null),
                    String.format(Locale.ROOT, "%.1f", doc.getVersion()),
                    count,
                    dims);
        }
    }

    /** Write a clean copy of the PDF with personal metadata stripped. */
    public static void stripMetadataAndSave(
            Context context,
            Uri sourcePdfUri,
            List<PageSlot> slots,
            Uri destPdfUri) throws IOException {
        ensureInit(context);
        try (InputStream in = context.getContentResolver().openInputStream(sourcePdfUri);
             PDDocument source = in != null ? PDDocument.load(in) : null;
             PDDocument outDoc = new PDDocument()) {
            if (source == null) throw new IOException("Cannot read source PDF");
            int total = source.getNumberOfPages();
            if (slots != null && !slots.isEmpty()) {
                for (PageSlot slot : slots) {
                    if (slot.sourceIndex >= 0 && slot.sourceIndex < total) {
                        PDPage imported = outDoc.importPage(source.getPage(slot.sourceIndex));
                        if (slot.addedRotation != 0) {
                            imported.setRotation((imported.getRotation() + slot.addedRotation + 360) % 360);
                        }
                    }
                }
            } else {
                for (int i = 0; i < total; i++) {
                    outDoc.importPage(source.getPage(i));
                }
            }
            outDoc.setDocumentInformation(new PDDocumentInformation());
            if (outDoc.getDocumentCatalog() != null) {
                outDoc.getDocumentCatalog().setMetadata(null);
            }
            try (OutputStream out = context.getContentResolver().openOutputStream(destPdfUri)) {
                if (out == null) throw new IOException("Cannot write clean PDF");
                outDoc.save(out);
            }
        }
    }

    /** Calibrated Images -> PDF conversion supporting A4, Letter, Fit-to-Image, margins & orientation. */
    public static int convertImagesToPdfConfigured(
            Context context,
            List<Uri> imageUris,
            Uri destPdfUri,
            ImagePageSize pageSize,
            ImageOrientation orientation,
            float marginPt,
            FoldaToolsEngine.ProgressListener listener,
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
                Bitmap bmp = decodeScaledBitmap(context, uri, 1800);
                if (bmp == null) continue;

                int pageW;
                int pageH;
                if (pageSize == ImagePageSize.FIT_IMAGE) {
                    float scaleToFit = Math.min(1f, 1200f / Math.max(1, Math.max(bmp.getWidth(), bmp.getHeight())));
                    pageW = Math.max(100, Math.round(bmp.getWidth() * scaleToFit + marginPt * 2f));
                    pageH = Math.max(100, Math.round(bmp.getHeight() * scaleToFit + marginPt * 2f));
                } else {
                    int baseW = pageSize == ImagePageSize.LETTER ? 612 : 595;
                    int baseH = pageSize == ImagePageSize.LETTER ? 792 : 842;
                    boolean landscape = orientation == ImageOrientation.LANDSCAPE
                            || (orientation == ImageOrientation.AUTO && bmp.getWidth() > bmp.getHeight());
                    pageW = landscape ? baseH : baseW;
                    pageH = landscape ? baseW : baseH;
                }

                PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(pageW, pageH, pages + 1).create();
                PdfDocument.Page page = doc.startPage(info);
                Canvas canvas = page.getCanvas();
                canvas.drawColor(Color.WHITE);

                float availW = Math.max(20f, pageW - marginPt * 2f);
                float availH = Math.max(20f, pageH - marginPt * 2f);
                float scale = Math.min(availW / bmp.getWidth(), availH / bmp.getHeight());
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

    private static String safeStr(String s) {
        return (s == null || s.trim().isEmpty()) ? "—" : s.trim();
    }
}
