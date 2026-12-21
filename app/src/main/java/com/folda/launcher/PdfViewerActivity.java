package com.folda.launcher;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Local PDF Studio:
 * - Pinch-zoom & pan PdfRenderer viewport + horizontal LRU thumbnail filmstrip
 * - Vector page organizer (reorder, duplicate, reverse, persistent 90° rotate, delete, reset)
 * - Range extract/split, ordered multi-PDF merge queue, full-text search, metadata inspector & scrub
 * - PNG page export, TXT text export, calibrated Images -> PDF conversion
 */
public final class PdfViewerActivity extends FoldaBaseActivity {
    private static final int REQ_OPEN_PDF = 501;
    private static final int REQ_PICK_IMAGES = 502;
    private static final int REQ_CREATE_PDF = 503;
    private static final int REQ_MERGE_PICK = 504;
    private static final int REQ_MERGE_DEST = 505;
    private static final int REQ_SAVE_ORDER_DEST = 506;
    private static final int REQ_EXTRACT_DEST = 507;
    private static final int REQ_EXPORT_PNG_DEST = 508;
    private static final int REQ_EXPORT_TXT_DEST = 509;
    private static final int REQ_CLEAN_META_DEST = 510;
    private static final int MAX_THUMB_STRIP_SLOTS = 60;

    private View root;
    private TextView titleView;
    private ZoomableImageView imageView;
    private TextView zoomBadge;
    private View emptyView;
    private View docToolsScroll;
    private HorizontalScrollView thumbScroll;
    private LinearLayout thumbStrip;
    private View controls;
    private TextView counterView;
    private View shareBtn;
    private View saveOrderBtn;
    private View modifiedPill;
    private View resetEditsBtn;

    private Uri currentPdfUri;
    private String currentPdfName = "document.pdf";
    private ParcelFileDescriptor pfd;
    private PdfRenderer renderer;
    private final Object pdfLock = new Object();
    private Bitmap currentBitmap;

    private final List<PdfToolsEngine.PageSlot> pageSlots = new ArrayList<>();
    private int originalPageCount = 0;
    private int viewPos = 0;

    private final List<Uri> pendingImages = new ArrayList<>();
    private PdfToolsEngine.ImagePageSize pendingImgSize = PdfToolsEngine.ImagePageSize.A4;
    private PdfToolsEngine.ImageOrientation pendingImgOrient = PdfToolsEngine.ImageOrientation.AUTO;
    private float pendingImgMargin = 18f;

    private final List<Uri> pendingMergePdfs = new ArrayList<>();
    private final List<PdfToolsEngine.PageSlot> pendingExtractSlots = new ArrayList<>();
    private final List<View> thumbCards = new ArrayList<>();

    private final LruCache<String, Bitmap> thumbCache = new LruCache<String, Bitmap>(6 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return Math.max(1, value.getByteCount() / 1024);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_pdf_viewer);

        root = findViewById(R.id.pdf_root);
        titleView = findViewById(R.id.pdf_title);
        imageView = findViewById(R.id.pdf_image);
        zoomBadge = findViewById(R.id.pdf_zoom_badge);
        emptyView = findViewById(R.id.pdf_empty);
        docToolsScroll = findViewById(R.id.pdf_doc_tools_scroll);
        thumbScroll = findViewById(R.id.pdf_thumb_scroll);
        thumbStrip = findViewById(R.id.pdf_thumb_strip);
        controls = findViewById(R.id.pdf_controls);
        counterView = findViewById(R.id.pdf_counter);
        shareBtn = findViewById(R.id.pdf_btn_share);
        saveOrderBtn = findViewById(R.id.pdf_btn_save_order);
        modifiedPill = findViewById(R.id.pdf_modified_pill);
        resetEditsBtn = findViewById(R.id.pdf_btn_reset_edits);

        FoldaUiKit.applyEdgeToEdgePadding(root, 0, 0, 0, 0);
        FoldaUiKit.applyWeight(titleView, 600);

        imageView.setOnZoomChangeListener(pct -> {
            zoomBadge.setText(getString(R.string.pdf_zoom_badge, pct));
            zoomBadge.setVisibility(imageView.getVisibility() == View.VISIBLE ? View.VISIBLE : View.GONE);
        });
        zoomBadge.setOnClickListener(v -> {
            FoldaUiKit.hapticTap(v);
            imageView.resetZoom();
        });

        findViewById(R.id.pdf_btn_back).setOnClickListener(v -> finish());
        findViewById(R.id.pdf_btn_open).setOnClickListener(v -> openPdfPicker());
        findViewById(R.id.pdf_btn_from_images).setOnClickListener(v -> pickImagesForPdf());
        findViewById(R.id.pdf_btn_merge).setOnClickListener(v -> pickPdfsToMerge(false));

        saveOrderBtn.setOnClickListener(v -> {
            if (currentPdfUri == null || pageSlots.isEmpty()) return;
            launchCreateFile("application/pdf", appendSuffix(currentPdfName, "_edited.pdf"), REQ_SAVE_ORDER_DEST);
        });
        shareBtn.setOnClickListener(v -> {
            if (currentPdfUri != null) {
                SafFileHelper.shareUri(this, currentPdfUri, "application/pdf", getString(R.string.action_share));
            }
        });

        // Document tools strip
        findViewById(R.id.pdf_btn_search).setOnClickListener(v -> openSearchDialog());
        findViewById(R.id.pdf_btn_split).setOnClickListener(v -> openSplitDialog());
        findViewById(R.id.pdf_btn_meta).setOnClickListener(v -> openMetadataInspector());
        findViewById(R.id.pdf_btn_export_png).setOnClickListener(v -> {
            if (currentPdfUri == null || pageSlots.isEmpty()) return;
            launchCreateFile("image/png", "FOLDA_page_" + (viewPos + 1) + ".png", REQ_EXPORT_PNG_DEST);
        });
        findViewById(R.id.pdf_btn_export_txt).setOnClickListener(v -> {
            if (currentPdfUri == null) return;
            launchCreateFile("text/plain", replaceExt(currentPdfName, ".txt"), REQ_EXPORT_TXT_DEST);
        });

        // Navigation & page organizer
        findViewById(R.id.pdf_btn_prev).setOnClickListener(v -> {
            if (viewPos > 0) {
                viewPos--;
                renderPage();
            }
        });
        findViewById(R.id.pdf_btn_next).setOnClickListener(v -> {
            if (viewPos < pageSlots.size() - 1) {
                viewPos++;
                renderPage();
            }
        });
        counterView.setOnClickListener(v -> openGoToPagePrompt());

        findViewById(R.id.pdf_btn_rotate).setOnClickListener(v -> {
            if (pageSlots.isEmpty()) return;
            FoldaUiKit.hapticTap(v);
            PdfToolsEngine.PageSlot cur = pageSlots.get(viewPos);
            cur.addedRotation = (cur.addedRotation + 90) % 360;
            updateModifiedUi();
            renderPage();
            rebuildThumbStrip();
        });
        findViewById(R.id.pdf_btn_move_left).setOnClickListener(v -> {
            if (viewPos > 0) {
                FoldaUiKit.hapticTap(v);
                Collections.swap(pageSlots, viewPos, viewPos - 1);
                viewPos--;
                updateModifiedUi();
                rebuildThumbStrip();
                renderPage();
            }
        });
        findViewById(R.id.pdf_btn_move_right).setOnClickListener(v -> {
            if (viewPos < pageSlots.size() - 1) {
                FoldaUiKit.hapticTap(v);
                Collections.swap(pageSlots, viewPos, viewPos + 1);
                viewPos++;
                updateModifiedUi();
                rebuildThumbStrip();
                renderPage();
            }
        });
        findViewById(R.id.pdf_btn_duplicate).setOnClickListener(v -> {
            if (pageSlots.isEmpty()) return;
            FoldaUiKit.hapticTap(v);
            PdfToolsEngine.PageSlot cur = pageSlots.get(viewPos);
            pageSlots.add(viewPos + 1, new PdfToolsEngine.PageSlot(cur.sourceIndex, cur.addedRotation));
            viewPos++;
            updateModifiedUi();
            rebuildThumbStrip();
            renderPage();
        });
        findViewById(R.id.pdf_btn_reverse).setOnClickListener(v -> {
            if (pageSlots.size() <= 1) return;
            FoldaUiKit.hapticTap(v);
            Collections.reverse(pageSlots);
            viewPos = pageSlots.size() - 1 - viewPos;
            updateModifiedUi();
            rebuildThumbStrip();
            renderPage();
        });
        resetEditsBtn.setOnClickListener(v -> {
            if (originalPageCount <= 0) return;
            FoldaUiKit.hapticTap(v);
            pageSlots.clear();
            for (int i = 0; i < originalPageCount; i++) {
                pageSlots.add(new PdfToolsEngine.PageSlot(i, 0));
            }
            viewPos = Math.min(viewPos, pageSlots.size() - 1);
            updateModifiedUi();
            rebuildThumbStrip();
            renderPage();
        });
        findViewById(R.id.pdf_btn_remove_page).setOnClickListener(v -> {
            if (pageSlots.size() <= 1) {
                toast(R.string.pdf_cannot_empty);
                return;
            }
            FoldaUiKit.hapticTap(v);
            pageSlots.remove(viewPos);
            if (viewPos >= pageSlots.size()) viewPos = pageSlots.size() - 1;
            updateModifiedUi();
            rebuildThumbStrip();
            renderPage();
        });

        PrefsStore.recordRecentTool(this, "pdf");

        Uri initial = getIntent().getData();
        if (initial != null) openPdf(initial);
    }

    private boolean isOrderOrRotationModified() {
        if (pageSlots.size() != originalPageCount) return true;
        for (int i = 0; i < pageSlots.size(); i++) {
            PdfToolsEngine.PageSlot s = pageSlots.get(i);
            if (s.sourceIndex != i || s.addedRotation != 0) return true;
        }
        return false;
    }

    private void updateModifiedUi() {
        boolean modified = isOrderOrRotationModified();
        saveOrderBtn.setVisibility(modified ? View.VISIBLE : View.GONE);
        modifiedPill.setVisibility(modified ? View.VISIBLE : View.GONE);
        resetEditsBtn.setVisibility(modified ? View.VISIBLE : View.GONE);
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

    private void pickPdfsToMerge(boolean appending) {
        if (!appending) pendingMergePdfs.clear();
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/pdf");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(intent, REQ_MERGE_PICK);
    }

    private void launchCreateFile(String mime, String suggestedName, int requestCode) {
        Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        create.addCategory(Intent.CATEGORY_OPENABLE);
        create.setType(mime);
        create.putExtra(Intent.EXTRA_TITLE, suggestedName);
        startActivityForResult(create, requestCode);
    }

    private void openGoToPagePrompt() {
        if (pageSlots.isEmpty()) return;
        FoldaDialogs.showTextPrompt(
                this,
                root,
                getString(R.string.pdf_goto_title, pageSlots.size()),
                getString(R.string.pdf_goto_hint),
                String.valueOf(viewPos + 1),
                getString(R.string.pdf_goto_action),
                val -> {
                    try {
                        int target = Integer.parseInt(val.trim());
                        int clamped = Math.max(1, Math.min(pageSlots.size(), target));
                        viewPos = clamped - 1;
                        renderPage();
                    } catch (NumberFormatException ignored) {
                    }
                });
    }

    private void openSearchDialog() {
        if (currentPdfUri == null) return;
        PdfDialogsHelper.showSearchDialog(this, root, currentPdfUri, sourcePageIdx -> {
            for (int i = 0; i < pageSlots.size(); i++) {
                if (pageSlots.get(i).sourceIndex == sourcePageIdx) {
                    viewPos = i;
                    renderPage();
                    return;
                }
            }
            viewPos = Math.max(0, Math.min(pageSlots.size() - 1, sourcePageIdx));
            renderPage();
        });
    }

    private void openSplitDialog() {
        if (currentPdfUri == null || pageSlots.isEmpty()) return;
        PdfDialogsHelper.showSplitRangeDialog(this, root, pageSlots.size(), viewPos + 1, indices -> {
            pendingExtractSlots.clear();
            for (int slotIdx : indices) {
                if (slotIdx >= 0 && slotIdx < pageSlots.size()) {
                    PdfToolsEngine.PageSlot src = pageSlots.get(slotIdx);
                    pendingExtractSlots.add(new PdfToolsEngine.PageSlot(src.sourceIndex, src.addedRotation));
                }
            }
            if (!pendingExtractSlots.isEmpty()) {
                launchCreateFile("application/pdf", appendSuffix(currentPdfName, "_extract.pdf"), REQ_EXTRACT_DEST);
            }
        });
    }

    private void openMetadataInspector() {
        if (currentPdfUri == null) return;
        Uri target = currentPdfUri;
        AsyncTaskRunner.runBackground(() -> {
            try {
                PdfToolsEngine.PdfMetadata meta = PdfToolsEngine.readMetadata(this, target);
                AsyncTaskRunner.runOnMain(() -> PdfDialogsHelper.showMetadataInspector(
                        this, root, meta,
                        () -> launchCreateFile("application/pdf",
                                appendSuffix(currentPdfName, "_clean.pdf"), REQ_CLEAN_META_DEST)));
            } catch (Exception e) {
                AsyncTaskRunner.runOnMain(() -> toast(getString(R.string.action_error, e.getMessage())));
            }
        });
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
                    currentPdfName = name;
                    synchronized (pdfLock) {
                        pfd = descriptor;
                        renderer = nextRenderer;
                    }
                    originalPageCount = count;
                    pageSlots.clear();
                    for (int i = 0; i < count; i++) {
                        pageSlots.add(new PdfToolsEngine.PageSlot(i, 0));
                    }
                    viewPos = 0;
                    updateModifiedUi();
                    titleView.setText(name);
                    emptyView.setVisibility(View.GONE);
                    imageView.setVisibility(View.VISIBLE);
                    zoomBadge.setVisibility(View.VISIBLE);
                    docToolsScroll.setVisibility(View.VISIBLE);
                    controls.setVisibility(View.VISIBLE);
                    shareBtn.setVisibility(View.VISIBLE);
                    rebuildThumbStrip();
                    renderPage();
                });
            } catch (Exception e) {
                AsyncTaskRunner.runOnMain(() -> toast(R.string.pdf_error));
            }
        });
    }

    private void renderPage() {
        if (pageSlots.isEmpty()) return;
        final Uri docUri = currentPdfUri;
        final PdfToolsEngine.PageSlot slot = pageSlots.get(viewPos);
        final int posSnapshot = viewPos;
        final int totalSnapshot = pageSlots.size();

        String suffix = (slot.sourceIndex != posSnapshot || slot.addedRotation != 0)
                ? " · #" + (slot.sourceIndex + 1)
                + (slot.addedRotation != 0 ? " (" + slot.addedRotation + "°)" : "")
                : "";
        counterView.setText(getString(R.string.pdf_page_counter, posSnapshot + 1, totalSnapshot) + suffix);
        highlightActiveThumb(posSnapshot);

        AsyncTaskRunner.runBackground(() -> {
            Bitmap rendered = renderSlotBitmap(docUri, slot.sourceIndex, slot.addedRotation, 1500);
            if (rendered == null) return;
            AsyncTaskRunner.runOnMain(() -> {
                if (currentPdfUri != docUri) {
                    rendered.recycle();
                    return;
                }
                if (currentBitmap != null && !currentBitmap.isRecycled()) {
                    currentBitmap.recycle();
                }
                currentBitmap = rendered;
                imageView.setImageBitmap(rendered);
            });
        });
    }

    private Bitmap renderSlotBitmap(Uri expectedUri, int sourceIdx, int addedRotation, int targetMaxWidth) {
        synchronized (pdfLock) {
            if (renderer == null || currentPdfUri != expectedUri) return null;
            if (sourceIdx < 0 || sourceIdx >= renderer.getPageCount()) return null;
            PdfRenderer.Page page = renderer.openPage(sourceIdx);
            try {
                int w = Math.min(targetMaxWidth, Math.max(360, page.getWidth() * 2));
                int h = Math.max(1, Math.round(w * ((float) page.getHeight() / Math.max(1, page.getWidth()))));
                Bitmap raw = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                raw.eraseColor(Color.WHITE);
                page.render(raw, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                if (addedRotation == 0) return raw;
                Matrix m = new Matrix();
                m.postRotate(addedRotation);
                Bitmap rotated = Bitmap.createBitmap(raw, 0, 0, raw.getWidth(), raw.getHeight(), m, true);
                if (rotated != raw) raw.recycle();
                return rotated;
            } finally {
                page.close();
            }
        }
    }

    private void rebuildThumbStrip() {
        thumbStrip.removeAllViews();
        thumbCards.clear();
        if (pageSlots.size() <= 1 || renderer == null) {
            thumbScroll.setVisibility(View.GONE);
            return;
        }
        thumbScroll.setVisibility(View.VISIBLE);
        int limit = Math.min(pageSlots.size(), MAX_THUMB_STRIP_SLOTS);
        int cardW = dp(52);
        int cardH = dp(68);
        Uri docUri = currentPdfUri;

        for (int i = 0; i < limit; i++) {
            final int slotPos = i;
            final PdfToolsEngine.PageSlot slot = pageSlots.get(i);

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setGravity(Gravity.CENTER);
            card.setMinimumWidth(dp(48));
            card.setMinimumHeight(dp(48));
            card.setPadding(dp(4), dp(4), dp(4), dp(4));
            card.setClickable(true);
            card.setFocusable(true);
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cLp.setMarginEnd(dp(6));
            card.setLayoutParams(cLp);

            ImageView thumbIv = new ImageView(this);
            thumbIv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            thumbIv.setBackgroundColor(Color.WHITE);
            thumbIv.setLayoutParams(new LinearLayout.LayoutParams(cardW, cardH));
            card.addView(thumbIv);

            TextView lbl = new TextView(this);
            lbl.setText(String.valueOf(slotPos + 1));
            lbl.setTextSize(10f);
            lbl.setFontFeatureSettings("tnum");
            lbl.setGravity(Gravity.CENTER);
            lbl.setPadding(0, dp(2), 0, 0);
            FoldaUiKit.applyWeight(lbl, 600);
            card.addView(lbl);

            card.setOnClickListener(v -> {
                FoldaUiKit.hapticTap(v);
                viewPos = slotPos;
                renderPage();
            });

            thumbCards.add(card);
            thumbStrip.addView(card);

            String cacheKey = slot.sourceIndex + "@" + slot.addedRotation;
            Bitmap cached = thumbCache.get(cacheKey);
            if (cached != null && !cached.isRecycled()) {
                thumbIv.setImageBitmap(cached);
            } else {
                AsyncTaskRunner.runBackground(() -> {
                    Bitmap thumb = renderSlotBitmap(docUri, slot.sourceIndex, slot.addedRotation, 160);
                    if (thumb == null) return;
                    thumbCache.put(cacheKey, thumb);
                    AsyncTaskRunner.runOnMain(() -> {
                        if (currentPdfUri == docUri && thumbStrip.indexOfChild(card) >= 0) {
                            thumbIv.setImageBitmap(thumb);
                        }
                    });
                });
            }
        }
        highlightActiveThumb(viewPos);
    }

    private void highlightActiveThumb(int activePos) {
        for (int i = 0; i < thumbCards.size(); i++) {
            View card = thumbCards.get(i);
            boolean active = i == activePos;
            card.setBackgroundResource(active ? R.drawable.bg_chip_active : R.drawable.bg_chip_inactive);
            if (card instanceof LinearLayout && ((LinearLayout) card).getChildCount() > 1) {
                View child = ((LinearLayout) card).getChildAt(1);
                if (child instanceof TextView) {
                    ((TextView) child).setTextColor(
                            getColor(active ? R.color.chip_active_text : R.color.text_secondary));
                }
            }
            if (active) {
                thumbScroll.post(() -> {
                    int targetX = Math.max(0, card.getLeft() - thumbScroll.getWidth() / 3);
                    thumbScroll.smoothScrollTo(targetX, 0);
                });
            }
        }
    }

    private void closePdf() {
        currentPdfUri = null;
        thumbCache.evictAll();
        if (currentBitmap != null && !currentBitmap.isRecycled()) {
            currentBitmap.recycle();
            currentBitmap = null;
        }
        synchronized (pdfLock) {
            try { if (renderer != null) renderer.close(); } catch (Exception ignored) {}
            try { if (pfd != null) pfd.close(); } catch (Exception ignored) {}
            renderer = null;
            pfd = null;
        }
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
                PdfDialogsHelper.showImagesToPdfOptionsDialog(
                        this, root, pendingImages.size(),
                        (size, orient, marginPt) -> {
                            pendingImgSize = size;
                            pendingImgOrient = orient;
                            pendingImgMargin = marginPt;
                            launchCreateFile("application/pdf", "FOLDA_images.pdf", REQ_CREATE_PDF);
                        });
            }
        } else if (requestCode == REQ_CREATE_PDF && data.getData() != null) {
            Uri dest = data.getData();
            List<Uri> copy = new ArrayList<>(pendingImages);
            PdfToolsEngine.ImagePageSize size = pendingImgSize;
            PdfToolsEngine.ImageOrientation orient = pendingImgOrient;
            float margin = pendingImgMargin;
            FoldaDialogs.ProgressHandle progress = FoldaDialogs.showProgress(
                    this, root, getString(R.string.pdf_from_images), "");
            AsyncTaskRunner.runBackground(() -> {
                try {
                    int pages = PdfToolsEngine.convertImagesToPdfConfigured(
                            this, copy, dest, size, orient, margin, progress::update, progress.cancelled);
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
            collectUris(data, pendingMergePdfs);
            if (!pendingMergePdfs.isEmpty()) {
                PdfDialogsHelper.showMergeQueueDialog(
                        this, root, pendingMergePdfs,
                        () -> pickPdfsToMerge(true),
                        () -> launchCreateFile("application/pdf", "FOLDA_merged.pdf", REQ_MERGE_DEST));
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
            List<PdfToolsEngine.PageSlot> slotsCopy = copySlots(pageSlots);
            FoldaDialogs.ProgressHandle progress = FoldaDialogs.showProgress(
                    this, root, getString(R.string.pdf_save_order), "");
            AsyncTaskRunner.runBackground(() -> {
                try {
                    PdfToolsEngine.saveEditedPdf(this, src, slotsCopy, dest);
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
        } else if (requestCode == REQ_EXTRACT_DEST && data.getData() != null && currentPdfUri != null) {
            Uri dest = data.getData();
            Uri src = currentPdfUri;
            List<PdfToolsEngine.PageSlot> slotsCopy = copySlots(pendingExtractSlots);
            FoldaDialogs.ProgressHandle progress = FoldaDialogs.showProgress(
                    this, root, getString(R.string.pdf_split), "");
            AsyncTaskRunner.runBackground(() -> {
                try {
                    PdfToolsEngine.extractSlots(this, src, slotsCopy, dest);
                    AsyncTaskRunner.runOnMain(() -> {
                        progress.dismiss();
                        toast(getString(R.string.pdf_created, slotsCopy.size()));
                        openPdf(dest);
                    });
                } catch (Exception e) {
                    AsyncTaskRunner.runOnMain(() -> {
                        progress.dismiss();
                        toast(getString(R.string.action_error, e.getMessage()));
                    });
                }
            });
        } else if (requestCode == REQ_EXPORT_PNG_DEST && data.getData() != null && currentPdfUri != null) {
            Uri dest = data.getData();
            Uri src = currentPdfUri;
            PdfToolsEngine.PageSlot slot = pageSlots.get(viewPos);
            int oneBased = viewPos + 1;
            FoldaDialogs.ProgressHandle progress = FoldaDialogs.showProgress(
                    this, root, getString(R.string.pdf_export_png), "");
            AsyncTaskRunner.runBackground(() -> {
                Bitmap hiRes = null;
                try {
                    hiRes = renderSlotBitmap(src, slot.sourceIndex, slot.addedRotation, 2200);
                    if (hiRes == null) throw new Exception("Render unavailable");
                    try (OutputStream out = getContentResolver().openOutputStream(dest)) {
                        if (out == null) throw new Exception("Cannot write PNG");
                        hiRes.compress(Bitmap.CompressFormat.PNG, 100, out);
                        out.flush();
                    }
                    AsyncTaskRunner.runOnMain(() -> {
                        progress.dismiss();
                        toast(getString(R.string.pdf_png_exported, oneBased));
                    });
                } catch (Exception e) {
                    AsyncTaskRunner.runOnMain(() -> {
                        progress.dismiss();
                        toast(getString(R.string.action_error, e.getMessage()));
                    });
                } finally {
                    if (hiRes != null && !hiRes.isRecycled()) hiRes.recycle();
                }
            });
        } else if (requestCode == REQ_EXPORT_TXT_DEST && data.getData() != null && currentPdfUri != null) {
            Uri dest = data.getData();
            Uri src = currentPdfUri;
            FoldaDialogs.ProgressHandle progress = FoldaDialogs.showProgress(
                    this, root, getString(R.string.pdf_export_txt), "");
            AsyncTaskRunner.runBackground(() -> {
                try {
                    int pages = PdfToolsEngine.exportText(this, src, dest, progress.cancelled);
                    AsyncTaskRunner.runOnMain(() -> {
                        progress.dismiss();
                        toast(getString(R.string.pdf_txt_exported, pages));
                    });
                } catch (Exception e) {
                    AsyncTaskRunner.runOnMain(() -> {
                        progress.dismiss();
                        toast(getString(R.string.action_error, e.getMessage()));
                    });
                }
            });
        } else if (requestCode == REQ_CLEAN_META_DEST && data.getData() != null && currentPdfUri != null) {
            Uri dest = data.getData();
            Uri src = currentPdfUri;
            List<PdfToolsEngine.PageSlot> slotsCopy = copySlots(pageSlots);
            FoldaDialogs.ProgressHandle progress = FoldaDialogs.showProgress(
                    this, root, getString(R.string.pdf_meta_clean_save), "");
            AsyncTaskRunner.runBackground(() -> {
                try {
                    PdfToolsEngine.stripMetadataAndSave(this, src, slotsCopy, dest);
                    AsyncTaskRunner.runOnMain(() -> {
                        progress.dismiss();
                        toast(R.string.pdf_meta_cleaned);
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

    private static List<PdfToolsEngine.PageSlot> copySlots(List<PdfToolsEngine.PageSlot> src) {
        List<PdfToolsEngine.PageSlot> out = new ArrayList<>(src.size());
        for (PdfToolsEngine.PageSlot s : src) {
            out.add(new PdfToolsEngine.PageSlot(s.sourceIndex, s.addedRotation));
        }
        return out;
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

    private static String appendSuffix(String name, String suffix) {
        if (name == null || name.isEmpty()) return "FOLDA" + suffix;
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        return base + suffix;
    }

    private static String replaceExt(String name, String newExt) {
        if (name == null || name.isEmpty()) return "FOLDA" + newExt;
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        return base + newExt;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
