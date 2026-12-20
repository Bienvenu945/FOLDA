package com.folda.launcher;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Local PDF Studio: native PdfRenderer viewer + vector page reorder/delete/merge (PDFBox) + Images → PDF. */
public final class PdfViewerActivity extends FoldaBaseActivity {
    private static final int REQ_OPEN_PDF = 501;
    private static final int REQ_PICK_IMAGES = 502;
    private static final int REQ_CREATE_PDF = 503;
    private static final int REQ_MERGE_PICK = 504;
    private static final int REQ_MERGE_DEST = 505;
    private static final int REQ_SAVE_ORDER_DEST = 506;

    private View root;
    private TextView titleView;
    private ImageView imageView;
    private View emptyView;
    private View controls;
    private TextView counterView;
    private View shareBtn;
    private View saveOrderBtn;

    private Uri currentPdfUri;
    private ParcelFileDescriptor pfd;
    private PdfRenderer renderer;
    private Bitmap currentBitmap;
    private final List<Integer> pageOrder = new ArrayList<>();
    private int viewPos = 0;
    private boolean orderModified = false;
    private float rotationDeg = 0f;
    private final List<Uri> pendingImages = new ArrayList<>();
    private final List<Uri> pendingMergePdfs = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_pdf_viewer);

        root = findViewById(R.id.pdf_root);
        titleView = findViewById(R.id.pdf_title);
        imageView = findViewById(R.id.pdf_image);
        emptyView = findViewById(R.id.pdf_empty);
        controls = findViewById(R.id.pdf_controls);
        counterView = findViewById(R.id.pdf_counter);
        shareBtn = findViewById(R.id.pdf_btn_share);
        saveOrderBtn = findViewById(R.id.pdf_btn_save_order);

        FoldaUiKit.applyEdgeToEdgePadding(root, 0, 0, 0, 0);
        FoldaUiKit.applyWeight(titleView, 600);

        findViewById(R.id.pdf_btn_back).setOnClickListener(v -> finish());
        findViewById(R.id.pdf_btn_open).setOnClickListener(v -> openPdfPicker());
        findViewById(R.id.pdf_btn_from_images).setOnClickListener(v -> pickImagesForPdf());
        findViewById(R.id.pdf_btn_merge).setOnClickListener(v -> pickPdfsToMerge());
        saveOrderBtn.setOnClickListener(v -> {
            if (currentPdfUri == null || pageOrder.isEmpty()) return;
            Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            create.addCategory(Intent.CATEGORY_OPENABLE);
            create.setType("application/pdf");
            create.putExtra(Intent.EXTRA_TITLE, "FOLDA_reordered.pdf");
            startActivityForResult(create, REQ_SAVE_ORDER_DEST);
        });
        shareBtn.setOnClickListener(v -> {
            if (currentPdfUri != null) {
                SafFileHelper.shareUri(this, currentPdfUri, "application/pdf", getString(R.string.action_share));
            }
        });
        findViewById(R.id.pdf_btn_prev).setOnClickListener(v -> {
            if (viewPos > 0) {
                viewPos--;
                renderPage();
            }
        });
        findViewById(R.id.pdf_btn_next).setOnClickListener(v -> {
            if (viewPos < pageOrder.size() - 1) {
                viewPos++;
                renderPage();
            }
        });
        findViewById(R.id.pdf_btn_rotate).setOnClickListener(v -> {
            rotationDeg = (rotationDeg + 90f) % 360f;
            imageView.setRotation(rotationDeg);
        });
        findViewById(R.id.pdf_btn_move_left).setOnClickListener(v -> {
            if (viewPos > 0) {
                Collections.swap(pageOrder, viewPos, viewPos - 1);
                viewPos--;
                markOrderModified();
                renderPage();
            }
        });
        findViewById(R.id.pdf_btn_move_right).setOnClickListener(v -> {
            if (viewPos < pageOrder.size() - 1) {
                Collections.swap(pageOrder, viewPos, viewPos + 1);
                viewPos++;
                markOrderModified();
                renderPage();
            }
        });
        findViewById(R.id.pdf_btn_remove_page).setOnClickListener(v -> {
            if (pageOrder.size() <= 1) {
                toast(R.string.pdf_cannot_empty);
                return;
            }
            pageOrder.remove(viewPos);
            if (viewPos >= pageOrder.size()) viewPos = pageOrder.size() - 1;
            markOrderModified();
            renderPage();
        });

        PrefsStore.recordRecentTool(this, "pdf");

        Uri initial = getIntent().getData();
        if (initial != null) openPdf(initial);
    }

    private void markOrderModified() {
        orderModified = true;
        saveOrderBtn.setVisibility(View.VISIBLE);
    }

    private void openPdfPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/pdf");
        startActivityForResult(intent, REQ_OPEN_PDF);
    }

    private void pickImagesForPdf() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(intent, REQ_PICK_IMAGES);
    }

    private void pickPdfsToMerge() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/pdf");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(intent, REQ_MERGE_PICK);
    }

    private void openPdf(Uri uri) {
        closePdf();
        AsyncTaskRunner.runBackground(() -> {
            try {
                ParcelFileDescriptor descriptor = getContentResolver().openFileDescriptor(uri, "r");
                if (descriptor == null) throw new Exception("Unavailable");
                PdfRenderer nextRenderer = new PdfRenderer(descriptor);
                int count = nextRenderer.getPageCount();
                if (count <= 0) {
                    nextRenderer.close();
                    descriptor.close();
                    throw new Exception("Empty PDF");
                }
                String name = SafFileHelper.queryDisplayName(this, uri);
                AsyncTaskRunner.runOnMain(() -> {
                    currentPdfUri = uri;
                    pfd = descriptor;
                    renderer = nextRenderer;
                    pageOrder.clear();
                    for (int i = 0; i < count; i++) pageOrder.add(i);
                    viewPos = 0;
                    orderModified = false;
                    saveOrderBtn.setVisibility(View.GONE);
                    rotationDeg = 0f;
                    imageView.setRotation(0f);
                    titleView.setText(name);
                    emptyView.setVisibility(View.GONE);
                    imageView.setVisibility(View.VISIBLE);
                    controls.setVisibility(View.VISIBLE);
                    shareBtn.setVisibility(View.VISIBLE);
                    renderPage();
                });
            } catch (Exception e) {
                AsyncTaskRunner.runOnMain(() -> toast(R.string.pdf_error));
            }
        });
    }

    private void renderPage() {
        if (renderer == null || pageOrder.isEmpty()) return;
        int realIdx = pageOrder.get(viewPos);
        PdfRenderer.Page page = renderer.openPage(realIdx);
        int width = Math.min(1400, Math.max(480, page.getWidth() * 2));
        int height = Math.round(width * ((float) page.getHeight() / Math.max(1, page.getWidth())));
        Bitmap bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        bmp.eraseColor(Color.WHITE);
        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
        page.close();
        if (currentBitmap != null && !currentBitmap.isRecycled()) {
            currentBitmap.recycle();
        }
        currentBitmap = bmp;
        imageView.setImageBitmap(bmp);
        String suffix = orderModified ? " · #" + (realIdx + 1) : "";
        counterView.setText(getString(R.string.pdf_page_counter, viewPos + 1, pageOrder.size()) + suffix);
    }

    private void closePdf() {
        if (currentBitmap != null && !currentBitmap.isRecycled()) {
            currentBitmap.recycle();
            currentBitmap = null;
        }
        try { if (renderer != null) renderer.close(); } catch (Exception ignored) {}
        try { if (pfd != null) pfd.close(); } catch (Exception ignored) {}
        renderer = null;
        pfd = null;
    }

    @Override
    protected void onDestroy() {
        closePdf();
        super.onDestroy();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != Activity.RESULT_OK || data == null) return;
        if (requestCode == REQ_OPEN_PDF && data.getData() != null) {
            openPdf(data.getData());
        } else if (requestCode == REQ_PICK_IMAGES) {
            pendingImages.clear();
            collectUris(data, pendingImages);
            if (!pendingImages.isEmpty()) {
                Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                create.addCategory(Intent.CATEGORY_OPENABLE);
                create.setType("application/pdf");
                create.putExtra(Intent.EXTRA_TITLE, "FOLDA_images.pdf");
                startActivityForResult(create, REQ_CREATE_PDF);
            }
        } else if (requestCode == REQ_CREATE_PDF && data.getData() != null) {
            Uri dest = data.getData();
            List<Uri> copy = new ArrayList<>(pendingImages);
            FoldaDialogs.ProgressHandle progress = FoldaDialogs.showProgress(
                    this, root, getString(R.string.pdf_from_images), "");
            AsyncTaskRunner.runBackground(() -> {
                try {
                    int pages = FoldaToolsEngine.convertImagesToPdf(
                            this, copy, dest, progress::update, progress.cancelled);
                    AsyncTaskRunner.runOnMain(() -> {
                        progress.dismiss();
                        toast(getString(R.string.pdf_created, pages));
                        openPdf(dest);
                    });
                } catch (Exception e) {
                    AsyncTaskRunner.runOnMain(() -> {
                        progress.dismiss();
                        toast(getString(R.string.action_error, e.getMessage()));
                    });
                }
            });
        } else if (requestCode == REQ_MERGE_PICK) {
            pendingMergePdfs.clear();
            collectUris(data, pendingMergePdfs);
            if (pendingMergePdfs.size() >= 2) {
                Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                create.addCategory(Intent.CATEGORY_OPENABLE);
                create.setType("application/pdf");
                create.putExtra(Intent.EXTRA_TITLE, "FOLDA_merged.pdf");
                startActivityForResult(create, REQ_MERGE_DEST);
            } else {
                toast(R.string.pdf_merge_min);
            }
        } else if (requestCode == REQ_MERGE_DEST && data.getData() != null) {
            Uri dest = data.getData();
            List<Uri> sources = new ArrayList<>(pendingMergePdfs);
            FoldaDialogs.ProgressHandle progress = FoldaDialogs.showProgress(
                    this, root, getString(R.string.pdf_merge), "");
            AsyncTaskRunner.runBackground(() -> {
                try {
                    PdfToolsEngine.mergePdfs(this, sources, dest);
                    AsyncTaskRunner.runOnMain(() -> {
                        progress.dismiss();
                        toast(R.string.action_done);
                        openPdf(dest);
                    });
                } catch (Exception e) {
                    AsyncTaskRunner.runOnMain(() -> {
                        progress.dismiss();
                        toast(getString(R.string.action_error, e.getMessage()));
                    });
                }
            });
        } else if (requestCode == REQ_SAVE_ORDER_DEST && data.getData() != null && currentPdfUri != null) {
            Uri dest = data.getData();
            Uri src = currentPdfUri;
            List<Integer> order = new ArrayList<>(pageOrder);
            FoldaDialogs.ProgressHandle progress = FoldaDialogs.showProgress(
                    this, root, getString(R.string.pdf_save_order), "");
            AsyncTaskRunner.runBackground(() -> {
                try {
                    PdfToolsEngine.saveReorderedPdf(this, src, order, dest);
                    AsyncTaskRunner.runOnMain(() -> {
                        progress.dismiss();
                        toast(R.string.action_done);
                        openPdf(dest);
                    });
                } catch (Exception e) {
                    AsyncTaskRunner.runOnMain(() -> {
                        progress.dismiss();
                        toast(getString(R.string.action_error, e.getMessage()));
                    });
                }
            });
        }
    }

    private static void collectUris(Intent data, List<Uri> target) {
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri u = clip.getItemAt(i).getUri();
                if (u != null) target.add(u);
            }
        } else if (data.getData() != null) {
            target.add(data.getData());
        }
    }
}
