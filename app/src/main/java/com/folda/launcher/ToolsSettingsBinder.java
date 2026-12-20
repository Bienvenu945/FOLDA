package com.folda.launcher;

import android.app.Activity;
import android.content.Intent;
import android.content.UriPermission;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Space;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.Locale;

/** Binds Tab 3 (Local Toolbox) and Tab 4 (Settings) cleanly to keep HomeActivity modular. */
public final class ToolsSettingsBinder {
    public interface Callbacks {
        void onPickFileForHash();
        void onPickTreeForManifest();
        void onOpenThemePicker();
        void onOpenLanguagePicker();
        void onSettingsChanged();
    }

    private static final class ToolSpec {
        final String id;
        final int titleRes;
        final int subRes;
        final int iconRes;
        final Runnable action;

        ToolSpec(String id, int titleRes, int subRes, int iconRes, Runnable action) {
            this.id = id;
            this.titleRes = titleRes;
            this.subRes = subRes;
            this.iconRes = iconRes;
            this.action = action;
        }
    }

    private ToolsSettingsBinder() {}

    public static void bindTools(Activity activity, View backdropRoot, View toolsTab, Callbacks cb) {
        FoldaUiKit.applyWeight(toolsTab.findViewById(R.id.tools_title), 700);
        FoldaUiKit.applyWeight(toolsTab.findViewById(R.id.tools_roadmap_title), 600);
        LinearLayout grid = toolsTab.findViewById(R.id.tools_grid);
        grid.removeAllViews();

        ToolSpec[] specs = {
                new ToolSpec("storage", R.string.tool_storage_title, R.string.tool_storage_sub,
                        R.drawable.ic_storage, () -> {
                    PrefsStore.recordRecentTool(activity, "storage");
                    activity.startActivity(new Intent(activity, StorageAnalysisActivity.class));
                }),
                new ToolSpec("archive", R.string.tool_archive_title, R.string.tool_archive_sub,
                        R.drawable.ic_archive, () -> {
                    PrefsStore.recordRecentTool(activity, "archive");
                    activity.startActivity(new Intent(activity, ArchiveStudioActivity.class));
                }),
                new ToolSpec("pdf", R.string.tool_pdf_title, R.string.tool_pdf_sub,
                        R.drawable.ic_pdf, () -> {
                    PrefsStore.recordRecentTool(activity, "pdf");
                    activity.startActivity(new Intent(activity, PdfViewerActivity.class));
                }),
                new ToolSpec("editor", R.string.tool_editor_title, R.string.tool_editor_sub,
                        R.drawable.ic_edit, () -> {
                    PrefsStore.recordRecentTool(activity, "editor");
                    activity.startActivity(new Intent(activity, TextEditorActivity.class));
                }),
                new ToolSpec("hash", R.string.tool_hash_title, R.string.tool_hash_sub,
                        R.drawable.ic_hash, () -> {
                    PrefsStore.recordRecentTool(activity, "hash");
                    cb.onPickFileForHash();
                }),
                new ToolSpec("converter", R.string.tool_converter_title, R.string.tool_converter_sub,
                        R.drawable.ic_sort, () -> {
                    PrefsStore.recordRecentTool(activity, "converter");
                    FoldaToolDialogs.showUnitConverter(activity, backdropRoot);
                }),
                new ToolSpec("manifest", R.string.tool_manifest_title, R.string.tool_manifest_sub,
                        R.drawable.ic_glyph_documents, () -> {
                    PrefsStore.recordRecentTool(activity, "manifest");
                    cb.onPickTreeForManifest();
                }),
                new ToolSpec("device", R.string.tool_device_title, R.string.tool_device_sub,
                        R.drawable.ic_device, () -> {
                    PrefsStore.recordRecentTool(activity, "device");
                    FoldaToolDialogs.showDeviceInfo(activity, backdropRoot);
                }),
                new ToolSpec("vault", R.string.tool_vault_title, R.string.tool_vault_sub,
                        R.drawable.ic_save, () -> {
                    PrefsStore.recordRecentTool(activity, "vault");
                    activity.startActivity(new Intent(activity, VaultActivity.class));
                }),
                new ToolSpec("qr", R.string.tool_qr_title, R.string.tool_qr_sub,
                        R.drawable.ic_search, () -> {
                    PrefsStore.recordRecentTool(activity, "qr");
                    activity.startActivity(new Intent(activity, QrScannerActivity.class));
                }),
                new ToolSpec("wifi", R.string.tool_wifi_title, R.string.tool_wifi_sub,
                        R.drawable.ic_share, () -> {
                    PrefsStore.recordRecentTool(activity, "wifi");
                    activity.startActivity(new Intent(activity, WifiTransferActivity.class));
                })
        };

        LayoutInflater inflater = LayoutInflater.from(activity);
        int gap = activity.getResources().getDimensionPixelSize(R.dimen.card_gap);
        for (int i = 0; i < specs.length; i += 2) {
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.topMargin = gap;
            row.setLayoutParams(lp);
            row.addView(buildToolCard(inflater, grid, specs[i]));
            Space sp = new Space(activity);
            sp.setLayoutParams(new LinearLayout.LayoutParams(gap, 1));
            row.addView(sp);
            if (i + 1 < specs.length) {
                row.addView(buildToolCard(inflater, grid, specs[i + 1]));
            } else {
                View empty = new View(activity);
                empty.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
                row.addView(empty);
            }
            grid.addView(row);
        }
    }

    private static View buildToolCard(LayoutInflater inflater, LinearLayout parent, ToolSpec spec) {
        View card = inflater.inflate(R.layout.item_shortcut_card, parent, false);
        ImageView icon = card.findViewById(R.id.card_icon);
        TextView label = card.findViewById(R.id.card_label);
        TextView sub = card.findViewById(R.id.card_sub);
        icon.setImageResource(spec.iconRes);
        label.setText(spec.titleRes);
        label.setMaxLines(2);
        FoldaUiKit.applyWeight(label, 600);
        sub.setText(spec.subRes);
        sub.setMaxLines(2);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        sub.setVisibility(View.VISIBLE);
        card.setOnClickListener(v -> {
            FoldaUiKit.hapticTap(v);
            spec.action.run();
        });
        return card;
    }

    public static void bindSettings(Activity activity, View backdropRoot, View settingsTab, String githubUrl, Callbacks cb) {
        FoldaUiKit.applyWeight(settingsTab.findViewById(R.id.settings_title), 700);
        refreshSettingsValues(activity, settingsTab);

        settingsTab.findViewById(R.id.set_row_theme).setOnClickListener(v -> cb.onOpenThemePicker());
        settingsTab.findViewById(R.id.set_row_language).setOnClickListener(v -> cb.onOpenLanguagePicker());

        settingsTab.findViewById(R.id.set_row_view_mode).setOnClickListener(v -> {
            String next = PrefsStore.VIEW_GRID.equals(PrefsStore.getViewMode(activity))
                    ? PrefsStore.VIEW_LIST : PrefsStore.VIEW_GRID;
            PrefsStore.setViewMode(activity, next);
            refreshSettingsValues(activity, settingsTab);
            cb.onSettingsChanged();
        });

        settingsTab.findViewById(R.id.set_row_sort).setOnClickListener(v -> {
            String current = PrefsStore.getSortBy(activity);
            ExplorerFilterEngine.SortField field = ExplorerFilterEngine.SortField.NAME;
            if (PrefsStore.SORT_SIZE.equals(current)) field = ExplorerFilterEngine.SortField.SIZE;
            else if (PrefsStore.SORT_DATE.equals(current)) field = ExplorerFilterEngine.SortField.DATE;
            else if (PrefsStore.SORT_TYPE.equals(current)) field = ExplorerFilterEngine.SortField.TYPE;
            FoldaToolDialogs.showSortDialog(activity, backdropRoot, field, PrefsStore.isSortAsc(activity),
                    (nextField, asc) -> {
                        PrefsStore.setSortBy(activity, nextField.name().toLowerCase(Locale.ROOT));
                        PrefsStore.setSortAsc(activity, asc);
                        refreshSettingsValues(activity, settingsTab);
                        cb.onSettingsChanged();
                    });
        });

        settingsTab.findViewById(R.id.set_row_clear_recents).setOnClickListener(v -> {
            PrefsStore.clearRecents(activity);
            Toast.makeText(activity, R.string.action_done, Toast.LENGTH_SHORT).show();
            cb.onSettingsChanged();
        });

        settingsTab.findViewById(R.id.set_row_clear_searches).setOnClickListener(v -> {
            PrefsStore.clearRecentSearches(activity);
            Toast.makeText(activity, R.string.action_done, Toast.LENGTH_SHORT).show();
            cb.onSettingsChanged();
        });

        settingsTab.findViewById(R.id.set_row_revoke_saf).setOnClickListener(v -> {
            List<UriPermission> perms = SafFileHelper.getPersistedTreePermissions(activity);
            if (perms.isEmpty()) return;
            FoldaDialogs.showConfirmDialog(
                    activity, backdropRoot,
                    activity.getString(R.string.settings_revoke_all),
                    activity.getString(R.string.settings_saf_grants, perms.size()),
                    activity.getString(R.string.settings_revoke_all),
                    true,
                    () -> {
                        for (UriPermission p : perms) {
                            try {
                                activity.getContentResolver().releasePersistableUriPermission(p.getUri(),
                                        android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                                                | android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                            } catch (Exception ignored) {
                            }
                        }
                        refreshSettingsValues(activity, settingsTab);
                        cb.onSettingsChanged();
                        Toast.makeText(activity, R.string.action_done, Toast.LENGTH_SHORT).show();
                    });
        });

        settingsTab.findViewById(R.id.set_row_about).setOnClickListener(v ->
                FoldaDialogs.showAbout(activity, backdropRoot, githubUrl));
    }

    public static void refreshSettingsValues(Activity activity, View settingsTab) {
        String theme = PrefsStore.getThemeMode(activity);
        TextView themeVal = settingsTab.findViewById(R.id.set_val_theme);
        if (PrefsStore.THEME_DARK.equals(theme)) themeVal.setText(R.string.theme_dark);
        else if (PrefsStore.THEME_LIGHT.equals(theme)) themeVal.setText(R.string.theme_light);
        else themeVal.setText(R.string.theme_system);

        String savedTag = PrefsStore.getLocale(activity);
        String code = savedTag.isEmpty() ? Locale.getDefault().getLanguage() : savedTag;
        ((TextView) settingsTab.findViewById(R.id.set_val_language))
                .setText(code.toUpperCase(Locale.ROOT));

        ((TextView) settingsTab.findViewById(R.id.set_val_view_mode))
                .setText(PrefsStore.VIEW_GRID.equals(PrefsStore.getViewMode(activity))
                        ? R.string.explorer_view_grid : R.string.explorer_view_list);

        String sort = PrefsStore.getSortBy(activity);
        int sortRes = R.string.filter_sort_name;
        if (PrefsStore.SORT_SIZE.equals(sort)) sortRes = R.string.explorer_sort_size;
        else if (PrefsStore.SORT_DATE.equals(sort)) sortRes = R.string.explorer_sort_date;
        else if (PrefsStore.SORT_TYPE.equals(sort)) sortRes = R.string.explorer_sort_type;
        ((TextView) settingsTab.findViewById(R.id.set_val_sort))
                .setText(activity.getString(sortRes) + (PrefsStore.isSortAsc(activity) ? " ↑" : " ↓"));

        int grants = SafFileHelper.getPersistedTreePermissions(activity).size();
        ((TextView) settingsTab.findViewById(R.id.set_label_saf_grants))
                .setText(activity.getString(R.string.settings_saf_grants, grants));

        ((TextView) settingsTab.findViewById(R.id.set_val_version))
                .setText("v" + BuildConfig.VERSION_NAME);
    }

    public static String toolTitle(Activity activity, String id) {
        if ("storage".equals(id)) return activity.getString(R.string.tool_storage_title);
        if ("archive".equals(id)) return activity.getString(R.string.tool_archive_title);
        if ("pdf".equals(id)) return activity.getString(R.string.tool_pdf_title);
        if ("editor".equals(id)) return activity.getString(R.string.tool_editor_title);
        if ("hash".equals(id)) return activity.getString(R.string.tool_hash_title);
        if ("converter".equals(id)) return activity.getString(R.string.tool_converter_title);
        if ("manifest".equals(id)) return activity.getString(R.string.tool_manifest_title);
        if ("device".equals(id)) return activity.getString(R.string.tool_device_title);
        return id;
    }
}
