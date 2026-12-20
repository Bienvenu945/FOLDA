package com.folda.launcher;

import android.content.Context;
import android.net.Uri;

import com.tom_roush.pdfbox.multipdf.PDFMergerUtility;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;

/** Vector-preserving PDF page reordering, page deletion, and multi-PDF merge via PDFBox-Android. */
public final class PdfToolsEngine {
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

    /** Rewrite a PDF preserving full vector text/graphics with custom 0-based page order. */
    public static void saveReorderedPdf(
            Context context,
            Uri sourcePdfUri,
            List<Integer> pageOrder,
            Uri destPdfUri) throws IOException {
        ensureInit(context);
        if (pageOrder == null || pageOrder.isEmpty()) {
            throw new IOException("PDF would be empty");
        }
        try (InputStream in = context.getContentResolver().openInputStream(sourcePdfUri);
             PDDocument source = in != null ? PDDocument.load(in) : null;
             PDDocument outDoc = new PDDocument()) {
            if (source == null) throw new IOException("Cannot read source PDF");
            int total = source.getNumberOfPages();
            for (Integer idx : pageOrder) {
                if (idx != null && idx >= 0 && idx < total) {
                    outDoc.importPage(source.getPage(idx));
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

    /** Merge multiple SAF PDF URIs into one vector PDF. */
    public static void mergePdfs(
            Context context,
            List<Uri> sourceUris,
            Uri destPdfUri) throws IOException {
        ensureInit(context);
        if (sourceUris == null || sourceUris.size() < 2) {
            throw new IOException("Select at least 2 PDF files");
        }
        PDFMergerUtility merger = new PDFMergerUtility();
        List<InputStream> streams = new java.util.ArrayList<>();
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
}
