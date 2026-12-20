package com.folda.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Space;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Minimalist FOLDA Home screen: storage launch, system & custom shortcuts, recents, 81-language picker, and About dialog. */
public final class HomeActivity extends Activity {
    private static final String GITHUB_URL = "https://github.com/Bienvenu945/documentsui-shortcut";

    private static final String[] SUPPORTED_LOCALES = {
            "af", "am", "ar", "as", "az", "be", "bg", "bn", "bs", "ca", "cs", "da", "de",
            "el", "en", "es", "et", "eu", "fa", "fi", "fil", "fr", "fr-CA", "ga", "gl", "gu",
            "he", "hi", "hr", "hu", "hy", "id", "is", "it", "ja", "ka", "kk", "km", "kn",
            "ko", "ky", "lo", "lt", "lv", "mk", "ml", "mn", "mr", "ms", "my", "nb", "ne",
            "nl", "or", "pa", "pl", "pt-BR", "pt-PT", "ro", "ru", "si", "sk", "sl", "sq",
            "sr", "sr-Latn", "sv", "sw", "ta", "te", "th", "tr", "uk", "ur", "uz", "vi",
            "zh", "zh-CN", "zh-HK", "zh-TW", "zu"
    };

    private static final class ShortcutDisplay {
        final String label;
        final String folderPath;
        final int iconRes;
        final boolean isCustom;
        final int customIndex;

        ShortcutDisplay(String label, String folderPath, int iconRes, boolean isCustom, int customIndex) {
            this.label = label;
            this.folderPath = folderPath;
            this.iconRes = iconRes;
            this.isCustom = isCustom;
            this.customIndex = customIndex;
        }
    }

    private LinearLayout shortcutsContainer;
    private LinearLayout recentsSection;
    private LinearLayout recentsContainer;

    @Override
    protected void attachBaseContext(Context newBase) {
        String tag = PrefsStore.getLocale(newBase);
        if (tag != null && !tag.isEmpty()) {
            Locale locale = Locale.forLanguageTag(tag);
            Locale.setDefault(locale);
            Configuration config = new Configuration(newBase.getResources().getConfiguration());
            config.setLocale(locale);
            config.setLayoutDirection(locale);
            super.attachBaseContext(newBase.createConfigurationContext(config));
            return;
        }
        super.attachBaseContext(newBase);
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_home);

        // Edge-to-edge safe padding for system bars
        findViewById(R.id.root).setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(
                    insets.getSystemWindowInsetLeft(),
                    insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(),
                    insets.getSystemWindowInsetBottom());
            return insets;
        });

        shortcutsContainer = findViewById(R.id.shortcuts_container);
        recentsSection = findViewById(R.id.recents_section);
        recentsContainer = findViewById(R.id.recents_container);

        // Top bar language label
        String savedTag = PrefsStore.getLocale(this);
        String activeCode = savedTag.isEmpty() ? Locale.getDefault().getLanguage() : savedTag;
        ((TextView) findViewById(R.id.label_lang_code))
                .setText(activeCode.toUpperCase(Locale.ROOT));

        findViewById(R.id.btn_language).setOnClickListener(v -> showLanguageDialog());
        findViewById(R.id.btn_about).setOnClickListener(v -> showAboutDialog());
        findViewById(R.id.btn_add_shortcut).setOnClickListener(v -> showAddShortcutDialog());

        findViewById(R.id.card_storage).setOnClickListener(v -> openFolder(getString(R.string.hub_open_title), null));

        // Signature + version
        String author = getString(R.string.hub_author);
        String sigText = getString(R.string.hub_signature, author) + " · v" + BuildConfig.VERSION_NAME;
        SpannableString signature = new SpannableString(sigText);
        int start = sigText.indexOf(author);
        if (start >= 0) {
            signature.setSpan(
                    new ForegroundColorSpan(getColor(R.color.text_muted)),
                    start, start + author.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        ((TextView) findViewById(R.id.signature)).setText(signature);

        renderShortcuts();
        renderRecents();
    }

    @Override
    protected void onResume() {
        super.onResume();
        renderRecents();
    }

    private void openFolder(String label, String folderPath) {
        if (folderPath != null && !folderPath.isEmpty()) {
            PrefsStore.recordRecent(this, label, folderPath);
        }
        Intent intent = new Intent(this, MainActivity.class);
        if (folderPath != null && !folderPath.isEmpty()) {
            intent.putExtra(MainActivity.EXTRA_FOLDER, folderPath);
        }
        startActivity(intent);
    }

    private void renderShortcuts() {
        shortcutsContainer.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(this);

        List<ShortcutDisplay> items = new ArrayList<>();
        items.add(new ShortcutDisplay(getString(R.string.shortcut_download), "Download", R.drawable.ic_glyph_download, false, -1));
        items.add(new ShortcutDisplay(getString(R.string.shortcut_documents), "Documents", R.drawable.ic_glyph_documents, false, -1));
        items.add(new ShortcutDisplay(getString(R.string.shortcut_dcim), "DCIM", R.drawable.ic_glyph_dcim, false, -1));
        items.add(new ShortcutDisplay(getString(R.string.shortcut_data), "Android/data", R.drawable.ic_glyph_data, false, -1));

        List<PrefsStore.ShortcutEntry> custom = PrefsStore.getCustomShortcuts(this);
        for (int i = 0; i < custom.size(); i++) {
            PrefsStore.ShortcutEntry entry = custom.get(i);
            items.add(new ShortcutDisplay(entry.label, entry.folderPath, R.drawable.ic_glyph_folder, true, i));
        }

        int gapPx = dp(10);
        for (int i = 0; i < items.size(); i += 2) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i > 0) {
                rowParams.topMargin = gapPx;
            }
            row.setLayoutParams(rowParams);

            row.addView(buildShortcutCard(inflater, items.get(i)));

            Space spacer = new Space(this);
            spacer.setLayoutParams(new LinearLayout.LayoutParams(gapPx, LinearLayout.LayoutParams.MATCH_PARENT));
            row.addView(spacer);

            if (i + 1 < items.size()) {
                row.addView(buildShortcutCard(inflater, items.get(i + 1)));
            } else {
                View placeholder = new View(this);
                placeholder.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
                row.addView(placeholder);
            }

            shortcutsContainer.addView(row);
        }
    }

    private View buildShortcutCard(LayoutInflater inflater, ShortcutDisplay item) {
        View card = inflater.inflate(R.layout.item_shortcut_card, shortcutsContainer, false);
        ImageView icon = card.findViewById(R.id.card_icon);
        TextView label = card.findViewById(R.id.card_label);
        TextView sub = card.findViewById(R.id.card_sub);

        icon.setImageResource(item.iconRes);
        label.setText(item.label);
        if (item.isCustom) {
            sub.setText(item.folderPath);
            sub.setVisibility(View.VISIBLE);
        }

        card.setOnClickListener(v -> openFolder(item.label, item.folderPath));
        if (item.isCustom) {
            card.setOnLongClickListener(v -> {
                showManageCustomDialog(item.customIndex, item.label, item.folderPath);
                return true;
            });
        }
        return card;
    }

    private void renderRecents() {
        List<PrefsStore.ShortcutEntry> recents = PrefsStore.getRecents(this);
        if (recents.isEmpty()) {
            recentsSection.setVisibility(View.GONE);
            return;
        }
        recentsSection.setVisibility(View.VISIBLE);
        recentsContainer.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(this);

        for (int i = 0; i < recents.size(); i++) {
            PrefsStore.ShortcutEntry entry = recents.get(i);
            View row = inflater.inflate(R.layout.item_recent_row, recentsContainer, false);
            ((TextView) row.findViewById(R.id.recent_name)).setText(entry.label);
            ((TextView) row.findViewById(R.id.recent_path)).setText(entry.folderPath);
            row.setOnClickListener(v -> openFolder(entry.label, entry.folderPath));
            recentsContainer.addView(row);

            if (i < recents.size() - 1) {
                View divider = new View(this);
                divider.setLayoutParams(new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(1)));
                divider.setBackgroundColor(getColor(R.color.border_subtle));
                recentsContainer.addView(divider);
            }
        }
    }

    private void showAddShortcutDialog() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(12), dp(20), dp(4));

        EditText nameInput = createInput(getString(R.string.shortcut_name_hint));
        EditText pathInput = createInput(getString(R.string.shortcut_path_hint));
        LinearLayout.LayoutParams secondParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        secondParams.topMargin = dp(10);
        pathInput.setLayoutParams(secondParams);

        form.addView(nameInput);
        form.addView(pathInput);

        new AlertDialog.Builder(this, R.style.Theme_FoldaDialog)
                .setTitle(R.string.shortcut_add_title)
                .setView(form)
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.action_save, (d, w) -> {
                    String label = nameInput.getText().toString().trim();
                    String path = MainActivity.sanitizeFolderPath(pathInput.getText().toString());
                    if (path == null) {
                        Toast.makeText(this, R.string.shortcut_invalid_path, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (label.isEmpty()) {
                        int slash = path.lastIndexOf('/');
                        label = slash >= 0 ? path.substring(slash + 1) : path;
                    }
                    List<PrefsStore.ShortcutEntry> custom = PrefsStore.getCustomShortcuts(this);
                    custom.add(new PrefsStore.ShortcutEntry(label, path));
                    PrefsStore.saveCustomShortcuts(this, custom);
                    renderShortcuts();
                })
                .show();
    }

    private void showManageCustomDialog(int index, String currentLabel, String currentPath) {
        String[] options = {getString(R.string.action_rename), getString(R.string.action_delete)};
        new AlertDialog.Builder(this, R.style.Theme_FoldaDialog)
                .setTitle(currentLabel)
                .setItems(options, (d, which) -> {
                    if (which == 0) {
                        EditText input = createInput(getString(R.string.shortcut_name_hint));
                        input.setText(currentLabel);
                        LinearLayout box = new LinearLayout(this);
                        box.setPadding(dp(20), dp(12), dp(20), dp(4));
                        box.addView(input);
                        new AlertDialog.Builder(this, R.style.Theme_FoldaDialog)
                                .setTitle(R.string.action_rename)
                                .setView(box)
                                .setNegativeButton(R.string.action_cancel, null)
                                .setPositiveButton(R.string.action_save, (d2, w2) -> {
                                    String nextLabel = input.getText().toString().trim();
                                    if (!nextLabel.isEmpty()) {
                                        List<PrefsStore.ShortcutEntry> list = PrefsStore.getCustomShortcuts(this);
                                        if (index >= 0 && index < list.size()) {
                                            list.set(index, new PrefsStore.ShortcutEntry(nextLabel, currentPath));
                                            PrefsStore.saveCustomShortcuts(this, list);
                                            renderShortcuts();
                                        }
                                    }
                                })
                                .show();
                    } else if (which == 1) {
                        List<PrefsStore.ShortcutEntry> list = PrefsStore.getCustomShortcuts(this);
                        if (index >= 0 && index < list.size()) {
                            list.remove(index);
                            PrefsStore.saveCustomShortcuts(this, list);
                            renderShortcuts();
                        }
                    }
                })
                .show();
    }

    private void showLanguageDialog() {
        List<String> allLabels = new ArrayList<>();
        List<String> allTags = new ArrayList<>();
        for (String tag : SUPPORTED_LOCALES) {
            Locale loc = Locale.forLanguageTag(tag);
            String nativeName = loc.getDisplayName(loc);
            if (!nativeName.isEmpty()) {
                nativeName = nativeName.substring(0, 1).toUpperCase(loc) + nativeName.substring(1);
            }
            allLabels.add(nativeName + " (" + tag + ")");
            allTags.add(tag);
        }

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(16), dp(12), dp(16), dp(4));

        EditText search = createInput(getString(R.string.lang_search_hint));
        ListView listView = new ListView(this);
        LinearLayout.LayoutParams listParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(320));
        listParams.topMargin = dp(8);
        listView.setLayoutParams(listParams);

        List<String> filteredLabels = new ArrayList<>(allLabels);
        List<String> filteredTags = new ArrayList<>(allTags);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                this, android.R.layout.simple_list_item_1, filteredLabels);
        listView.setAdapter(adapter);

        container.addView(search);
        container.addView(listView);

        AlertDialog dialog = new AlertDialog.Builder(this, R.style.Theme_FoldaDialog)
                .setTitle(R.string.lang_dialog_title)
                .setView(container)
                .setNeutralButton(R.string.lang_auto, (d, w) -> {
                    PrefsStore.setLocale(this, "");
                    recreate();
                })
                .setNegativeButton(R.string.action_close, null)
                .create();

        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void afterTextChanged(Editable s) {}
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                String q = s.toString().trim().toLowerCase(Locale.ROOT);
                filteredLabels.clear();
                filteredTags.clear();
                for (int i = 0; i < allLabels.size(); i++) {
                    if (q.isEmpty() || allLabels.get(i).toLowerCase(Locale.ROOT).contains(q)) {
                        filteredLabels.add(allLabels.get(i));
                        filteredTags.add(allTags.get(i));
                    }
                }
                adapter.notifyDataSetChanged();
            }
        });

        listView.setOnItemClickListener((parent, view, position, id) -> {
            String chosen = filteredTags.get(position);
            PrefsStore.setLocale(this, chosen);
            dialog.dismiss();
            recreate();
        });

        dialog.show();
    }

    private void showAboutDialog() {
        String message = getString(R.string.about_body)
                + "\n\n" + getString(R.string.about_version_label, BuildConfig.VERSION_NAME)
                + "\n" + getString(R.string.about_author_label, getString(R.string.hub_author))
                + "\n" + getString(R.string.about_license_label);

        new AlertDialog.Builder(this, R.style.Theme_FoldaDialog)
                .setTitle(R.string.app_name)
                .setMessage(message)
                .setPositiveButton(R.string.about_github, (d, w) -> {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(GITHUB_URL)));
                    } catch (Exception ignored) {
                    }
                })
                .setNegativeButton(R.string.action_close, null)
                .show();
    }

    private EditText createInput(String hint) {
        EditText edit = new EditText(this);
        edit.setHint(hint);
        edit.setHintTextColor(getColor(R.color.text_subtle));
        edit.setTextColor(getColor(R.color.text_primary));
        edit.setSingleLine(true);
        edit.setBackgroundResource(R.drawable.bg_input);
        edit.setPadding(dp(12), dp(12), dp(12), dp(12));
        return edit;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
