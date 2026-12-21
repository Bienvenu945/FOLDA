package com.folda.launcher;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.pdf.PdfRenderer;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.MediaController;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.VideoView;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * In-app Quick Preview bottom sheet (Spec §7):
 * Images (pinch-zoom + rotate), PDF (PdfRenderer), Audio/Video (VideoView),
 * Text/Code (≤ 1 MB, monospace + edit shortcut), real metadata & actions.
 */
public final class QuickPreviewSheet {
    private static final long MAX_TEXT_PREVIEW_BYTES = 1024L * 1024L;

    public interface OnCompressRequest {
        void onCompress(SafFileHelper.DocEntry entry);
    }

    private QuickPreviewSheet() {}

    public static void show(
            Activity activity,
            View backdropRoot,
            SafFileHelper.DocEntry entry,
            OnCompressRequest onCompress) {
        Dialog dialog = new Dialog(activity, R.style.Theme_FoldaBottomSheet);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        View root = LayoutInflater.from(activity).inflate(R.layout.sheet_quick_preview, null, false);
        dialog.setContentView(root);

        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            window.setGravity(Gravity.BOTTOM);
        }

        View sheetCard = root.findViewById(R.id.sheet_card);
        View scrim = root.findViewById(R.id.sheet_scrim);
        scrim.setOnClickListener(v -> dialog.dismiss());

        // Cap max height to ~88% of viewport and respect bottom system bar inset
        int maxSheetHeight = Math.round(activity.getResources().getDisplayMetrics().heightPixels * 0.88f);
        View scroll = root.findViewById(R.id.preview_scroll);
        scroll.post(() -> {
            if (sheetCard.getHeight() > maxSheetHeight) {
                ViewGroup.LayoutParams lp = scroll.getLayoutParams();
                lp.height = Math.max(FoldaUiKit.dp(scroll, 220), maxSheetHeight - FoldaUiKit.dp(scroll, 120));
                scroll.setLayoutParams(lp);
            }
        });
        sheetCard.setOnApplyWindowInsetsListener((v, insets) -> {
            int bottom = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                    ? insets.getInsets(WindowInsets.Type.systemBars()).bottom
                    : insets.getSystemWindowInsetBottom();
            v.setPadding(0, FoldaUiKit.dp(v, 10), 0, FoldaUiKit.dp(v, 16) + bottom);
            return insets;
        });

        TextView title = root.findViewById(R.id.preview_title);
        TextView subtitle = root.findViewById(R.id.preview_subtitle);
        ProgressBar loading = root.findViewById(R.id.preview_loading);
        ImageView imageView = root.findViewById(R.id.preview_image);
        VideoView videoView = root.findViewById(R.id.preview_video);
        TextView textView = root.findViewById(R.id.preview_text);
        TextView fallbackView = root.findViewById(R.id.preview_fallback);
        View controls = root.findViewById(R.id.preview_controls);
        TextView ctrlLeft = root.findViewById(R.id.preview_ctrl_left);
        TextView ctrlLabel = root.findViewById(R.id.preview_ctrl_label);
        TextView ctrlRight = root.findViewById(R.id.preview_ctrl_right);
        LinearLayout metaContainer = root.findViewById(R.id.preview_meta);

        title.setText(entry.name);
        FoldaUiKit.applyWeight(title, 600);
        subtitle.setText(SafFileHelper.formatBytes(entry.size)
                + (entry.extension.isEmpty() ? "" : " · " + entry.extension.toUpperCase()));

        addMetaRow(activity, metaContainer, activity.getString(R.string.preview_size),
                SafFileHelper.formatBytes(entry.size));
        addMetaRow(activity, metaContainer, activity.getString(R.string.preview_mime),
                entry.mimeType.isEmpty() ? "—" : entry.mimeType);
        addMetaRow(activity, metaContainer, activity.getString(R.string.preview_modified),
                SafFileHelper.formatDate(activity, entry.lastModified));
        addMetaRow(activity, metaContainer, activity.getString(R.string.preview_location),
                entry.uri.toString());

        root.findViewById(R.id.preview_btn_close).setOnClickListener(v -> dialog.dismiss());
        boolean isInternalCache = "file".equals(entry.uri.getScheme());
        View openAct = root.findViewById(R.id.preview_act_open);
        View shareAct = root.findViewById(R.id.preview_act_share);
        View copyUriAct = root.findViewById(R.id.preview_act_copy_uri);
        if (isInternalCache) {
            openAct.setVisibility(View.GONE);
            shareAct.setVisibility(View.GONE);
            copyUriAct.setVisibility(View.GONE);
        } else {
            openAct.setOnClickListener(v -> {
                FoldaUiKit.hapticTap(v);
                SafFileHelper.openWithSystem(activity, entry.uri, entry.mimeType,
                        activity.getString(R.string.action_open_with));
            });
            shareAct.setOnClickListener(v -> {
                FoldaUiKit.hapticTap(v);
                SafFileHelper.shareUri(activity, entry.uri, entry.mimeType,
                        activity.getString(R.string.action_share));
            });
            copyUriAct.setOnClickListener(v ->
                    FoldaToolDialogs.copyToClipboard(activity, entry.name, entry.uri.toString()));
        }
        root.findViewById(R.id.preview_act_hash).setOnClickListener(v -> {
            FoldaUiKit.hapticTap(v);
            FoldaToolDialogs.computeAndShowHashes(activity, backdropRoot, entry.uri);
        });
        root.findViewById(R.id.preview_act_copy_name).setOnClickListener(v ->
                FoldaToolDialogs.copyToClipboard(activity, entry.name, entry.name));

        TextView editBtn = root.findViewById(R.id.preview_act_edit);
        if (SafFileHelper.isTextEditable(entry) && entry.size <= MAX_TEXT_PREVIEW_BYTES) {
            editBtn.setVisibility(View.VISIBLE);
            editBtn.setOnClickListener(v -> {
                dialog.dismiss();
                Intent i = new Intent(activity, TextEditorActivity.class);
                i.setData(entry.uri);
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                activity.startActivity(i);
            });
        }

        TextView zipBtn = root.findViewById(R.id.preview_act_zip);
        if (onCompress != null && !entry.isDirectory) {
            zipBtn.setVisibility(View.VISIBLE);
            zipBtn.setOnClickListener(v -> {
                dialog.dismiss();
                onCompress.onCompress(entry);
            });
        }

        final PdfState pdfState = new PdfState();
        final Bitmap[] currentBitmap = {null};

        dialog.setOnShowListener(d -> FoldaUiKit.setBackdropBlurred(backdropRoot, true));
        dialog.setOnDismissListener(d -> {
            FoldaUiKit.setBackdropBlurred(backdropRoot, false);
            try {
                videoView.stopPlayback();
            } catch (Exception ignored) {
            }
            if (currentBitmap[0] != null && !currentBitmap[0].isRecycled()) {
                currentBitmap[0].recycle();
            }
            pdfState.close();
        });

        // Dispatch real preview renderer by file type
        if (entry.category == SafFileHelper.Category.IMAGES) {
            loadImage(activity, entry, loading, imageView, fallbackView, controls, ctrlLeft, ctrlLabel, ctrlRight, currentBitmap);
        } else if (SafFileHelper.isPdf(entry)) {
            loadPdf(activity, entry, loading, imageView, fallbackView, controls, ctrlLeft, ctrlLabel, ctrlRight, pdfState, currentBitmap);
        } else if (entry.category == SafFileHelper.Category.MEDIA) {
            loading.setVisibility(View.GONE);
            videoView.setVisibility(View.VISIBLE);
            MediaController mc = new MediaController(activity);
            mc.setAnchorView(videoView);
            videoView.setMediaController(mc);
            videoView.setVideoURI(entry.uri);
            videoView.setOnErrorListener((mp, what, extra) -> {
                videoView.setVisibility(View.GONE);
                fallbackView.setVisibility(View.VISIBLE);
                return true;
            });
            videoView.start();
        } else if (SafFileHelper.isTextEditable(entry)) {
            if (entry.size > MAX_TEXT_PREVIEW_BYTES) {
                loading.setVisibility(View.GONE);
                fallbackView.setText(R.string.preview_too_large_text);
                fallbackView.setVisibility(View.VISIBLE);
            } else {
                loadText(activity, entry, loading, textView, fallbackView);
            }
        } else {
            loading.setVisibility(View.GONE);
            fallbackView.setVisibility(View.VISIBLE);
        }

        dialog.show();
    }

    private static void addMetaRow(Activity activity, LinearLayout parent, String label, String value) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.VERTICAL);
        int pad = FoldaUiKit.dp(parent, 4);
        row.setPadding(0, pad, 0, pad);

        TextView k = new TextView(activity);
        k.setText(label);
        k.setTextSize(11f);
        k.setTextColor(activity.getColor(R.color.text_subtle));
        FoldaUiKit.applyWeight(k, 600);
        row.addView(k);

        TextView v = new TextView(activity);
        v.setText(value);
        v.setTextSize(12.5f);
        v.setTextColor(activity.getColor(R.color.text_primary));
        v.setFontFeatureSettings("tnum");
        v.setTextIsSelectable(true);
        v.setMaxLines(2);
        v.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        row.addView(v);

        parent.addView(row);
    }

    private static void loadImage(
            Activity activity,
            SafFileHelper.DocEntry entry,
            ProgressBar loading,
            ImageView imageView,
            TextView fallbackView,
            View controls,
            TextView ctrlLeft,
            TextView ctrlLabel,
            TextView ctrlRight,
            Bitmap[] holder) {
        AsyncTaskRunner.runBackground(() -> {
            Bitmap bmp = decodeSampled(activity, entry.uri, 1600);
            AsyncTaskRunner.runOnMain(() -> {
                loading.setVisibility(View.GONE);
                if (bmp == null) {
                    fallbackView.setVisibility(View.VISIBLE);
                    return;
                }
                holder[0] = bmp;
                imageView.setImageBitmap(bmp);
                imageView.setVisibility(View.VISIBLE);

                final float[] scale = {1f};
                final float[] rotation = {0f};
                ScaleGestureDetector detector = new ScaleGestureDetector(activity,
                        new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                            @Override
                            public boolean onScale(ScaleGestureDetector d) {
                                scale[0] = Math.max(1f, Math.min(4f, scale[0] * d.getScaleFactor()));
                                imageView.setScaleX(scale[0]);
                                imageView.setScaleY(scale[0]);
                                ctrlLabel.setText(Math.round(scale[0] * 100) + "%");
                                return true;
                            }
                        });
                imageView.setOnTouchListener((v, event) -> {
                    detector.onTouchEvent(event);
                    return true;
                });

                controls.setVisibility(View.VISIBLE);
                ctrlLeft.setText("↻ 90°");
                ctrlRight.setText("100%");
                ctrlLabel.setText(bmp.getWidth() + " × " + bmp.getHeight());
                ctrlLeft.setOnClickListener(v -> {
                    rotation[0] = (rotation[0] + 90f) % 360f;
                    imageView.setRotation(rotation[0]);
                });
                ctrlRight.setOnClickListener(v -> {
                    scale[0] = 1f;
                    rotation[0] = 0f;
                    imageView.setScaleX(1f);
                    imageView.setScaleY(1f);
                    imageView.setRotation(0f);
                    ctrlLabel.setText(bmp.getWidth() + " × " + bmp.getHeight());
                });
            });
        });
    }

    private static void loadPdf(
            Activity activity,
            SafFileHelper.DocEntry entry,
            ProgressBar loading,
            ImageView imageView,
            TextView fallbackView,
            View controls,
            TextView ctrlLeft,
            TextView ctrlLabel,
            TextView ctrlRight,
            PdfState state,
            Bitmap[] holder) {
        AsyncTaskRunner.runBackground(() -> {
            try {
                ParcelFileDescriptor pfd = activity.getContentResolver().openFileDescriptor(entry.uri, "r");
                if (pfd == null) throw new Exception("Unavailable");
                PdfRenderer renderer = new PdfRenderer(pfd);
                state.pfd = pfd;
                state.renderer = renderer;
                int count = renderer.getPageCount();
                AsyncTaskRunner.runOnMain(() -> {
                    loading.setVisibility(View.GONE);
                    if (count <= 0) {
                        fallbackView.setText(R.string.pdf_error);
                        fallbackView.setVisibility(View.VISIBLE);
                        return;
                    }
                    imageView.setVisibility(View.VISIBLE);
                    controls.setVisibility(View.VISIBLE);
                    Runnable render = () -> renderPdfPage(activity, state, imageView, ctrlLabel, holder);
                    render.run();
                    ctrlLeft.setOnClickListener(v -> {
                        if (state.pageIndex > 0) {
                            state.pageIndex--;
                            render.run();
                        }
                    });
                    ctrlRight.setOnClickListener(v -> {
                        if (state.pageIndex < count - 1) {
                            state.pageIndex++;
                            render.run();
                        }
                    });
                });
            } catch (Exception e) {
                AsyncTaskRunner.runOnMain(() -> {
                    loading.setVisibility(View.GONE);
                    fallbackView.setText(R.string.pdf_error);
                    fallbackView.setVisibility(View.VISIBLE);
                });
            }
        });
    }

    private static void renderPdfPage(
            Activity activity,
            PdfState state,
            ImageView imageView,
            TextView ctrlLabel,
            Bitmap[] holder) {
        if (state.renderer == null) return;
        PdfRenderer.Page page = state.renderer.openPage(state.pageIndex);
        int width = Math.min(1200, Math.max(400, page.getWidth() * 2));
        int height = Math.round(width * ((float) page.getHeight() / Math.max(1, page.getWidth())));
        Bitmap bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        bmp.eraseColor(Color.WHITE);
        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
        page.close();
        if (holder[0] != null && !holder[0].isRecycled()) {
            holder[0].recycle();
        }
        holder[0] = bmp;
        imageView.setImageBitmap(bmp);
        ctrlLabel.setText(activity.getString(R.string.pdf_page_counter,
                state.pageIndex + 1, state.renderer.getPageCount()));
    }

    private static void loadText(
            Activity activity,
            SafFileHelper.DocEntry entry,
            ProgressBar loading,
            TextView textView,
            TextView fallbackView) {
        AsyncTaskRunner.runBackground(() -> {
            StringBuilder sb = new StringBuilder();
            try (InputStream in = activity.getContentResolver().openInputStream(entry.uri);
                 BufferedReader reader = in != null
                         ? new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)) : null) {
                if (reader == null) throw new Exception("No stream");
                String line;
                int lines = 0;
                while ((line = reader.readLine()) != null && lines < 400 && sb.length() < 60_000) {
                    sb.append(line).append('\n');
                    lines++;
                }
                String content = sb.toString();
                AsyncTaskRunner.runOnMain(() -> {
                    loading.setVisibility(View.GONE);
                    textView.setText(content);
                    textView.setVisibility(View.VISIBLE);
                });
            } catch (Exception e) {
                AsyncTaskRunner.runOnMain(() -> {
                    loading.setVisibility(View.GONE);
                    fallbackView.setVisibility(View.VISIBLE);
                });
            }
        });
    }

    private static Bitmap decodeSampled(Activity activity, android.net.Uri uri, int maxDim) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = activity.getContentResolver().openInputStream(uri)) {
                if (in == null) return null;
                BitmapFactory.decodeStream(in, null, bounds);
            }
            int sample = 1;
            int max = Math.max(bounds.outWidth, bounds.outHeight);
            while (max / sample > maxDim) sample *= 2;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            try (InputStream in = activity.getContentResolver().openInputStream(uri)) {
                if (in == null) return null;
                return BitmapFactory.decodeStream(in, null, opts);
            }
        } catch (Exception e) {
            return null;
        }
    }

    private static final class PdfState {
        ParcelFileDescriptor pfd;
        PdfRenderer renderer;
        int pageIndex = 0;

        void close() {
            try {
                if (renderer != null) renderer.close();
            } catch (Exception ignored) {
            }
            try {
                if (pfd != null) pfd.close();
            } catch (Exception ignored) {
            }
            renderer = null;
            pfd = null;
        }
    }
}
