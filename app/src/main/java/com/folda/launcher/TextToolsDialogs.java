package com.folda.launcher;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/**
 * Glass dialogs for Text & Code Studio:
 * - Text & Code Tools menu (Sort, Dedupe, Trim, Number, Case, Minify, Base64, URL)
 * - Editor & File Settings (Font size 11-18sp, Language override, EOL LF/CRLF, Encoding, Stats)
 */
public final class TextToolsDialogs {
    public interface OnTransformSelected {
        void onTransform(TextStudioEngine.TransformType type);
    }

    public interface OnSettingsChanged {
        void onFontSize(int sp);
        void onLanguage(TextStudioEngine.Language lang);
        void onEol(String eol);
        void onCharset(Charset charset, String label);
    }

    private TextToolsDialogs() {}

    public static void showTransformsDialog(
            Activity activity,
            View backdropRoot,
            OnTransformSelected onTransform,
            Runnable onMinify) {
        Dialog dialog = createBlankGlassDialog(activity, backdropRoot);
        LinearLayout root = createDialogCard(activity);
        root.addView(makeDialogTitle(activity, activity.getString(R.string.editor_transforms_title)));

        ScrollView scroll = new ScrollView(activity);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.topMargin = dp(activity, 10);
        scroll.setLayoutParams(sLp);

        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        root.addView(scroll);

        addActionRow(activity, list, activity.getString(R.string.editor_tx_minify), () -> {
            dialog.dismiss();
            if (onMinify != null) onMinify.run();
        });
        addTransformRow(activity, list, dialog, R.string.editor_tx_sort_asc,
                TextStudioEngine.TransformType.SORT_ASC, onTransform);
        addTransformRow(activity, list, dialog, R.string.editor_tx_sort_desc,
                TextStudioEngine.TransformType.SORT_DESC, onTransform);
        addTransformRow(activity, list, dialog, R.string.editor_tx_dedupe,
                TextStudioEngine.TransformType.DEDUPE_LINES, onTransform);
        addTransformRow(activity, list, dialog, R.string.editor_tx_trim,
                TextStudioEngine.TransformType.TRIM_TRAILING, onTransform);
        addTransformRow(activity, list, dialog, R.string.editor_tx_number,
                TextStudioEngine.TransformType.NUMBER_LINES, onTransform);
        addTransformRow(activity, list, dialog, R.string.editor_tx_upper,
                TextStudioEngine.TransformType.UPPERCASE, onTransform);
        addTransformRow(activity, list, dialog, R.string.editor_tx_lower,
                TextStudioEngine.TransformType.LOWERCASE, onTransform);
        addTransformRow(activity, list, dialog, R.string.editor_tx_title,
                TextStudioEngine.TransformType.TITLE_CASE, onTransform);
        addTransformRow(activity, list, dialog, R.string.editor_tx_b64_enc,
                TextStudioEngine.TransformType.BASE64_ENCODE, onTransform);
        addTransformRow(activity, list, dialog, R.string.editor_tx_b64_dec,
                TextStudioEngine.TransformType.BASE64_DECODE, onTransform);
        addTransformRow(activity, list, dialog, R.string.editor_tx_url_enc,
                TextStudioEngine.TransformType.URL_ENCODE, onTransform);
        addTransformRow(activity, list, dialog, R.string.editor_tx_url_dec,
                TextStudioEngine.TransformType.URL_DECODE, onTransform);

        TextView close = makeGhostButton(activity, activity.getString(R.string.action_close));
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cLp.topMargin = dp(activity, 10);
        close.setLayoutParams(cLp);
        close.setOnClickListener(v -> dialog.dismiss());
        root.addView(close);

        dialog.setContentView(root);
        dialog.show();
    }

    public static void showSettingsDialog(
            Activity activity,
            View backdropRoot,
            int currentFontSp,
            TextStudioEngine.Language currentLang,
            String currentEol,
            String currentCharsetLabel,
            String statsLine,
            OnSettingsChanged callback) {
        Dialog dialog = createBlankGlassDialog(activity, backdropRoot);
        LinearLayout root = createDialogCard(activity);
        root.addView(makeDialogTitle(activity, activity.getString(R.string.editor_info_title)));

        // Stats summary card
        TextView statsLbl = makeSectionLabel(activity, activity.getString(R.string.editor_stats_lbl));
        root.addView(statsLbl);
        TextView statsVal = new TextView(activity);
        statsVal.setText(statsLine);
        statsVal.setTextSize(13f);
        statsVal.setFontFeatureSettings("tnum");
        statsVal.setTextColor(activity.getColor(R.color.text_primary));
        root.addView(statsVal);

        // Font size row
        root.addView(makeSectionLabel(activity, activity.getString(R.string.editor_font_size_lbl)));
        LinearLayout fontRow = makeChipRow(activity);
        int[] sizes = {11, 13, 15, 17};
        TextView[] fontChips = new TextView[sizes.length];
        for (int i = 0; i < sizes.length; i++) {
            final int sp = sizes[i];
            fontChips[i] = makeSelectableChip(activity, sp + "sp");
            styleChip(activity, fontChips[i], currentFontSp == sp);
            fontChips[i].setOnClickListener(v -> {
                FoldaUiKit.hapticTap(v);
                for (int j = 0; j < sizes.length; j++) {
                    styleChip(activity, fontChips[j], sizes[j] == sp);
                }
                if (callback != null) callback.onFontSize(sp);
            });
        }
        addRowChips(activity, fontRow, fontChips);
        root.addView(fontRow);

        // Syntax override row
        root.addView(makeSectionLabel(activity, activity.getString(R.string.editor_lang_lbl)));
        LinearLayout langRow = makeChipRow(activity);
        TextStudioEngine.Language[] langs = {
                TextStudioEngine.Language.PLAIN,
                TextStudioEngine.Language.JSON,
                TextStudioEngine.Language.XML,
                TextStudioEngine.Language.MARKDOWN,
                TextStudioEngine.Language.CODE
        };
        TextView[] langChips = new TextView[langs.length];
        for (int i = 0; i < langs.length; i++) {
            final TextStudioEngine.Language l = langs[i];
            langChips[i] = makeSelectableChip(activity, l.label);
            styleChip(activity, langChips[i], currentLang == l);
            langChips[i].setOnClickListener(v -> {
                FoldaUiKit.hapticTap(v);
                for (int j = 0; j < langs.length; j++) {
                    styleChip(activity, langChips[j], langs[j] == l);
                }
                if (callback != null) callback.onLanguage(l);
            });
        }
        addRowChips(activity, langRow, langChips);
        root.addView(langRow);

        // EOL row
        root.addView(makeSectionLabel(activity, activity.getString(R.string.editor_eol_lbl)));
        LinearLayout eolRow = makeChipRow(activity);
        TextView lfChip = makeSelectableChip(activity, "LF (\\n)");
        TextView crlfChip = makeSelectableChip(activity, "CRLF (\\r\\n)");
        boolean isCrlf = "\r\n".equals(currentEol);
        styleChip(activity, lfChip, !isCrlf);
        styleChip(activity, crlfChip, isCrlf);
        lfChip.setOnClickListener(v -> {
            FoldaUiKit.hapticTap(v);
            styleChip(activity, lfChip, true);
            styleChip(activity, crlfChip, false);
            if (callback != null) callback.onEol("\n");
        });
        crlfChip.setOnClickListener(v -> {
            FoldaUiKit.hapticTap(v);
            styleChip(activity, lfChip, false);
            styleChip(activity, crlfChip, true);
            if (callback != null) callback.onEol("\r\n");
        });
        addRowChips(activity, eolRow, lfChip, crlfChip);
        root.addView(eolRow);

        // Encoding row
        root.addView(makeSectionLabel(activity, activity.getString(R.string.editor_encoding_lbl)));
        LinearLayout encRow = makeChipRow(activity);
        TextView utf8 = makeSelectableChip(activity, "UTF-8");
        TextView utf16 = makeSelectableChip(activity, "UTF-16");
        TextView latin = makeSelectableChip(activity, "ISO-8859-1");
        styleChip(activity, utf8, currentCharsetLabel.contains("UTF-8"));
        styleChip(activity, utf16, currentCharsetLabel.contains("UTF-16"));
        styleChip(activity, latin, currentCharsetLabel.contains("ISO"));
        utf8.setOnClickListener(v -> {
            FoldaUiKit.hapticTap(v);
            styleChip(activity, utf8, true);
            styleChip(activity, utf16, false);
            styleChip(activity, latin, false);
            if (callback != null) callback.onCharset(StandardCharsets.UTF_8, "UTF-8");
        });
        utf16.setOnClickListener(v -> {
            FoldaUiKit.hapticTap(v);
            styleChip(activity, utf8, false);
            styleChip(activity, utf16, true);
            styleChip(activity, latin, false);
            if (callback != null) callback.onCharset(StandardCharsets.UTF_16LE, "UTF-16 LE");
        });
        latin.setOnClickListener(v -> {
            FoldaUiKit.hapticTap(v);
            styleChip(activity, utf8, false);
            styleChip(activity, utf16, false);
            styleChip(activity, latin, true);
            if (callback != null) callback.onCharset(StandardCharsets.ISO_8859_1, "ISO-8859-1");
        });
        addRowChips(activity, encRow, utf8, utf16, latin);
        root.addView(encRow);

        TextView close = makePrimaryButton(activity, activity.getString(R.string.action_close));
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cLp.topMargin = dp(activity, 16);
        close.setLayoutParams(cLp);
        close.setOnClickListener(v -> dialog.dismiss());
        root.addView(close);

        dialog.setContentView(root);
        dialog.show();
    }

    private static void addTransformRow(
            Activity activity, LinearLayout parent, Dialog dialog,
            int labelRes, TextStudioEngine.TransformType type, OnTransformSelected cb) {
        addActionRow(activity, parent, activity.getString(labelRes), () -> {
            dialog.dismiss();
            if (cb != null) cb.onTransform(type);
        });
    }

    private static void addActionRow(Activity activity, LinearLayout parent, String label, Runnable onClick) {
        TextView row = new TextView(activity);
        row.setText(label);
        row.setTextSize(14f);
        row.setTextColor(activity.getColor(R.color.text_primary));
        row.setBackgroundResource(R.drawable.bg_dialog_item);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setSingleLine(true);
        row.setEllipsize(TextUtils.TruncateAt.END);
        row.setMinimumHeight(dp(activity, 48));
        row.setPadding(dp(activity, 14), dp(activity, 10), dp(activity, 14), dp(activity, 10));
        row.setClickable(true);
        row.setFocusable(true);
        FoldaUiKit.applyWeight(row, 500);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(activity, 6);
        row.setLayoutParams(lp);
        row.setOnClickListener(v -> {
            FoldaUiKit.hapticTap(v);
            onClick.run();
        });
        parent.addView(row);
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
        lp.topMargin = dp(activity, 12);
        lp.bottomMargin = dp(activity, 6);
        tv.setLayoutParams(lp);
        return tv;
    }

    private static LinearLayout makeChipRow(Activity activity) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private static void addRowChips(Activity activity, LinearLayout row, TextView... chips) {
        for (int i = 0; i < chips.length; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.setMarginStart(dp(activity, 5));
            chips[i].setLayoutParams(lp);
            row.addView(chips[i]);
        }
    }

    private static TextView makeSelectableChip(Activity activity, String label) {
        TextView tv = new TextView(activity);
        tv.setText(label);
        tv.setTextSize(11.5f);
        tv.setGravity(Gravity.CENTER);
        tv.setMinHeight(dp(activity, 48));
        tv.setPadding(dp(activity, 4), 0, dp(activity, 4), 0);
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
