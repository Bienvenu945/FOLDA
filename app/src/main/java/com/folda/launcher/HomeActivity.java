package com.folda.launcher;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Space;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * FOLDA v2.0.0 — 4-tab local file manager & launcher shell (Home, Files, Tools, Settings).
 * Always launches on Home tab per Spec §4.3. Zero network or broad storage permissions.
 */
public final class HomeActivity extends FoldaBaseActivity implements ExplorerController.Host, ToolsSettingsBinder.Callbacks {
    private static final String GITHUB_URL = "https://github.com/Bienvenu945/documentsui-shortcut";

    private static final int TAB_HOME = 0;
    private static final int TAB_FILES = 1;
    private static final int TAB_TOOLS = 2;
    private static final int TAB_SETTINGS = 3;

    private static final int REQ_OPEN_TREE = 1001;
    private static final int REQ_OPEN_FILES = 1002;
    private static final int REQ_HASH_FILE = 1003;
    private static final int REQ_MANIFEST_TREE = 1004;
    private static final int REQ_MANIFEST_DEST = 1005;
    private static final int REQ_COPY_MOVE_DEST = 1006;
    private static final int REQ_CREATE_ZIP_DEST = 1007;

    private int activeTab = TAB_HOME;
    private View backdropRoot;
    private ScrollView homeScroll;
    private ViewGroup contentColumn;
    private View tabHome;
    private View tabFiles;
    private View tabTools;
    private View tabSettings;
    private LinearLayout shortcutsContainer;
    private LinearLayout recentsContainer;
    private View recentsEmpty;
    private View recentToolsSection;
    private LinearLayout recentToolsRow;

    private ExplorerController explorer;

    // Pending SAF action payloads
    private boolean pendingIsMove = false;
    private final List<SafFileHelper.DocEntry> pendingCopyMove = new ArrayList<>();
    private final List<SafFileHelper.DocEntry> pendingZip = new ArrayList<>();
    private Uri pendingManifestTree;
    private boolean pendingManifestCsv = true;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_home);

        backdropRoot = findViewById(R.id.root);
        homeScroll = findViewById(R.id.home_scroll);
        contentColumn = findViewById(R.id.content_column);
        tabHome = findViewById(R.id.tab_home);
        tabFiles = findViewById(R.id.tab_files);
        tabTools = findViewById(R.id.tab_tools);
        tabSettings = findViewById(R.id.tab_settings);
        shortcutsContainer = findViewById(R.id.shortcuts_container);
        recentsContainer = findViewById(R.id.recents_container);
        recentsEmpty = findViewById(R.id.recents_empty);
        recentToolsSection = findViewById(R.id.recent_tools_section);
        recentToolsRow = findViewById(R.id.recent_tools_row);

        applyInsets();
        applyHomeTypography();
        bindHeader();
        bindHomeActions();
        bindBottomNav();

        explorer = new ExplorerController(this, backdropRoot, tabFiles, this);
        ToolsSettingsBinder.bindTools(this, backdropRoot, tabTools, this);
        ToolsSettingsBinder.bindSettings(this, backdropRoot, tabSettings, GITHUB_URL, this);

        renderHomeShortcuts();
        renderHomeRecents();
        renderRecentTools();
        bindFooterSignature();
        selectTab(TAB_HOME);

        if (savedInstanceState == null) {
            FoldaUiKit.animateEntrance(new View[]{
                    findViewById(R.id.section_header),
                    tabHome
            });
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        renderHomeRecents();
        renderRecentTools();
        ToolsSettingsBinder.refreshSettingsValues(this, tabSettings);
        if (explorer != null) explorer.refreshSavedRoots();
    }

    private void applyInsets() {
        int padH = getResources().getDimensionPixelSize(R.dimen.screen_padding_horizontal);
        int padTop = getResources().getDimensionPixelSize(R.dimen.screen_padding_top);
        View bottomNav = findViewById(R.id.bottom_nav);

        backdropRoot.setOnApplyWindowInsetsListener((view, insets) -> {
            int left;
            int top;
            int right;
            int bottom;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                android.graphics.Insets sys = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                left = sys.left;
                top = sys.top;
                right = sys.right;
                bottom = sys.bottom;
            } else {
                left = insets.getSystemWindowInsetLeft();
                top = insets.getSystemWindowInsetTop();
                right = insets.getSystemWindowInsetRight();
                bottom = insets.getSystemWindowInsetBottom();
            }
            contentColumn.setPadding(padH + left, padTop + top, padH + right, FoldaUiKit.dp(contentColumn, 24));
            bottomNav.setPadding(
                    FoldaUiKit.dp(bottomNav, 6) + left,
                    FoldaUiKit.dp(bottomNav, 6),
                    FoldaUiKit.dp(bottomNav, 6) + right,
                    FoldaUiKit.dp(bottomNav, 8) + bottom);
            return insets;
        });
        backdropRoot.requestApplyInsets();
    }

    private void applyHomeTypography() {
        FoldaUiKit.applyWeight(findViewById(R.id.brand_title), 700);
        FoldaUiKit.applyWeight(findViewById(R.id.hero_tagline), 600);
        FoldaUiKit.applyWeight(findViewById(R.id.hero_title), 700);
        FoldaUiKit.applyWeight(findViewById(R.id.cta_title), 600);
        FoldaUiKit.applyWeight(findViewById(R.id.quick_access_label), 600);
        FoldaUiKit.applyWeight(findViewById(R.id.recents_label), 600);
        FoldaUiKit.applyWeight(findViewById(R.id.label_lang_code), 600);
        FoldaUiKit.applySoftShadow(findViewById(R.id.card_storage),
                getColor(R.color.accent_shadow), getColor(R.color.shadow_ambient));
    }

    private void bindHeader() {
        String themeMode = PrefsStore.getThemeMode(this);
        ImageButton themeBtn = findViewById(R.id.btn_theme);
        if (PrefsStore.THEME_DARK.equals(themeMode)) themeBtn.setImageResource(R.drawable.ic_theme_moon);
        else if (PrefsStore.THEME_LIGHT.equals(themeMode)) themeBtn.setImageResource(R.drawable.ic_theme_sun);
        else themeBtn.setImageResource(R.drawable.ic_theme_auto);

        themeBtn.setOnClickListener(v -> onOpenThemePicker());
        String savedTag = PrefsStore.getLocale(this);
        String activeCode = savedTag.isEmpty() ? Locale.getDefault().getLanguage() : savedTag;
        ((TextView) findViewById(R.id.label_lang_code)).setText(activeCode.toUpperCase(Locale.ROOT));
        findViewById(R.id.btn_language).setOnClickListener(v -> onOpenLanguagePicker());
        findViewById(R.id.btn_about).setOnClickListener(v ->
                FoldaDialogs.showAbout(this, backdropRoot, GITHUB_URL));
    }

    private void bindHomeActions() {
        findViewById(R.id.card_storage).setOnClickListener(v -> {
            FoldaUiKit.hapticTap(v);
            openSystemFolder(getString(R.string.hub_open_title), null);
        });
        findViewById(R.id.btn_home_open_folder).setOnClickListener(v -> requestOpenTree());
        findViewById(R.id.btn_home_open_files).setOnClickListener(v -> requestOpenFiles());
        findViewById(R.id.btn_add_shortcut).setOnClickListener(v ->
                FoldaDialogs.showAddShortcut(this, backdropRoot, (label, path) -> {
                    List<PrefsStore.ShortcutEntry> list = PrefsStore.getCustomShortcuts(this);
                    list.add(new PrefsStore.ShortcutEntry(label, path));
                    PrefsStore.saveCustomShortcuts(this, list);
                    renderHomeShortcuts();
                }));
        findViewById(R.id.btn_clear_recents).setOnClickListener(v -> {
            PrefsStore.clearRecents(this);
            renderHomeRecents();
        });
        findViewById(R.id.btn_share_folda).setOnClickListener(v -> {
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("text/plain");
            share.putExtra(Intent.EXTRA_TEXT, getString(R.string.home_share_text));
            try {
                startActivity(Intent.createChooser(share, getString(R.string.home_share_app)));
            } catch (Exception ignored) {
            }
        });
    }

    private void bindBottomNav() {
        findViewById(R.id.nav_home).setOnClickListener(v -> selectTab(TAB_HOME));
        findViewById(R.id.nav_files).setOnClickListener(v -> selectTab(TAB_FILES));
        findViewById(R.id.nav_tools).setOnClickListener(v -> selectTab(TAB_TOOLS));
        findViewById(R.id.nav_settings).setOnClickListener(v -> selectTab(TAB_SETTINGS));
    }

    private void selectTab(int tab) {
        activeTab = tab;
        tabHome.setVisibility(tab == TAB_HOME ? View.VISIBLE : View.GONE);
        tabFiles.setVisibility(tab == TAB_FILES ? View.VISIBLE : View.GONE);
        tabTools.setVisibility(tab == TAB_TOOLS ? View.VISIBLE : View.GONE);
        tabSettings.setVisibility(tab == TAB_SETTINGS ? View.VISIBLE : View.GONE);

        updateNavItem(R.id.nav_home_pill, R.id.nav_home_icon, R.id.nav_home_label, tab == TAB_HOME);
        updateNavItem(R.id.nav_files_pill, R.id.nav_files_icon, R.id.nav_files_label, tab == TAB_FILES);
        updateNavItem(R.id.nav_tools_pill, R.id.nav_tools_icon, R.id.nav_tools_label, tab == TAB_TOOLS);
        updateNavItem(R.id.nav_settings_pill, R.id.nav_settings_icon, R.id.nav_settings_label, tab == TAB_SETTINGS);
        homeScroll.scrollTo(0, 0);
    }

    private void updateNavItem(int pillId, int iconId, int labelId, boolean active) {
        View pill = findViewById(pillId);
        ImageView icon = findViewById(iconId);
        TextView label = findViewById(labelId);
        pill.setBackgroundResource(active ? R.drawable.bg_nav_pill : 0);
        int color = getColor(active ? R.color.nav_active_fg : R.color.nav_inactive_fg);
        icon.setImageTintList(ColorStateList.valueOf(color));
        label.setTextColor(color);
        FoldaUiKit.applyWeight(label, active ? 600 : 500);
    }

    private void renderHomeShortcuts() {
        shortcutsContainer.removeAllViews();
        List<ShortcutCard> all = new ArrayList<>();
        all.add(new ShortcutCard(getString(R.string.shortcut_download), "Download", "", R.drawable.ic_glyph_download, false, false, -1));
        all.add(new ShortcutCard(getString(R.string.shortcut_documents), "Documents", "", R.drawable.ic_glyph_documents, false, false, -1));
        all.add(new ShortcutCard(getString(R.string.shortcut_dcim), "DCIM", "", R.drawable.ic_glyph_dcim, false, false, -1));
        all.add(new ShortcutCard(getString(R.string.shortcut_data), "Android/data", "", R.drawable.ic_glyph_data, false, true, -1));

        List<PrefsStore.ShortcutEntry> custom = PrefsStore.getCustomShortcuts(this);
        for (int i = 0; i < custom.size(); i++) {
            PrefsStore.ShortcutEntry e = custom.get(i);
            all.add(new ShortcutCard(e.label, e.folderPath, e.uriString, R.drawable.ic_glyph_folder, true, false, i));
        }

        LayoutInflater inflater = LayoutInflater.from(this);
        int gap = getResources().getDimensionPixelSize(R.dimen.card_gap);
        for (int i = 0; i < all.size(); i += 2) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.topMargin = gap;
            row.setLayoutParams(lp);
            row.addView(buildShortcutView(inflater, all.get(i)));
            Space sp = new Space(this);
            sp.setLayoutParams(new LinearLayout.LayoutParams(gap, 1));
            row.addView(sp);
            if (i + 1 < all.size()) {
                row.addView(buildShortcutView(inflater, all.get(i + 1)));
            } else {
                View empty = new View(this);
                empty.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
                row.addView(empty);
            }
            shortcutsContainer.addView(row);
        }
    }

    private View buildShortcutView(LayoutInflater inflater, ShortcutCard sc) {
        View card = inflater.inflate(R.layout.item_shortcut_card, shortcutsContainer, false);
        ImageView icon = card.findViewById(R.id.card_icon);
        TextView label = card.findViewById(R.id.card_label);
        TextView sub = card.findViewById(R.id.card_sub);
        icon.setImageResource(sc.iconRes);
        label.setText(sc.label);
        FoldaUiKit.applyWeight(label, 500);
        if (sc.restricted) {
            sub.setText(R.string.shortcut_restricted_note);
            sub.setVisibility(View.VISIBLE);
        } else if (sc.isCustom) {
            sub.setText(sc.uriString.isEmpty() ? sc.path : "SAF");
            sub.setVisibility(View.VISIBLE);
        }
        card.setOnClickListener(v -> {
            FoldaUiKit.hapticTap(v);
            if (!sc.uriString.isEmpty()) {
                explorer.openTreeRoot(Uri.parse(sc.uriString));
            } else {
                if (sc.restricted) toast(R.string.explorer_restricted_note);
                openSystemFolder(sc.label, sc.path);
            }
        });
        if (sc.isCustom) {
            card.setOnLongClickListener(v -> {
                FoldaUiKit.hapticTap(v);
                FoldaDialogs.showManageShortcut(
                        this, backdropRoot, sc.label,
                        sc.uriString.isEmpty() ? sc.path : "SAF",
                        () -> FoldaDialogs.showRenameShortcut(this, backdropRoot, sc.label, next -> {
                            List<PrefsStore.ShortcutEntry> list = PrefsStore.getCustomShortcuts(this);
                            if (sc.customIndex >= 0 && sc.customIndex < list.size()) {
                                list.set(sc.customIndex, new PrefsStore.ShortcutEntry(next, sc.path, sc.uriString));
                                PrefsStore.saveCustomShortcuts(this, list);
                                renderHomeShortcuts();
                            }
                        }),
                        () -> {
                            List<PrefsStore.ShortcutEntry> list = PrefsStore.getCustomShortcuts(this);
                            if (sc.customIndex >= 0 && sc.customIndex < list.size()) {
                                list.remove(sc.customIndex);
                                PrefsStore.saveCustomShortcuts(this, list);
                                renderHomeShortcuts();
                            }
                        });
                return true;
            });
        }
        return card;
    }

    private void renderHomeRecents() {
        List<PrefsStore.ShortcutEntry> recents = PrefsStore.getRecents(this);
        recentsContainer.removeAllViews();
        if (recents.isEmpty()) {
            recentsContainer.setVisibility(View.GONE);
            recentsEmpty.setVisibility(View.VISIBLE);
            return;
        }
        recentsContainer.setVisibility(View.VISIBLE);
        recentsEmpty.setVisibility(View.GONE);
        LayoutInflater inflater = LayoutInflater.from(this);
        int max = Math.min(PrefsStore.MAX_RECENTS_HOME, recents.size());
        for (int i = 0; i < max; i++) {
            PrefsStore.ShortcutEntry entry = recents.get(i);
            View row = inflater.inflate(R.layout.item_recent_row, recentsContainer, false);
            TextView name = row.findViewById(R.id.recent_name);
            TextView path = row.findViewById(R.id.recent_path);
            name.setText(entry.label);
            FoldaUiKit.applyWeight(name, 500);
            StringBuilder meta = new StringBuilder();
            if (!entry.folderPath.isEmpty()) meta.append(entry.folderPath);
            if (entry.itemCount >= 0) {
                if (meta.length() > 0) meta.append(" · ");
                meta.append(entry.itemCount).append(" items");
            }
            if (entry.lastOpenedMs > 0) {
                if (meta.length() > 0) meta.append(" · ");
                meta.append(SafFileHelper.formatDate(this, entry.lastOpenedMs));
            }
            path.setText(meta.toString());
            path.setVisibility(meta.length() > 0 ? View.VISIBLE : View.GONE);
            row.setOnClickListener(v -> {
                if (entry.hasUri()) {
                    explorer.openTreeRoot(Uri.parse(entry.uriString));
                } else {
                    openSystemFolder(entry.label, entry.folderPath);
                }
            });
            recentsContainer.addView(row);
            if (i < max - 1) {
                View div = new View(this);
                div.setLayoutParams(new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        getResources().getDimensionPixelSize(R.dimen.stroke_hairline)));
                div.setBackgroundResource(R.drawable.bg_divider_gradient);
                recentsContainer.addView(div);
            }
        }
    }

    private void renderRecentTools() {
        List<String> tools = PrefsStore.getRecentTools(this);
        recentToolsRow.removeAllViews();
        if (tools.isEmpty()) {
            recentToolsSection.setVisibility(View.GONE);
            return;
        }
        recentToolsSection.setVisibility(View.VISIBLE);
        for (int i = 0; i < tools.size(); i++) {
            String id = tools.get(i);
            TextView chip = new TextView(this);
            chip.setText(ToolsSettingsBinder.toolTitle(this, id));
            chip.setTextSize(12f);
            chip.setBackgroundResource(R.drawable.bg_chip_inactive);
            chip.setTextColor(getColor(R.color.text_secondary));
            chip.setMinHeight(FoldaUiKit.dp(recentToolsRow, 48));
            chip.setGravity(android.view.Gravity.CENTER);
            int ph = FoldaUiKit.dp(recentToolsRow, 12);
            chip.setPadding(ph, 0, ph, 0);
            FoldaUiKit.applyWeight(chip, 500);
            chip.setOnClickListener(v -> launchToolById(id));
            recentToolsRow.addView(chip);
            if (i < tools.size() - 1) {
                Space sp = new Space(this);
                sp.setLayoutParams(new LinearLayout.LayoutParams(FoldaUiKit.dp(recentToolsRow, 8), 1));
                recentToolsRow.addView(sp);
            }
        }
    }

    private void launchToolById(String id) {
        if ("storage".equals(id)) startActivity(new Intent(this, StorageAnalysisActivity.class));
        else if ("archive".equals(id)) startActivity(new Intent(this, ArchiveStudioActivity.class));
        else if ("pdf".equals(id)) startActivity(new Intent(this, PdfViewerActivity.class));
        else if ("editor".equals(id)) startActivity(new Intent(this, TextEditorActivity.class));
        else if ("hash".equals(id)) onPickFileForHash();
        else if ("converter".equals(id)) FoldaToolDialogs.showUnitConverter(this, backdropRoot);
        else if ("manifest".equals(id)) onPickTreeForManifest();
        else if ("device".equals(id)) FoldaToolDialogs.showDeviceInfo(this, backdropRoot);
        else if ("vault".equals(id)) startActivity(new Intent(this, VaultActivity.class));
        else if ("qr".equals(id)) startActivity(new Intent(this, QrScannerActivity.class));
        else if ("wifi".equals(id)) startActivity(new Intent(this, WifiTransferActivity.class));
    }

    private void bindFooterSignature() {
        String author = getString(R.string.hub_author);
        String sigText = getString(R.string.hub_signature, author) + " · v" + BuildConfig.VERSION_NAME;
        SpannableString signature = new SpannableString(sigText);
        int start = sigText.indexOf(author);
        if (start >= 0) {
            signature.setSpan(new ForegroundColorSpan(getColor(R.color.text_secondary)),
                    start, start + author.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        ((TextView) findViewById(R.id.signature)).setText(signature);
    }

    private void openSystemFolder(String label, String folderPath) {
        if (folderPath != null && !folderPath.isEmpty()) {
            PrefsStore.recordRecent(this, label, folderPath);
        }
        Intent intent = new Intent(this, MainActivity.class);
        if (folderPath != null && !folderPath.isEmpty()) {
            intent.putExtra(MainActivity.EXTRA_FOLDER, folderPath);
        }
        startActivity(intent);
    }

    // ExplorerController.Host & ToolsSettingsBinder.Callbacks
    @Override
    public void requestOpenTree() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        try {
            startActivityForResult(intent, REQ_OPEN_TREE);
        } catch (Exception e) {
            toast(getString(R.string.action_error, e.getMessage()));
        }
    }

    @Override
    public void requestOpenFiles() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(intent, REQ_OPEN_FILES);
        } catch (Exception e) {
            toast(getString(R.string.action_error, e.getMessage()));
        }
    }

    @Override
    public void requestCopyMoveDest(boolean isMove, List<SafFileHelper.DocEntry> items) {
        pendingIsMove = isMove;
        pendingCopyMove.clear();
        pendingCopyMove.addAll(items);
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        startActivityForResult(intent, REQ_COPY_MOVE_DEST);
    }

    @Override
    public void requestCreateZip(List<SafFileHelper.DocEntry> items) {
        pendingZip.clear();
        pendingZip.addAll(items);
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/zip");
        intent.putExtra(Intent.EXTRA_TITLE, "FOLDA_archive.zip");
        startActivityForResult(intent, REQ_CREATE_ZIP_DEST);
    }

    @Override public void onHomeDataChanged() {
        renderHomeShortcuts();
        renderHomeRecents();
    }

    @Override public void onSwitchToExplorer() {
        selectTab(TAB_FILES);
    }

    @Override
    public void onPickFileForHash() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        startActivityForResult(intent, REQ_HASH_FILE);
    }

    @Override
    public void onPickTreeForManifest() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        startActivityForResult(intent, REQ_MANIFEST_TREE);
    }

    @Override
    public void onOpenThemePicker() {
        FoldaDialogs.showThemePicker(this, backdropRoot, PrefsStore.getThemeMode(this), mode -> {
            PrefsStore.setThemeMode(this, mode);
            recreate();
        });
    }

    @Override
    public void onOpenLanguagePicker() {
        FoldaDialogs.showLanguagePicker(this, backdropRoot, SUPPORTED_LOCALES,
                PrefsStore.getLocale(this), chosen -> {
                    PrefsStore.setLocale(this, chosen);
                    recreate();
                });
    }

    @Override
    public void onSettingsChanged() {
        renderHomeRecents();
        if (explorer != null) explorer.syncPreferencesFromSettings();
    }

    @Override
    public void onBackPressed() {
        if (activeTab == TAB_FILES && explorer != null && explorer.navigateUp()) {
            return;
        }
        if (activeTab != TAB_HOME) {
            selectTab(TAB_HOME);
            return;
        }
        super.onBackPressed();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN && activeTab == TAB_FILES && explorer != null) {
            int code = event.getKeyCode();
            if (code == KeyEvent.KEYCODE_SLASH || (event.isCtrlPressed() && code == KeyEvent.KEYCODE_K)) {
                explorer.focusSearch();
                return true;
            }
            if (code == KeyEvent.KEYCODE_ESCAPE) {
                explorer.clearSearchOrSelection();
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != Activity.RESULT_OK || data == null) return;

        if (requestCode == REQ_OPEN_TREE && data.getData() != null) {
            Uri uri = data.getData();
            SafFileHelper.takePersistablePermission(this, uri, data);
            explorer.openTreeRoot(uri);
        } else if (requestCode == REQ_OPEN_FILES) {
            Uri first = data.getData();
            if (first == null) {
                ClipData clip = data.getClipData();
                if (clip != null && clip.getItemCount() > 0) first = clip.getItemAt(0).getUri();
            }
            if (first != null) {
                SafFileHelper.DocEntry entry = SafFileHelper.querySingleDocument(this, first);
                if (entry != null) QuickPreviewSheet.show(this, backdropRoot, entry, null);
            }
        } else if (requestCode == REQ_HASH_FILE && data.getData() != null) {
            FoldaToolDialogs.computeAndShowHashes(this, backdropRoot, data.getData());
        } else if (requestCode == REQ_MANIFEST_TREE && data.getData() != null) {
            pendingManifestTree = data.getData();
            SafFileHelper.takePersistablePermission(this, pendingManifestTree, data);
            FoldaDialogs.showConfirmDialog(
                    this, backdropRoot,
                    getString(R.string.tool_manifest_title),
                    "CSV (max 1,500)",
                    "CSV",
                    false,
                    () -> launchManifestCreate(true));
        } else if (requestCode == REQ_MANIFEST_DEST && data.getData() != null && pendingManifestTree != null) {
            Uri dest = data.getData();
            Uri tree = pendingManifestTree;
            boolean csv = pendingManifestCsv;
            FoldaDialogs.ProgressHandle p = FoldaDialogs.showProgress(
                    this, backdropRoot, getString(R.string.tool_manifest_title), "");
            AsyncTaskRunner.runBackground(() -> {
                try {
                    String rootDocId = DocumentsContract.getTreeDocumentId(tree);
                    List<SafFileHelper.DocEntry> entries =
                            SafFileHelper.listChildren(this, tree, rootDocId, true, "", 1500, p.cancelled);
                    FoldaToolsEngine.writeManifest(this, entries, dest, csv);
                    AsyncTaskRunner.runOnMain(() -> {
                        p.dismiss();
                        toast(R.string.action_done);
                    });
                } catch (Exception e) {
                    AsyncTaskRunner.runOnMain(() -> {
                        p.dismiss();
                        toast(getString(R.string.action_error, e.getMessage()));
                    });
                }
            });
        } else if (requestCode == REQ_COPY_MOVE_DEST && data.getData() != null) {
            Uri destTree = data.getData();
            SafFileHelper.takePersistablePermission(this, destTree, data);
            Uri destDirDoc = DocumentsContract.buildDocumentUriUsingTree(destTree,
                    DocumentsContract.getTreeDocumentId(destTree));
            List<SafFileHelper.DocEntry> items = new ArrayList<>(pendingCopyMove);
            boolean move = pendingIsMove;
            FoldaDialogs.ProgressHandle p = FoldaDialogs.showProgress(
                    this, backdropRoot, getString(move ? R.string.action_move : R.string.action_copy), "");
            AsyncTaskRunner.runBackground(() -> {
                int done = 0;
                for (int i = 0; i < items.size(); i++) {
                    if (p.cancelled.get()) break;
                    SafFileHelper.DocEntry entry = items.get(i);
                    p.update(entry.name, i + 1, items.size());
                    try {
                        SafFileHelper.copyDocumentToDir(this, entry, destDirDoc, p.cancelled);
                        if (move && entry.canDelete()) {
                            SafFileHelper.deleteDocument(this, entry.uri);
                        }
                        done++;
                    } catch (Exception ignored) {
                    }
                }
                int finalDone = done;
                AsyncTaskRunner.runOnMain(() -> {
                    p.dismiss();
                    toast(getString(move ? R.string.explorer_moved_count : R.string.explorer_copied_count, finalDone));
                    explorer.refreshAfterExternalOp();
                });
            });
        } else if (requestCode == REQ_CREATE_ZIP_DEST && data.getData() != null) {
            Uri destZip = data.getData();
            List<SafFileHelper.DocEntry> items = new ArrayList<>(pendingZip);
            FoldaDialogs.ProgressHandle p = FoldaDialogs.showProgress(
                    this, backdropRoot, getString(R.string.action_zip), "");
            AsyncTaskRunner.runBackground(() -> {
                try {
                    int count = FoldaToolsEngine.createZip(this, items, destZip, p::update, p.cancelled);
                    AsyncTaskRunner.runOnMain(() -> {
                        p.dismiss();
                        toast(getString(R.string.explorer_zip_created, count));
                    });
                } catch (Exception e) {
                    AsyncTaskRunner.runOnMain(() -> {
                        p.dismiss();
                        toast(getString(R.string.action_error, e.getMessage()));
                    });
                }
            });
        }
    }

    private void launchManifestCreate(boolean csv) {
        pendingManifestCsv = csv;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(csv ? "text/csv" : "text/plain");
        intent.putExtra(Intent.EXTRA_TITLE, csv ? "FOLDA_manifest.csv" : "FOLDA_manifest.txt");
        startActivityForResult(intent, REQ_MANIFEST_DEST);
    }

    private static final class ShortcutCard {
        final String label;
        final String path;
        final String uriString;
        final int iconRes;
        final boolean isCustom;
        final boolean restricted;
        final int customIndex;

        ShortcutCard(String label, String path, String uriString, int iconRes,
                     boolean isCustom, boolean restricted, int customIndex) {
            this.label = label;
            this.path = path;
            this.uriString = uriString;
            this.iconRes = iconRes;
            this.isCustom = isCustom;
            this.restricted = restricted;
            this.customIndex = customIndex;
        }
    }
}
