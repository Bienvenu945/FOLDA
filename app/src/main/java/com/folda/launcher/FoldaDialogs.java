package com.folda.launcher;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Custom floating dialogs for FOLDA v2.0.0.
 * Consistent surface styling, responsive max-width sizing, Manrope variable weights,
 * optional API 31+ backdrop blur, and 81-language RTL-aware picker.
 */
public final class FoldaDialogs {
    public interface OnShortcutSubmitted {
        void onSubmit(String label, String path);
    }

    public interface OnRenameSubmitted {
        void onRename(String newLabel);
    }

    public interface OnTextSubmitted {
        void onSubmit(String value);
    }

    public interface OnLocaleSelected {
        void onSelect(String localeTag);
    }

    public interface OnThemeSelected {
        void onSelect(String themeMode);
    }

    public static final class ProgressHandle {
        private final Dialog dialog;
        private final ProgressBar bar;
        private final TextView detail;
        public final AtomicBoolean cancelled;

        ProgressHandle(Dialog dialog, ProgressBar bar, TextView detail, AtomicBoolean cancelled) {
            this.dialog = dialog;
            this.bar = bar;
            this.detail = detail;
            this.cancelled = cancelled;
        }

        public void update(String label, int current, int total) {
            AsyncTaskRunner.runOnMain(() -> {
                if (total > 0) {
                    bar.setIndeterminate(false);
                    bar.setMax(total);
                    bar.setProgress(Math.min(current, total));
                    detail.setText(label + "  (" + current + "/" + total + ")");
                } else {
                    bar.setIndeterminate(true);
                    detail.setText(label);
                }
            });
        }

        public void dismiss() {
            AsyncTaskRunner.runOnMain(() -> {
                try {
                    if (dialog.isShowing()) dialog.dismiss();
                } catch (Exception ignored) {
                }
            });
        }
    }

    private FoldaDialogs() {}

    public static Dialog createGlassDialog(Activity activity, View backdropRoot, int layoutRes) {
        Dialog dialog = new Dialog(activity, R.style.Theme_FoldaDialog);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        View content = LayoutInflater.from(activity).inflate(layoutRes, null, false);
        dialog.setContentView(content);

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

    public static void showConfirmDialog(
            Activity activity,
            View backdropRoot,
            String titleText,
            String messageText,
            String confirmText,
            boolean danger,
            Runnable onConfirm) {
        Dialog dialog = createGlassDialog(activity, backdropRoot, R.layout.dialog_generic_prompt);
        TextView title = dialog.findViewById(R.id.prompt_title);
        TextView msg = dialog.findViewById(R.id.prompt_message);
        TextView cancel = dialog.findViewById(R.id.prompt_btn_cancel);
        TextView confirm = dialog.findViewById(R.id.prompt_btn_confirm);

        title.setText(titleText);
        FoldaUiKit.applyWeight(title, 600);
        if (messageText != null && !messageText.isEmpty()) {
            msg.setText(messageText);
            msg.setVisibility(View.VISIBLE);
        }
        confirm.setText(confirmText);
        if (danger) {
            confirm.setBackgroundResource(R.drawable.bg_button_danger);
            confirm.setTextColor(activity.getColor(R.color.danger_text));
        }
        FoldaUiKit.applyWeight(confirm, 600);
        FoldaUiKit.applyWeight(cancel, 500);

        cancel.setOnClickListener(v -> dialog.dismiss());
        confirm.setOnClickListener(v -> {
            FoldaUiKit.hapticTap(v);
            dialog.dismiss();
            if (onConfirm != null) onConfirm.run();
        });
        dialog.show();
    }

    public static void showTextPrompt(
            Activity activity,
            View backdropRoot,
            String titleText,
            String hintText,
            String initialValue,
            String confirmText,
            OnTextSubmitted callback) {
        Dialog dialog = createGlassDialog(activity, backdropRoot, R.layout.dialog_generic_prompt);
        TextView title = dialog.findViewById(R.id.prompt_title);
        EditText input = dialog.findViewById(R.id.prompt_input);
        TextView cancel = dialog.findViewById(R.id.prompt_btn_cancel);
        TextView confirm = dialog.findViewById(R.id.prompt_btn_confirm);

        title.setText(titleText);
        FoldaUiKit.applyWeight(title, 600);
        input.setVisibility(View.VISIBLE);
        input.setHint(hintText);
        if (initialValue != null && !initialValue.isEmpty()) {
            input.setText(initialValue);
            input.setSelection(initialValue.length());
        }
        confirm.setText(confirmText);
        FoldaUiKit.applyWeight(confirm, 600);
        FoldaUiKit.applyWeight(cancel, 500);

        cancel.setOnClickListener(v -> dialog.dismiss());
        confirm.setOnClickListener(v -> {
            String value = input.getText().toString().trim();
            if (!value.isEmpty()) {
                FoldaUiKit.hapticTap(v);
                dialog.dismiss();
                if (callback != null) callback.onSubmit(value);
            }
        });
        dialog.show();
    }

    public static ProgressHandle showProgress(
            Activity activity,
            View backdropRoot,
            String titleText,
            String initialDetail) {
        AtomicBoolean cancelled = new AtomicBoolean(false);
        Dialog dialog = createGlassDialog(activity, backdropRoot, R.layout.dialog_progress);
        dialog.setCancelable(false);
        TextView title = dialog.findViewById(R.id.progress_title);
        ProgressBar bar = dialog.findViewById(R.id.progress_bar);
        TextView detail = dialog.findViewById(R.id.progress_detail);
        TextView cancelBtn = dialog.findViewById(R.id.progress_btn_cancel);

        title.setText(titleText);
        FoldaUiKit.applyWeight(title, 600);
        detail.setText(initialDetail == null ? "" : initialDetail);
        FoldaUiKit.applyWeight(cancelBtn, 500);

        cancelBtn.setOnClickListener(v -> {
            cancelled.set(true);
            detail.setText(R.string.action_cancelled);
            cancelBtn.setEnabled(false);
        });
        dialog.show();
        return new ProgressHandle(dialog, bar, detail, cancelled);
    }

    public static void showInfoCard(
            Activity activity,
            View backdropRoot,
            String titleText,
            LinkedHashMap<String, String> rows,
            String secondaryLabel,
            Runnable secondaryAction) {
        Dialog dialog = createGlassDialog(activity, backdropRoot, R.layout.dialog_info_card);
        TextView title = dialog.findViewById(R.id.info_title);
        LinearLayout rowsContainer = dialog.findViewById(R.id.info_rows);
        TextView secondaryBtn = dialog.findViewById(R.id.info_btn_secondary);
        TextView closeBtn = dialog.findViewById(R.id.info_btn_close);

        title.setText(titleText);
        FoldaUiKit.applyWeight(title, 600);
        FoldaUiKit.applyWeight(closeBtn, 600);

        int idx = 0;
        for (Map.Entry<String, String> entry : rows.entrySet()) {
            LinearLayout item = new LinearLayout(activity);
            item.setOrientation(LinearLayout.VERTICAL);
            int padV = FoldaUiKit.dp(rowsContainer, 8);
            item.setPadding(0, padV, 0, padV);

            TextView k = new TextView(activity);
            k.setText(entry.getKey());
            k.setTextSize(11f);
            k.setTextColor(activity.getColor(R.color.text_subtle));
            FoldaUiKit.applyWeight(k, 600);
            item.addView(k);

            TextView v = new TextView(activity);
            v.setText(entry.getValue());
            v.setTextSize(13f);
            v.setTextColor(activity.getColor(R.color.text_primary));
            v.setTextIsSelectable(true);
            v.setFontFeatureSettings("tnum");
            v.setPadding(0, FoldaUiKit.dp(rowsContainer, 2), 0, 0);
            item.addView(v);

            rowsContainer.addView(item);
            if (idx < rows.size() - 1) {
                View divider = new View(activity);
                divider.setLayoutParams(new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        activity.getResources().getDimensionPixelSize(R.dimen.stroke_hairline)));
                divider.setBackgroundResource(R.drawable.bg_divider_gradient);
                rowsContainer.addView(divider);
            }
            idx++;
        }

        if (secondaryLabel != null && secondaryAction != null) {
            secondaryBtn.setText(secondaryLabel);
            secondaryBtn.setVisibility(View.VISIBLE);
            FoldaUiKit.applyWeight(secondaryBtn, 500);
            secondaryBtn.setOnClickListener(v -> {
                FoldaUiKit.hapticTap(v);
                secondaryAction.run();
            });
        }
        closeBtn.setOnClickListener(v -> dialog.dismiss());
        dialog.show();
    }

    public static void showAddShortcut(Activity activity, View backdropRoot, OnShortcutSubmitted callback) {
        showAddShortcut(activity, backdropRoot, "", "", callback);
    }

    public static void showAddShortcut(
            Activity activity,
            View backdropRoot,
            String prefillLabel,
            String prefillPath,
            OnShortcutSubmitted callback) {
        Dialog dialog = createGlassDialog(activity, backdropRoot, R.layout.dialog_shortcut_form);
        TextView title = dialog.findViewById(R.id.dialog_title);
        EditText nameInput = dialog.findViewById(R.id.input_name);
        EditText pathInput = dialog.findViewById(R.id.input_path);
        TextView errorView = dialog.findViewById(R.id.input_error);
        TextView cancelBtn = dialog.findViewById(R.id.btn_cancel);
        TextView saveBtn = dialog.findViewById(R.id.btn_save);

        if (prefillLabel != null && !prefillLabel.isEmpty()) {
            nameInput.setText(prefillLabel);
            nameInput.setSelection(prefillLabel.length());
        }
        if (prefillPath != null && !prefillPath.isEmpty()) {
            pathInput.setText(prefillPath);
            pathInput.setSelection(prefillPath.length());
        }

        title.setText(R.string.shortcut_add_title);
        FoldaUiKit.applyWeight(title, 600);
        FoldaUiKit.applyWeight(saveBtn, 600);
        FoldaUiKit.applyWeight(cancelBtn, 500);

        pathInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void afterTextChanged(Editable s) {}
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (errorView.getVisibility() == View.VISIBLE) {
                    errorView.setVisibility(View.GONE);
                }
            }
        });

        cancelBtn.setOnClickListener(v -> dialog.dismiss());
        saveBtn.setOnClickListener(v -> {
            String path = MainActivity.sanitizeFolderPath(pathInput.getText().toString());
            if (path == null) {
                errorView.setVisibility(View.VISIBLE);
                return;
            }
            String label = nameInput.getText().toString().trim();
            if (label.isEmpty()) {
                int slash = path.lastIndexOf('/');
                label = slash >= 0 ? path.substring(slash + 1) : path;
            }
            FoldaUiKit.hapticTap(v);
            callback.onSubmit(label, path);
            dialog.dismiss();
        });

        dialog.show();
    }

    public static void showManageShortcut(
            Activity activity,
            View backdropRoot,
            String currentLabel,
            String currentPath,
            Runnable onRenameClick,
            Runnable onDeleteClick) {
        Dialog dialog = createGlassDialog(activity, backdropRoot, R.layout.dialog_manage_shortcut);
        TextView title = dialog.findViewById(R.id.manage_title);
        TextView pathBadge = dialog.findViewById(R.id.manage_path);
        TextView renameLabel = dialog.findViewById(R.id.label_rename);
        TextView deleteLabel = dialog.findViewById(R.id.label_delete);
        TextView closeBtn = dialog.findViewById(R.id.btn_close);

        title.setText(currentLabel);
        pathBadge.setText(currentPath);
        FoldaUiKit.applyWeight(title, 600);
        FoldaUiKit.applyWeight(renameLabel, 500);
        FoldaUiKit.applyWeight(deleteLabel, 500);
        FoldaUiKit.applyWeight(closeBtn, 500);

        dialog.findViewById(R.id.btn_rename).setOnClickListener(v -> {
            dialog.dismiss();
            onRenameClick.run();
        });
        dialog.findViewById(R.id.btn_delete).setOnClickListener(v -> {
            FoldaUiKit.hapticTap(v);
            dialog.dismiss();
            onDeleteClick.run();
        });
        closeBtn.setOnClickListener(v -> dialog.dismiss());
        dialog.show();
    }

    public static void showRenameShortcut(
            Activity activity,
            View backdropRoot,
            String currentLabel,
            OnRenameSubmitted callback) {
        showTextPrompt(
                activity,
                backdropRoot,
                activity.getString(R.string.action_rename),
                activity.getString(R.string.shortcut_name_hint),
                currentLabel,
                activity.getString(R.string.action_save),
                callback::onRename);
    }

    private static final class LocaleOption {
        final String nativeName;
        final String englishName;
        final String tag;
        final boolean isRtl;

        LocaleOption(String nativeName, String englishName, String tag, boolean isRtl) {
            this.nativeName = nativeName;
            this.englishName = englishName;
            this.tag = tag;
            this.isRtl = isRtl;
        }
    }

    private static boolean isRtlTag(String tag) {
        String low = tag.toLowerCase(Locale.ROOT);
        return low.equals("ar") || low.equals("he") || low.equals("iw")
                || low.equals("fa") || low.equals("ur") || low.startsWith("ar-")
                || low.startsWith("fa-") || low.startsWith("ur-");
    }

    public static void showLanguagePicker(
            Activity activity,
            View backdropRoot,
            String[] supportedLocales,
            String activeTag,
            OnLocaleSelected callback) {
        List<LocaleOption> allOptions = new ArrayList<>(supportedLocales.length);
        for (String tag : supportedLocales) {
            Locale loc = Locale.forLanguageTag(tag);
            String nativeName = loc.getDisplayName(loc);
            if (!nativeName.isEmpty()) {
                nativeName = nativeName.substring(0, 1).toUpperCase(loc) + nativeName.substring(1);
            }
            String englishName = loc.getDisplayName(Locale.ENGLISH);
            allOptions.add(new LocaleOption(nativeName, englishName, tag, isRtlTag(tag)));
        }

        Dialog dialog = createGlassDialog(activity, backdropRoot, R.layout.dialog_language_picker);
        TextView title = dialog.findViewById(R.id.lang_title);
        TextView countBadge = dialog.findViewById(R.id.lang_count_badge);
        EditText search = dialog.findViewById(R.id.lang_search);
        ListView listView = dialog.findViewById(R.id.lang_list);
        TextView autoBtn = dialog.findViewById(R.id.btn_lang_auto);
        TextView closeBtn = dialog.findViewById(R.id.btn_lang_close);

        FoldaUiKit.applyWeight(title, 600);
        FoldaUiKit.applyWeight(autoBtn, 500);
        FoldaUiKit.applyWeight(closeBtn, 600);
        countBadge.setText(String.valueOf(allOptions.size()));

        List<LocaleOption> filtered = new ArrayList<>(allOptions);
        LayoutInflater inflater = LayoutInflater.from(activity);
        BaseAdapter adapter = new BaseAdapter() {
            @Override public int getCount() { return filtered.size(); }
            @Override public LocaleOption getItem(int position) { return filtered.get(position); }
            @Override public long getItemId(int position) { return position; }

            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                View row = convertView != null
                        ? convertView
                        : inflater.inflate(R.layout.item_language_row, parent, false);
                LocaleOption item = filtered.get(position);
                TextView name = row.findViewById(R.id.lang_row_name);
                TextView english = row.findViewById(R.id.lang_row_english);
                TextView rtlBadge = row.findViewById(R.id.lang_row_rtl);
                TextView tag = row.findViewById(R.id.lang_row_tag);
                ImageView check = row.findViewById(R.id.lang_row_check);

                name.setText(item.nativeName);
                english.setText(item.englishName);
                english.setVisibility(item.englishName.equalsIgnoreCase(item.nativeName) ? View.GONE : View.VISIBLE);
                rtlBadge.setVisibility(item.isRtl ? View.VISIBLE : View.GONE);
                tag.setText(item.tag.toUpperCase(Locale.ROOT));
                boolean isSelected = activeTag != null && activeTag.equalsIgnoreCase(item.tag);
                check.setVisibility(isSelected ? View.VISIBLE : View.GONE);
                FoldaUiKit.applyWeight(name, isSelected ? 600 : 500);
                return row;
            }
        };
        listView.setAdapter(adapter);

        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void afterTextChanged(Editable s) {}
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                String q = ExplorerFilterEngine.normalize(s.toString().trim());
                filtered.clear();
                for (LocaleOption opt : allOptions) {
                    if (q.isEmpty()
                            || ExplorerFilterEngine.normalize(opt.nativeName).contains(q)
                            || ExplorerFilterEngine.normalize(opt.englishName).contains(q)
                            || ExplorerFilterEngine.normalize(opt.tag).contains(q)) {
                        filtered.add(opt);
                    }
                }
                countBadge.setText(String.valueOf(filtered.size()));
                adapter.notifyDataSetChanged();
            }
        });

        listView.setOnItemClickListener((parent, view, position, id) -> {
            FoldaUiKit.hapticTap(view);
            LocaleOption chosen = filtered.get(position);
            dialog.dismiss();
            callback.onSelect(chosen.tag);
        });

        autoBtn.setOnClickListener(v -> {
            FoldaUiKit.hapticTap(v);
            dialog.dismiss();
            callback.onSelect("");
        });
        closeBtn.setOnClickListener(v -> dialog.dismiss());
        dialog.show();
    }

    public static void showThemePicker(
            Activity activity,
            View backdropRoot,
            String activeMode,
            OnThemeSelected callback) {
        Dialog dialog = createGlassDialog(activity, backdropRoot, R.layout.dialog_theme_picker);
        TextView title = dialog.findViewById(R.id.theme_dialog_title);
        TextView closeBtn = dialog.findViewById(R.id.btn_theme_close);

        FoldaUiKit.applyWeight(title, 600);
        FoldaUiKit.applyWeight(dialog.findViewById(R.id.label_theme_system),
                PrefsStore.THEME_SYSTEM.equals(activeMode) ? 600 : 500);
        FoldaUiKit.applyWeight(dialog.findViewById(R.id.label_theme_dark),
                PrefsStore.THEME_DARK.equals(activeMode) ? 600 : 500);
        FoldaUiKit.applyWeight(dialog.findViewById(R.id.label_theme_light),
                PrefsStore.THEME_LIGHT.equals(activeMode) ? 600 : 500);
        FoldaUiKit.applyWeight(closeBtn, 500);

        dialog.findViewById(R.id.check_theme_system)
                .setVisibility(PrefsStore.THEME_SYSTEM.equals(activeMode) ? View.VISIBLE : View.GONE);
        dialog.findViewById(R.id.check_theme_dark)
                .setVisibility(PrefsStore.THEME_DARK.equals(activeMode) ? View.VISIBLE : View.GONE);
        dialog.findViewById(R.id.check_theme_light)
                .setVisibility(PrefsStore.THEME_LIGHT.equals(activeMode) ? View.VISIBLE : View.GONE);

        dialog.findViewById(R.id.option_theme_system).setOnClickListener(v -> {
            FoldaUiKit.hapticTap(v);
            dialog.dismiss();
            if (!PrefsStore.THEME_SYSTEM.equals(activeMode)) {
                callback.onSelect(PrefsStore.THEME_SYSTEM);
            }
        });
        dialog.findViewById(R.id.option_theme_dark).setOnClickListener(v -> {
            FoldaUiKit.hapticTap(v);
            dialog.dismiss();
            if (!PrefsStore.THEME_DARK.equals(activeMode)) {
                callback.onSelect(PrefsStore.THEME_DARK);
            }
        });
        dialog.findViewById(R.id.option_theme_light).setOnClickListener(v -> {
            FoldaUiKit.hapticTap(v);
            dialog.dismiss();
            if (!PrefsStore.THEME_LIGHT.equals(activeMode)) {
                callback.onSelect(PrefsStore.THEME_LIGHT);
            }
        });
        closeBtn.setOnClickListener(v -> dialog.dismiss());
        dialog.show();
    }

    public static void showAbout(Activity activity, View backdropRoot, String githubUrl) {
        Dialog dialog = createGlassDialog(activity, backdropRoot, R.layout.dialog_about);
        TextView title = dialog.findViewById(R.id.about_title);
        TextView versionBadge = dialog.findViewById(R.id.about_version_badge);
        TextView version = dialog.findViewById(R.id.about_version);
        TextView author = dialog.findViewById(R.id.about_author);
        TextView closeBtn = dialog.findViewById(R.id.btn_about_close);
        TextView githubLabel = dialog.findViewById(R.id.label_about_github);

        FoldaUiKit.applyWeight(title, 700);
        FoldaUiKit.applyWeight(closeBtn, 500);
        FoldaUiKit.applyWeight(githubLabel, 600);

        versionBadge.setText("v" + BuildConfig.VERSION_NAME);
        version.setText(activity.getString(R.string.about_version_label, BuildConfig.VERSION_NAME));
        author.setText(activity.getString(R.string.about_author_label,
                activity.getString(R.string.hub_author)));

        closeBtn.setOnClickListener(v -> dialog.dismiss());
        dialog.findViewById(R.id.btn_about_github).setOnClickListener(v -> {
            FoldaUiKit.hapticTap(v);
            try {
                activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(githubUrl)));
            } catch (Exception ignored) {
            }
            dialog.dismiss();
        });
        dialog.show();
    }
}
