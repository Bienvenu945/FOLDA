package com.folda.launcher;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Interactive glass dialogs for PDF Studio:
 * - Reorderable PDF Merge Queue
 * - Calibrated Images -> PDF options (A4 / Letter / Fit, Orientation, Margins)
 * - Page Range Split / Extract with presets
 * - Full-text Search across pages with tap-to-jump hits
 * - Metadata Inspector & privacy clean-save
 */
public final class PdfDialogsHelper {
    public interface OnImagePdfConfigured {
        void onConfirm(PdfToolsEngine.ImagePageSize pageSize,
                       PdfToolsEngine.ImageOrientation orientation,
                       float marginPt);
    }

    public interface OnSplitSubmitted {
        void onExtract(List<Integer> zeroBasedSlotIndices);
    }

    public interface OnSearchHitSelected {
        void onJumpToSourcePage(int sourcePageZeroBased);
    }

    private PdfDialogsHelper() {}

    public static void showMergeQueueDialog(
            Activity activity,
            View backdropRoot,
            List<Uri> queue,
            Runnable onAddMore,
            Runnable onConfirmMerge) {
        Dialog dialog = createBlankGlassDialog(activity, backdropRoot);
        LinearLayout root = createDialogCard(activity);

        TextView title = makeDialogTitle(activity,
                activity.getString(R.string.pdf_merge_queue_title, queue.size()));
        root.addView(title);

        ScrollView scroll = new ScrollView(activity);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scrollLp.topMargin = dp(activity, 12);
        scroll.setLayoutParams(scrollLp);

        LinearLayout listBox = new LinearLayout(activity);
        listBox.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(listBox);
        root.addView(scroll);

        TextView mergeBtn = makePrimaryButton(activity, activity.getString(R.string.pdf_merge_continue));

        Runnable[] rebuild = new Runnable[1];
        rebuild[0] = () -> {
            title.setText(activity.getString(R.string.pdf_merge_queue_title, queue.size()));
            listBox.removeAllViews();
            for (int i = 0; i < queue.size(); i++) {
                final int idx = i;
                Uri uri = queue.get(i);
                LinearLayout row = new LinearLayout(activity);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setBackgroundResource(R.drawable.bg_dialog_item);
                int pH = dp(activity, 10);
                int pV = dp(activity, 6);
                row.setPadding(pH, pV, pH, pV);
                LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rLp.bottomMargin = dp(activity, 6);
                row.setLayoutParams(rLp);

                TextView num = new TextView(activity);
                num.setText("#" + (i + 1));
                num.setTextSize(12f);
                num.setFontFeatureSettings("tnum");
                num.setTextColor(activity.getColor(R.color.text_subtle));
                num.setPadding(0, 0, dp(activity, 8), 0);
                FoldaUiKit.applyWeight(num, 600);
                row.addView(num);

                TextView name = new TextView(activity);
                name.setText(SafFileHelper.queryDisplayName(activity, uri));
                name.setTextSize(13f);
                name.setSingleLine(true);
                name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                name.setTextColor(activity.getColor(R.color.text_primary));
                LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                name.setLayoutParams(nLp);
                FoldaUiKit.applyWeight(name, 500);
                row.addView(name);

                TextView upBtn = makeCompactChip(activity, "↑");
                upBtn.setContentDescription(activity.getString(R.string.pdf_move_up));
                upBtn.setEnabled(idx > 0);
                upBtn.setAlpha(idx > 0 ? 1f : 0.35f);
                upBtn.setOnClickListener(v -> {
                    if (idx > 0) {
                        FoldaUiKit.hapticTap(v);
                        Collections.swap(queue, idx, idx - 1);
                        rebuild[0].run();
                    }
                });
                row.addView(upBtn);

                TextView downBtn = makeCompactChip(activity, "↓");
                downBtn.setContentDescription(activity.getString(R.string.pdf_move_down));
                downBtn.setEnabled(idx < queue.size() - 1);
                downBtn.setAlpha(idx < queue.size() - 1 ? 1f : 0.35f);
                LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                dLp.setMarginStart(dp(activity, 4));
                downBtn.setLayoutParams(dLp);
                downBtn.setOnClickListener(v -> {
                    if (idx < queue.size() - 1) {
                        FoldaUiKit.hapticTap(v);
                        Collections.swap(queue, idx, idx + 1);
                        rebuild[0].run();
                    }
                });
                row.addView(downBtn);

                TextView rmBtn = makeCompactChip(activity, "✕");
                rmBtn.setContentDescription(activity.getString(R.string.pdf_remove_page));
                rmBtn.setTextColor(activity.getColor(R.color.danger_text));
                LinearLayout.LayoutParams rmLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rmLp.setMarginStart(dp(activity, 4));
                rmBtn.setLayoutParams(rmLp);
                rmBtn.setOnClickListener(v -> {
                    FoldaUiKit.hapticTap(v);
                    queue.remove(idx);
                    rebuild[0].run();
                });
                row.addView(rmBtn);

                listBox.addView(row);
            }
            boolean ready = queue.size() >= 2;
            mergeBtn.setEnabled(ready);
            mergeBtn.setAlpha(ready ? 1f : 0.45f);
        };
        rebuild[0].run();

        LinearLayout footer = new LinearLayout(activity);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fLp.topMargin = dp(activity, 14);
        footer.setLayoutParams(fLp);

        TextView addMoreBtn = makeGhostButton(activity, activity.getString(R.string.pdf_merge_add_more));
        addMoreBtn.setOnClickListener(v -> {
            FoldaUiKit.hapticTap(v);
            dialog.dismiss();
            if (onAddMore != null) onAddMore.run();
        });
        footer.addView(addMoreBtn);

        TextView cancelBtn = makeGhostButton(activity, activity.getString(R.string.action_cancel));
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cLp.setMarginStart(dp(activity, 6));
        cancelBtn.setLayoutParams(cLp);
        cancelBtn.setOnClickListener(v -> dialog.dismiss());
        footer.addView(cancelBtn);

        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mLp.setMarginStart(dp(activity, 6));
        mergeBtn.setLayoutParams(mLp);
        mergeBtn.setOnClickListener(v -> {
            if (queue.size() < 2) {
                Toast.makeText(activity, R.string.pdf_merge_min, Toast.LENGTH_SHORT).show();
                return;
            }
            FoldaUiKit.hapticTap(v);
            dialog.dismiss();
            if (onConfirmMerge != null) onConfirmMerge.run();
        });
        footer.addView(mergeBtn);

        root.addView(footer);
        dialog.setContentView(root);
        dialog.show();
    }

    public static void showImagesToPdfOptionsDialog(
            Activity activity,
            View backdropRoot,
            int imageCount,
            OnImagePdfConfigured callback) {
        Dialog dialog = createBlankGlassDialog(activity, backdropRoot);
        LinearLayout root = createDialogCard(activity);

        root.addView(makeDialogTitle(activity,
                activity.getString(R.string.pdf_img_options_title, imageCount)));

        final PdfToolsEngine.ImagePageSize[] selectedSize = {PdfToolsEngine.ImagePageSize.A4};
        final PdfToolsEngine.ImageOrientation[] selectedOrient = {PdfToolsEngine.ImageOrientation.AUTO};
        final float[] selectedMargin = {18f};

        // Page format chips
        root.addView(makeSectionLabel(activity, activity.getString(R.string.pdf_img_size_label)));
        LinearLayout sizeRow = makeChipRow(activity);
        TextView sizeA4 = makeSelectableChip(activity, activity.getString(R.string.pdf_img_size_a4));
        TextView sizeLetter = makeSelectableChip(activity, activity.getString(R.string.pdf_img_size_letter));
        TextView sizeFit = makeSelectableChip(activity, activity.getString(R.string.pdf_img_size_fit));
        addRowChips(activity, sizeRow, sizeA4, sizeLetter, sizeFit);
        root.addView(sizeRow);

        // Orientation chips
        TextView orientLabel = makeSectionLabel(activity, activity.getString(R.string.pdf_img_orient_label));
        root.addView(orientLabel);
        LinearLayout orientRow = makeChipRow(activity);
        TextView orientAuto = makeSelectableChip(activity, activity.getString(R.string.pdf_img_orient_auto));
        TextView orientPortrait = makeSelectableChip(activity, activity.getString(R.string.pdf_img_orient_portrait));
        TextView orientLandscape = makeSelectableChip(activity, activity.getString(R.string.pdf_img_orient_landscape));
        addRowChips(activity, orientRow, orientAuto, orientPortrait, orientLandscape);
        root.addView(orientRow);

        // Margins chips
        root.addView(makeSectionLabel(activity, activity.getString(R.string.pdf_img_margin_label)));
        LinearLayout marginRow = makeChipRow(activity);
        TextView mNone = makeSelectableChip(activity, activity.getString(R.string.pdf_img_margin_none));
        TextView mNarrow = makeSelectableChip(activity, activity.getString(R.string.pdf_img_margin_narrow));
        TextView mWide = makeSelectableChip(activity, activity.getString(R.string.pdf_img_margin_wide));
        addRowChips(activity, marginRow, mNone, mNarrow, mWide);
        root.addView(marginRow);

        Runnable refresh = () -> {
            styleChip(activity, sizeA4, selectedSize[0] == PdfToolsEngine.ImagePageSize.A4);
            styleChip(activity, sizeLetter, selectedSize[0] == PdfToolsEngine.ImagePageSize.LETTER);
            styleChip(activity, sizeFit, selectedSize[0] == PdfToolsEngine.ImagePageSize.FIT_IMAGE);

            boolean fitMode = selectedSize[0] == PdfToolsEngine.ImagePageSize.FIT_IMAGE;
            orientRow.setAlpha(fitMode ? 0.4f : 1f);
            orientAuto.setEnabled(!fitMode);
            orientPortrait.setEnabled(!fitMode);
            orientLandscape.setEnabled(!fitMode);
            styleChip(activity, orientAuto, selectedOrient[0] == PdfToolsEngine.ImageOrientation.AUTO);
            styleChip(activity, orientPortrait, selectedOrient[0] == PdfToolsEngine.ImageOrientation.PORTRAIT);
            styleChip(activity, orientLandscape, selectedOrient[0] == PdfToolsEngine.ImageOrientation.LANDSCAPE);

            styleChip(activity, mNone, selectedMargin[0] == 0f);
            styleChip(activity, mNarrow, selectedMargin[0] == 18f);
            styleChip(activity, mWide, selectedMargin[0] == 40f);
        };
        refresh.run();

        sizeA4.setOnClickListener(v -> { selectedSize[0] = PdfToolsEngine.ImagePageSize.A4; refresh.run(); });
        sizeLetter.setOnClickListener(v -> { selectedSize[0] = PdfToolsEngine.ImagePageSize.LETTER; refresh.run(); });
        sizeFit.setOnClickListener(v -> { selectedSize[0] = PdfToolsEngine.ImagePageSize.FIT_IMAGE; refresh.run(); });

        orientAuto.setOnClickListener(v -> { selectedOrient[0] = PdfToolsEngine.ImageOrientation.AUTO; refresh.run(); });
        orientPortrait.setOnClickListener(v -> { selectedOrient[0] = PdfToolsEngine.ImageOrientation.PORTRAIT; refresh.run(); });
        orientLandscape.setOnClickListener(v -> { selectedOrient[0] = PdfToolsEngine.ImageOrientation.LANDSCAPE; refresh.run(); });

        mNone.setOnClickListener(v -> { selectedMargin[0] = 0f; refresh.run(); });
        mNarrow.setOnClickListener(v -> { selectedMargin[0] = 18f; refresh.run(); });
        mWide.setOnClickListener(v -> { selectedMargin[0] = 40f; refresh.run(); });

        LinearLayout footer = new LinearLayout(activity);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fLp.topMargin = dp(activity, 18);
        footer.setLayoutParams(fLp);

        TextView cancel = makeGhostButton(activity, activity.getString(R.string.action_cancel));
        cancel.setOnClickListener(v -> dialog.dismiss());
        footer.addView(cancel);

        TextView create = makePrimaryButton(activity, activity.getString(R.string.pdf_img_create_action));
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cLp.setMarginStart(dp(activity, 8));
        create.setLayoutParams(cLp);
        create.setOnClickListener(v -> {
            FoldaUiKit.hapticTap(v);
            dialog.dismiss();
            if (callback != null) {
                callback.onConfirm(selectedSize[0], selectedOrient[0], selectedMargin[0]);
            }
        });
        footer.addView(create);

        root.addView(footer);
        dialog.setContentView(root);
        dialog.show();
    }

    public static void showSplitRangeDialog(
            Activity activity,
            View backdropRoot,
            int totalSlots,
            int currentOneBased,
            OnSplitSubmitted callback) {
        Dialog dialog = createBlankGlassDialog(activity, backdropRoot);
        LinearLayout root = createDialogCard(activity);

        root.addView(makeDialogTitle(activity, activity.getString(R.string.pdf_split_title)));

        EditText input = new EditText(activity);
        input.setBackgroundResource(R.drawable.bg_input);
        input.setHint(R.string.pdf_split_hint);
        input.setHintTextColor(activity.getColor(R.color.text_subtle));
        input.setTextColor(activity.getColor(R.color.text_primary));
        input.setTextSize(14f);
        input.setSingleLine(true);
        input.setText(String.valueOf(currentOneBased));
        input.setSelection(input.getText().length());
        int pH = dp(activity, 14);
        int pV = dp(activity, 12);
        input.setPadding(pH, pV, pH, pV);
        input.setMinHeight(dp(activity, 48));
        LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        iLp.topMargin = dp(activity, 12);
        input.setLayoutParams(iLp);
        root.addView(input);

        LinearLayout presets = makeChipRow(activity);
        TextView pCur = makeSelectableChip(activity, activity.getString(R.string.pdf_split_preset_current));
        TextView pOdd = makeSelectableChip(activity, activity.getString(R.string.pdf_split_preset_odd));
        TextView pEven = makeSelectableChip(activity, activity.getString(R.string.pdf_split_preset_even));
        styleChip(activity, pCur, false);
        styleChip(activity, pOdd, false);
        styleChip(activity, pEven, false);
        addRowChips(activity, presets, pCur, pOdd, pEven);
        root.addView(presets);

        pCur.setOnClickListener(v -> input.setText(String.valueOf(currentOneBased)));
        pOdd.setOnClickListener(v -> input.setText(buildParityRange(totalSlots, true)));
        pEven.setOnClickListener(v -> input.setText(buildParityRange(totalSlots, false)));

        LinearLayout footer = new LinearLayout(activity);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fLp.topMargin = dp(activity, 16);
        footer.setLayoutParams(fLp);

        TextView cancel = makeGhostButton(activity, activity.getString(R.string.action_cancel));
        cancel.setOnClickListener(v -> dialog.dismiss());
        footer.addView(cancel);

        TextView extract = makePrimaryButton(activity, activity.getString(R.string.pdf_split));
        LinearLayout.LayoutParams eLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        eLp.setMarginStart(dp(activity, 8));
        extract.setLayoutParams(eLp);
        extract.setOnClickListener(v -> {
            List<Integer> indices = PdfToolsEngine.parsePageRange(input.getText().toString(), totalSlots);
            if (indices.isEmpty()) {
                Toast.makeText(activity,
                        activity.getString(R.string.pdf_split_invalid, totalSlots),
                        Toast.LENGTH_SHORT).show();
                return;
            }
            FoldaUiKit.hapticTap(v);
            dialog.dismiss();
            if (callback != null) callback.onExtract(indices);
        });
        footer.addView(extract);

        root.addView(footer);
        dialog.setContentView(root);
        dialog.show();
    }

    public static void showSearchDialog(
            Activity activity,
            View backdropRoot,
            Uri sourcePdfUri,
            OnSearchHitSelected callback) {
        Dialog dialog = createBlankGlassDialog(activity, backdropRoot);
        AtomicBoolean cancelled = new AtomicBoolean(false);
        dialog.setOnDismissListener(d -> {
            cancelled.set(true);
            FoldaUiKit.setBackdropBlurred(backdropRoot, false);
        });

        LinearLayout root = createDialogCard(activity);
        root.addView(makeDialogTitle(activity, activity.getString(R.string.pdf_search)));

        LinearLayout queryRow = new LinearLayout(activity);
        queryRow.setOrientation(LinearLayout.HORIZONTAL);
        queryRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams qLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qLp.topMargin = dp(activity, 12);
        queryRow.setLayoutParams(qLp);

        EditText input = new EditText(activity);
        input.setBackgroundResource(R.drawable.bg_input);
        input.setHint(R.string.pdf_search_hint);
        input.setHintTextColor(activity.getColor(R.color.text_subtle));
        input.setTextColor(activity.getColor(R.color.text_primary));
        input.setTextSize(14f);
        input.setSingleLine(true);
        int pH = dp(activity, 12);
        int pV = dp(activity, 10);
        input.setPadding(pH, pV, pH, pV);
        input.setMinHeight(dp(activity, 48));
        LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        input.setLayoutParams(iLp);
        queryRow.addView(input);

        TextView goBtn = makePrimaryButton(activity, activity.getString(R.string.pdf_search_go));
        LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gLp.setMarginStart(dp(activity, 8));
        goBtn.setLayoutParams(gLp);
        queryRow.addView(goBtn);
        root.addView(queryRow);

        TextView status = new TextView(activity);
        status.setTextSize(12f);
        status.setTextColor(activity.getColor(R.color.text_subtle));
        status.setFontFeatureSettings("tnum");
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.topMargin = dp(activity, 10);
        status.setLayoutParams(sLp);
        status.setVisibility(View.GONE);
        root.addView(status);

        ScrollView scroll = new ScrollView(activity);
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scLp.topMargin = dp(activity, 8);
        scroll.setLayoutParams(scLp);

        LinearLayout resultsBox = new LinearLayout(activity);
        resultsBox.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(resultsBox);
        root.addView(scroll);

        goBtn.setOnClickListener(v -> {
            String query = input.getText().toString().trim();
            if (query.isEmpty()) return;
            FoldaUiKit.hapticTap(v);
            cancelled.set(false);
            goBtn.setEnabled(false);
            status.setVisibility(View.VISIBLE);
            status.setText("…");
            resultsBox.removeAllViews();

            AsyncTaskRunner.runBackground(() -> {
                try {
                    List<PdfToolsEngine.SearchHit> hits = PdfToolsEngine.searchText(
                            activity, sourcePdfUri, query,
                            (lbl, cur, tot) -> AsyncTaskRunner.runOnMain(
                                    () -> status.setText(cur + " / " + tot)),
                            cancelled);
                    AsyncTaskRunner.runOnMain(() -> {
                        goBtn.setEnabled(true);
                        if (hits.isEmpty()) {
                            status.setText(R.string.pdf_search_none);
                        } else {
                            status.setText(activity.getString(R.string.pdf_search_results, hits.size()));
                            for (PdfToolsEngine.SearchHit hit : hits) {
                                LinearLayout card = new LinearLayout(activity);
                                card.setOrientation(LinearLayout.VERTICAL);
                                card.setBackgroundResource(R.drawable.bg_dialog_item);
                                card.setPadding(dp(activity, 12), dp(activity, 10),
                                        dp(activity, 12), dp(activity, 10));
                                card.setMinimumHeight(dp(activity, 48));
                                card.setClickable(true);
                                card.setFocusable(true);
                                LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.WRAP_CONTENT);
                                cLp.bottomMargin = dp(activity, 6);
                                card.setLayoutParams(cLp);

                                TextView pageLbl = new TextView(activity);
                                pageLbl.setText("Page " + hit.pageOneBased);
                                pageLbl.setTextSize(12f);
                                pageLbl.setFontFeatureSettings("tnum");
                                pageLbl.setTextColor(activity.getColor(R.color.text_primary));
                                FoldaUiKit.applyWeight(pageLbl, 600);
                                card.addView(pageLbl);

                                TextView snip = new TextView(activity);
                                snip.setText(hit.snippet);
                                snip.setTextSize(12.5f);
                                snip.setTextColor(activity.getColor(R.color.text_muted));
                                snip.setMaxLines(2);
                                snip.setEllipsize(TextUtils.TruncateAt.END);
                                card.addView(snip);

                                card.setOnClickListener(item -> {
                                    FoldaUiKit.hapticTap(item);
                                    dialog.dismiss();
                                    if (callback != null) {
                                        callback.onJumpToSourcePage(hit.pageOneBased - 1);
                                    }
                                });
                                resultsBox.addView(card);
                            }
                        }
                    });
                } catch (Exception e) {
                    AsyncTaskRunner.runOnMain(() -> {
                        goBtn.setEnabled(true);
                        status.setText(activity.getString(R.string.action_error, e.getMessage()));
                    });
                }
            });
        });

        LinearLayout footer = new LinearLayout(activity);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.END);
        LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fLp.topMargin = dp(activity, 12);
        footer.setLayoutParams(fLp);

        TextView closeBtn = makeGhostButton(activity, activity.getString(R.string.action_close));
        closeBtn.setOnClickListener(v -> dialog.dismiss());
        footer.addView(closeBtn);
        root.addView(footer);

        dialog.setContentView(root);
        dialog.show();
    }

    public static void showMetadataInspector(
            Activity activity,
            View backdropRoot,
            PdfToolsEngine.PdfMetadata meta,
            Runnable onCleanSave) {
        LinkedHashMap<String, String> rows = new LinkedHashMap<>();
        rows.put(activity.getString(R.string.pdf_meta_doc_title), meta.title);
        rows.put(activity.getString(R.string.pdf_meta_author), meta.author);
        rows.put(activity.getString(R.string.pdf_meta_subject), meta.subject);
        rows.put(activity.getString(R.string.pdf_meta_creator), meta.creator);
        rows.put(activity.getString(R.string.pdf_meta_producer), meta.producer);
        rows.put(activity.getString(R.string.pdf_meta_version), meta.pdfVersion);
        rows.put(activity.getString(R.string.pdf_meta_pages), String.valueOf(meta.pageCount));
        rows.put(activity.getString(R.string.pdf_meta_dimensions), meta.pageDimensions);

        FoldaDialogs.showInfoCard(
                activity,
                backdropRoot,
                activity.getString(R.string.pdf_meta_title),
                rows,
                activity.getString(R.string.pdf_meta_clean_save),
                onCleanSave);
    }

    private static String buildParityRange(int total, boolean odd) {
        StringBuilder sb = new StringBuilder();
        for (int p = 1; p <= total; p++) {
            if ((p % 2 == 1) == odd) {
                if (sb.length() > 0) sb.append(", ");
                sb.append(p);
            }
        }
        return sb.toString();
    }

    private static Dialog createBlankGlassDialog(Activity activity, View backdropRoot) {
        Dialog dialog = new Dialog(activity, R.style.Theme_FoldaDialog);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int screenWidth = activity.getResources().getDisplayMetrics().widthPixels;
            int margin = activity.getResources().getDimensionPixelSize(R.dimen.dialog_margin_horizontal);
            int maxWidth = activity.getResources().getDimensionPixelSize(R.dimen.content_max_width);
            int targetWidth = Math.min(screenWidth - (margin * 2), maxWidth);
            window.setLayout(Math.max(targetWidth, ViewGroup.LayoutParams.WRAP_CONTENT),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        dialog.setOnShowListener(d -> FoldaUiKit.setBackdropBlurred(backdropRoot, true));
        dialog.setOnDismissListener(d -> FoldaUiKit.setBackdropBlurred(backdropRoot, false));
        return dialog;
    }

    private static LinearLayout createDialogCard(Activity activity) {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_dialog_surface);
        card.setElevation(activity.getResources().getDimension(R.dimen.elevation_dialog));
        int pad = activity.getResources().getDimensionPixelSize(R.dimen.dialog_padding);
        card.setPadding(pad, pad, pad, pad);
        return card;
    }

    private static TextView makeDialogTitle(Activity activity, String text) {
        TextView tv = new TextView(activity);
        tv.setText(text);
        tv.setTextSize(18f);
        tv.setTextColor(activity.getColor(R.color.text_primary));
        FoldaUiKit.applyWeight(tv, 600);
        return tv;
    }

    private static TextView makeSectionLabel(Activity activity, String text) {
        TextView tv = new TextView(activity);
        tv.setText(text);
        tv.setTextSize(11f);
        tv.setAllCaps(true);
        tv.setLetterSpacing(0.08f);
        tv.setTextColor(activity.getColor(R.color.text_muted));
        FoldaUiKit.applyWeight(tv, 600);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(activity, 14);
        lp.bottomMargin = dp(activity, 6);
        tv.setLayoutParams(lp);
        return tv;
    }

    private static LinearLayout makeChipRow(Activity activity) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(activity, 8);
        row.setLayoutParams(lp);
        return row;
    }

    private static void addRowChips(Activity activity, LinearLayout row, TextView... chips) {
        for (int i = 0; i < chips.length; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.setMarginStart(dp(activity, 6));
            chips[i].setLayoutParams(lp);
            row.addView(chips[i]);
        }
    }

    private static TextView makeSelectableChip(Activity activity, String label) {
        TextView tv = new TextView(activity);
        tv.setText(label);
        tv.setTextSize(12f);
        tv.setGravity(Gravity.CENTER);
        tv.setMinHeight(dp(activity, 48));
        tv.setPadding(dp(activity, 8), 0, dp(activity, 8), 0);
        tv.setClickable(true);
        tv.setFocusable(true);
        tv.setSingleLine(true);
        FoldaUiKit.applyWeight(tv, 500);
        return tv;
    }

    private static void styleChip(Activity activity, TextView tv, boolean active) {
        tv.setBackgroundResource(active ? R.drawable.bg_chip_active : R.drawable.bg_chip_inactive);
        tv.setTextColor(activity.getColor(active ? R.color.chip_active_text : R.color.text_secondary));
        FoldaUiKit.applyWeight(tv, active ? 600 : 500);
    }

    private static TextView makeCompactChip(Activity activity, String label) {
        TextView tv = new TextView(activity);
        tv.setText(label);
        tv.setTextSize(13f);
        tv.setGravity(Gravity.CENTER);
        tv.setMinWidth(dp(activity, 48));
        tv.setMinHeight(dp(activity, 48));
        tv.setBackgroundResource(R.drawable.bg_chip_inactive);
        tv.setTextColor(activity.getColor(R.color.text_secondary));
        tv.setClickable(true);
        tv.setFocusable(true);
        FoldaUiKit.applyWeight(tv, 600);
        return tv;
    }

    private static TextView makePrimaryButton(Activity activity, String label) {
        TextView tv = new TextView(activity);
        tv.setText(label);
        tv.setTextSize(13f);
        tv.setGravity(Gravity.CENTER);
        tv.setMinHeight(dp(activity, 48));
        tv.setPadding(dp(activity, 16), 0, dp(activity, 16), 0);
        tv.setBackgroundResource(R.drawable.bg_button_primary_small);
        tv.setTextColor(activity.getColor(R.color.accent_foreground));
        tv.setClickable(true);
        tv.setFocusable(true);
        FoldaUiKit.applyWeight(tv, 600);
        return tv;
    }

    private static TextView makeGhostButton(Activity activity, String label) {
        TextView tv = new TextView(activity);
        tv.setText(label);
        tv.setTextSize(13f);
        tv.setGravity(Gravity.CENTER);
        tv.setMinHeight(dp(activity, 48));
        tv.setPadding(dp(activity, 14), 0, dp(activity, 14), 0);
        tv.setBackgroundResource(R.drawable.bg_button_ghost_plain);
        tv.setTextColor(activity.getColor(R.color.text_secondary));
        tv.setClickable(true);
        tv.setFocusable(true);
        FoldaUiKit.applyWeight(tv, 500);
        return tv;
    }

    private static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
