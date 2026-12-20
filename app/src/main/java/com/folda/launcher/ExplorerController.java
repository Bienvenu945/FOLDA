package com.folda.launcher;

import android.app.Activity;
import android.content.Intent;
import android.content.UriPermission;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Space;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Controller for Tab 2 (Files / Explorer):
 * Real SAF tree browsing, breadcrumbs, instant search with operators,
 * collapsible filters, category counters, list/grid toggle, multi-select actions.
 */
public final class ExplorerController {
    public interface Host {
        void requestOpenTree();
        void requestOpenFiles();
        void requestCopyMoveDest(boolean isMove, List<SafFileHelper.DocEntry> items);
        void requestCreateZip(List<SafFileHelper.DocEntry> items);
        void onHomeDataChanged();
        void onSwitchToExplorer();
    }

    private static final class Crumb {
        final String label;
        final String docId;
        Crumb(String label, String docId) {
            this.label = label;
            this.docId = docId;
        }
    }

    private final Activity activity;
    private final View backdropRoot;
    private final View tabRoot;
    private final Host host;

    private final ExplorerFilterEngine.FilterState filterState = new ExplorerFilterEngine.FilterState();
    private final List<Crumb> breadcrumbs = new ArrayList<>();
    private final List<SafFileHelper.DocEntry> rawEntries = new ArrayList<>();
    private final List<SafFileHelper.DocEntry> visibleEntries = new ArrayList<>();
    private final Set<String> selectedUris = new LinkedHashSet<>();

    private Uri currentTreeUri;
    private String currentDocId;
    private boolean gridMode;
    private boolean filtersExpanded = false;
    private AtomicBoolean loadCancel = new AtomicBoolean(false);

    // Views
    private View onboarding;
    private View savedRootsSection;
    private LinearLayout savedRootsList;
    private View browser;
    private LinearLayout breadcrumbsRow;
    private EditText searchInput;
    private View searchClear;
    private View filtersPanel;
    private TextView filterBadge;
    private LinearLayout suggestionsRow;
    private LinearLayout sizeChipsRow;
    private LinearLayout dateChipsRow;
    private LinearLayout scopeChipsRow;
    private TextView extTitle;
    private LinearLayout extChipsRow;
    private LinearLayout categoryTabsRow;
    private TextView summaryView;
    private TextView selectAllBtn;
    private TextView resetBtn;
    private View selectionBar;
    private TextView selCount;
    private View selRename;
    private View selDetails;
    private View loading;
    private TextView folderEmpty;
    private LinearLayout itemsContainer;
    private ImageButton viewToggleBtn;

    public ExplorerController(Activity activity, View backdropRoot, View tabRoot, Host host) {
        this.activity = activity;
        this.backdropRoot = backdropRoot;
        this.tabRoot = tabRoot;
        this.host = host;
        this.gridMode = PrefsStore.VIEW_GRID.equals(PrefsStore.getViewMode(activity));
        this.filterState.sortField = parseSortField(PrefsStore.getSortBy(activity));
        this.filterState.sortAsc = PrefsStore.isSortAsc(activity);
        bindViews();
        bindActions();
        refreshSavedRoots();
        updateViewToggleIcon();
    }

    private static ExplorerFilterEngine.SortField parseSortField(String s) {
        if (PrefsStore.SORT_SIZE.equals(s)) return ExplorerFilterEngine.SortField.SIZE;
        if (PrefsStore.SORT_DATE.equals(s)) return ExplorerFilterEngine.SortField.DATE;
        if (PrefsStore.SORT_TYPE.equals(s)) return ExplorerFilterEngine.SortField.TYPE;
        return ExplorerFilterEngine.SortField.NAME;
    }

    private void bindViews() {
        onboarding = tabRoot.findViewById(R.id.exp_onboarding);
        savedRootsSection = tabRoot.findViewById(R.id.exp_saved_roots_section);
        savedRootsList = tabRoot.findViewById(R.id.exp_saved_roots_list);
        browser = tabRoot.findViewById(R.id.exp_browser);
        breadcrumbsRow = tabRoot.findViewById(R.id.exp_breadcrumbs);
        searchInput = tabRoot.findViewById(R.id.exp_search_input);
        searchClear = tabRoot.findViewById(R.id.exp_search_clear);
        filtersPanel = tabRoot.findViewById(R.id.exp_filters_panel);
        filterBadge = tabRoot.findViewById(R.id.exp_filter_badge);
        suggestionsRow = tabRoot.findViewById(R.id.exp_suggestions_row);
        sizeChipsRow = tabRoot.findViewById(R.id.exp_size_chips);
        dateChipsRow = tabRoot.findViewById(R.id.exp_date_chips);
        scopeChipsRow = tabRoot.findViewById(R.id.exp_scope_chips);
        extTitle = tabRoot.findViewById(R.id.exp_ext_title);
        extChipsRow = tabRoot.findViewById(R.id.exp_ext_chips);
        categoryTabsRow = tabRoot.findViewById(R.id.exp_category_tabs);
        summaryView = tabRoot.findViewById(R.id.exp_summary);
        selectAllBtn = tabRoot.findViewById(R.id.exp_btn_select_all);
        resetBtn = tabRoot.findViewById(R.id.exp_btn_reset);
        selectionBar = tabRoot.findViewById(R.id.exp_selection_bar);
        selCount = tabRoot.findViewById(R.id.exp_sel_count);
        selRename = tabRoot.findViewById(R.id.exp_sel_rename);
        selDetails = tabRoot.findViewById(R.id.exp_sel_details);
        loading = tabRoot.findViewById(R.id.exp_loading);
        folderEmpty = tabRoot.findViewById(R.id.exp_folder_empty);
        itemsContainer = tabRoot.findViewById(R.id.exp_items_container);
        viewToggleBtn = tabRoot.findViewById(R.id.exp_btn_view_toggle);

        FoldaUiKit.applyWeight(tabRoot.findViewById(R.id.exp_empty_title), 600);
        FoldaUiKit.applyWeight(tabRoot.findViewById(R.id.exp_btn_pick_folder), 600);
        FoldaUiKit.applyWeight(tabRoot.findViewById(R.id.exp_btn_pick_files), 500);
    }

    private void bindActions() {
        tabRoot.findViewById(R.id.exp_btn_pick_folder).setOnClickListener(v -> host.requestOpenTree());
        tabRoot.findViewById(R.id.exp_btn_pick_files).setOnClickListener(v -> host.requestOpenFiles());
        tabRoot.findViewById(R.id.exp_btn_change_root).setOnClickListener(v -> host.requestOpenTree());

        tabRoot.findViewById(R.id.exp_btn_pin).setOnClickListener(v -> pinCurrentFolder());
        tabRoot.findViewById(R.id.exp_btn_new_folder).setOnClickListener(v -> promptNewFolder());
        viewToggleBtn.setOnClickListener(v -> {
            gridMode = !gridMode;
            PrefsStore.setViewMode(activity, gridMode ? PrefsStore.VIEW_GRID : PrefsStore.VIEW_LIST);
            updateViewToggleIcon();
            renderFiltered();
        });
        tabRoot.findViewById(R.id.exp_btn_sort).setOnClickListener(v ->
                FoldaToolDialogs.showSortDialog(activity, backdropRoot,
                        filterState.sortField, filterState.sortAsc, (field, asc) -> {
                            filterState.sortField = field;
                            filterState.sortAsc = asc;
                            PrefsStore.setSortBy(activity, field.name().toLowerCase(Locale.ROOT));
                            PrefsStore.setSortAsc(activity, asc);
                            renderFiltered();
                        }));
        tabRoot.findViewById(R.id.exp_btn_zip_folder).setOnClickListener(v -> {
            List<SafFileHelper.DocEntry> files = new ArrayList<>();
            for (SafFileHelper.DocEntry e : visibleEntries) {
                if (!e.isDirectory) files.add(e);
            }
            if (!files.isEmpty()) host.requestCreateZip(files);
        });

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void afterTextChanged(Editable s) {}
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                filterState.query = s == null ? "" : s.toString();
                searchClear.setVisibility(filterState.query.isEmpty() ? View.GONE : View.VISIBLE);
                renderFiltered();
            }
        });
        searchInput.setOnEditorActionListener((v, actionId, event) -> {
            if (!filterState.query.trim().isEmpty()) {
                PrefsStore.recordRecentSearch(activity, filterState.query.trim());
                renderSuggestions();
            }
            return true;
        });
        searchClear.setOnClickListener(v -> searchInput.setText(""));
        tabRoot.findViewById(R.id.exp_btn_toggle_filters).setOnClickListener(v -> {
            filtersExpanded = !filtersExpanded;
            FoldaUiKit.animateLayoutChange((ViewGroup) tabRoot);
            filtersPanel.setVisibility(filtersExpanded ? View.VISIBLE : View.GONE);
        });

        selectAllBtn.setOnClickListener(v -> {
            if (selectedUris.size() == visibleEntries.size() && !visibleEntries.isEmpty()) {
                selectedUris.clear();
            } else {
                selectedUris.clear();
                for (SafFileHelper.DocEntry e : visibleEntries) selectedUris.add(e.uri.toString());
            }
            renderSelectionBar();
            renderFiltered();
        });
        resetBtn.setOnClickListener(v -> {
            filterState.resetAll();
            searchInput.setText("");
            reloadCurrentFolder();
        });

        // Selection bar actions
        tabRoot.findViewById(R.id.exp_sel_copy).setOnClickListener(v -> {
            List<SafFileHelper.DocEntry> sel = getSelectedEntries();
            if (!sel.isEmpty()) host.requestCopyMoveDest(false, sel);
        });
        tabRoot.findViewById(R.id.exp_sel_move).setOnClickListener(v -> {
            List<SafFileHelper.DocEntry> sel = getSelectedEntries();
            if (!sel.isEmpty()) host.requestCopyMoveDest(true, sel);
        });
        selRename.setOnClickListener(v -> {
            List<SafFileHelper.DocEntry> sel = getSelectedEntries();
            if (sel.size() == 1) promptRename(sel.get(0));
        });
        selDetails.setOnClickListener(v -> {
            List<SafFileHelper.DocEntry> sel = getSelectedEntries();
            if (sel.size() == 1) FoldaToolDialogs.showFileDetails(activity, backdropRoot, sel.get(0));
        });
        tabRoot.findViewById(R.id.exp_sel_share).setOnClickListener(v -> shareSelected());
        tabRoot.findViewById(R.id.exp_sel_zip).setOnClickListener(v -> {
            List<SafFileHelper.DocEntry> sel = new ArrayList<>();
            for (SafFileHelper.DocEntry e : getSelectedEntries()) {
                if (!e.isDirectory) sel.add(e);
            }
            if (!sel.isEmpty()) host.requestCreateZip(sel);
        });
        tabRoot.findViewById(R.id.exp_sel_delete).setOnClickListener(v -> confirmDeleteSelected());
    }

    public void focusSearch() {
        searchInput.requestFocus();
    }

    public void clearSearchOrSelection() {
        if (!selectedUris.isEmpty()) {
            selectedUris.clear();
            renderSelectionBar();
            renderFiltered();
        } else if (!filterState.query.isEmpty()) {
            searchInput.setText("");
        }
    }

    public void syncPreferencesFromSettings() {
        gridMode = PrefsStore.VIEW_GRID.equals(PrefsStore.getViewMode(activity));
        filterState.sortField = parseSortField(PrefsStore.getSortBy(activity));
        filterState.sortAsc = PrefsStore.isSortAsc(activity);
        updateViewToggleIcon();
        refreshSavedRoots();
        if (currentTreeUri != null) renderFiltered();
    }

    public void openTreeRoot(Uri treeUri) {
        if (treeUri == null) return;
        currentTreeUri = treeUri;
        String rootDocId = DocumentsContract.getTreeDocumentId(treeUri);
        String name = SafFileHelper.queryDisplayName(activity, treeUri);
        breadcrumbs.clear();
        breadcrumbs.add(new Crumb(name, rootDocId));
        currentDocId = rootDocId;
        selectedUris.clear();
        onboarding.setVisibility(View.GONE);
        browser.setVisibility(View.VISIBLE);
        renderBreadcrumbs();
        renderSuggestions();
        renderStaticFilterRows();
        reloadCurrentFolder();
        host.onSwitchToExplorer();
    }

    public void refreshAfterExternalOp() {
        refreshSavedRoots();
        if (currentTreeUri != null) {
            selectedUris.clear();
            renderSelectionBar();
            reloadCurrentFolder();
        }
    }

    public boolean navigateUp() {
        if (currentTreeUri == null || breadcrumbs.size() <= 1) return false;
        breadcrumbs.remove(breadcrumbs.size() - 1);
        currentDocId = breadcrumbs.get(breadcrumbs.size() - 1).docId;
        selectedUris.clear();
        renderBreadcrumbs();
        reloadCurrentFolder();
        return true;
    }

    public void refreshSavedRoots() {
        List<UriPermission> perms = SafFileHelper.getPersistedTreePermissions(activity);
        savedRootsList.removeAllViews();
        if (perms.isEmpty()) {
            savedRootsSection.setVisibility(View.GONE);
            return;
        }
        savedRootsSection.setVisibility(View.VISIBLE);
        for (int i = 0; i < perms.size(); i++) {
            Uri uri = perms.get(i).getUri();
            String label = SafFileHelper.queryDisplayName(activity, uri);
            TextView row = new TextView(activity);
            row.setText("📁  " + label);
            row.setTextColor(activity.getColor(R.color.text_primary));
            row.setTextSize(14f);
            row.setBackgroundResource(R.drawable.bg_dialog_item);
            row.setMinimumHeight(FoldaUiKit.dp(savedRootsList, 50));
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            int p = FoldaUiKit.dp(savedRootsList, 10);
            row.setPadding(p, 0, p, 0);
            FoldaUiKit.applyWeight(row, 500);
            row.setOnClickListener(v -> openTreeRoot(uri));
            savedRootsList.addView(row);
            if (i < perms.size() - 1) {
                View div = new View(activity);
                div.setLayoutParams(new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        activity.getResources().getDimensionPixelSize(R.dimen.stroke_hairline)));
                div.setBackgroundResource(R.drawable.bg_divider_gradient);
                savedRootsList.addView(div);
            }
        }
    }

    private void reloadCurrentFolder() {
        if (currentTreeUri == null || currentDocId == null) return;
        loadCancel.set(true);
        AtomicBoolean token = new AtomicBoolean(false);
        loadCancel = token;

        final Uri tree = currentTreeUri;
        final String docId = currentDocId;
        final String label = breadcrumbs.isEmpty() ? "" : breadcrumbs.get(breadcrumbs.size() - 1).label;
        final boolean recursive = filterState.recursive;

        loading.setVisibility(View.VISIBLE);
        itemsContainer.removeAllViews();
        folderEmpty.setVisibility(View.GONE);

        AsyncTaskRunner.runBackground(() -> {
            List<SafFileHelper.DocEntry> loaded = SafFileHelper.listChildren(
                    activity, tree, docId, recursive, "", 1000, token);
            if (token.get()) return;
            AsyncTaskRunner.runOnMain(() -> {
                loading.setVisibility(View.GONE);
                rawEntries.clear();
                rawEntries.addAll(loaded);
                if (!recursive && !label.isEmpty()) {
                    PrefsStore.recordRecent(activity, label, "", tree.toString(), loaded.size());
                    host.onHomeDataChanged();
                }
                renderFiltered();
            });
        });
    }

    private void renderBreadcrumbs() {
        breadcrumbsRow.removeAllViews();
        for (int i = 0; i < breadcrumbs.size(); i++) {
            final int idx = i;
            Crumb c = breadcrumbs.get(i);
            TextView chip = makeChip(c.label, i == breadcrumbs.size() - 1);
            chip.setOnClickListener(v -> {
                if (idx == breadcrumbs.size() - 1) return;
                while (breadcrumbs.size() > idx + 1) {
                    breadcrumbs.remove(breadcrumbs.size() - 1);
                }
                currentDocId = breadcrumbs.get(breadcrumbs.size() - 1).docId;
                selectedUris.clear();
                renderBreadcrumbs();
                reloadCurrentFolder();
            });
            breadcrumbsRow.addView(chip);
            if (i < breadcrumbs.size() - 1) {
                TextView sep = new TextView(activity);
                sep.setText("›");
                sep.setTextColor(activity.getColor(R.color.text_subtle));
                sep.setPadding(FoldaUiKit.dp(breadcrumbsRow, 4), 0, FoldaUiKit.dp(breadcrumbsRow, 4), 0);
                breadcrumbsRow.addView(sep);
            }
        }
    }

    private void renderSuggestions() {
        suggestionsRow.removeAllViews();
        List<String> recent = PrefsStore.getRecentSearches(activity);
        String[] ops = {"ext:pdf", "type:image", "type:code", ">5mb", "<500kb"};
        for (String q : recent) {
            TextView chip = makeChip("↺ " + q, false);
            chip.setOnClickListener(v -> {
                searchInput.setText(q);
                searchInput.setSelection(q.length());
            });
            suggestionsRow.addView(chip);
            addSpacer(suggestionsRow, 6);
        }
        for (String op : ops) {
            TextView chip = makeChip(op, false);
            chip.setOnClickListener(v -> {
                String current = searchInput.getText().toString().trim();
                String next = current.isEmpty() ? op : (current + " " + op);
                searchInput.setText(next);
                searchInput.setSelection(next.length());
            });
            suggestionsRow.addView(chip);
            addSpacer(suggestionsRow, 6);
        }
    }

    private void renderStaticFilterRows() {
        // Size buckets
        sizeChipsRow.removeAllViews();
        ExplorerFilterEngine.SizeBucket[] sizes = ExplorerFilterEngine.SizeBucket.values();
        int[] sizeLabels = {
                R.string.explorer_size_all, R.string.explorer_size_small,
                R.string.explorer_size_medium, R.string.explorer_size_large, R.string.explorer_size_xlarge
        };
        for (int i = 0; i < sizes.length; i++) {
            final ExplorerFilterEngine.SizeBucket b = sizes[i];
            TextView chip = makeChip(activity.getString(sizeLabels[i]), filterState.sizeBucket == b);
            chip.setOnClickListener(v -> {
                filterState.sizeBucket = b;
                renderStaticFilterRows();
                renderFiltered();
            });
            sizeChipsRow.addView(chip);
            addSpacer(sizeChipsRow, 6);
        }

        // Date buckets
        dateChipsRow.removeAllViews();
        ExplorerFilterEngine.DateBucket[] dates = ExplorerFilterEngine.DateBucket.values();
        int[] dateLabels = {
                R.string.explorer_date_all, R.string.explorer_date_today,
                R.string.explorer_date_week, R.string.explorer_date_month, R.string.explorer_date_year
        };
        for (int i = 0; i < dates.length; i++) {
            final ExplorerFilterEngine.DateBucket b = dates[i];
            TextView chip = makeChip(activity.getString(dateLabels[i]), filterState.dateBucket == b);
            chip.setOnClickListener(v -> {
                filterState.dateBucket = b;
                renderStaticFilterRows();
                renderFiltered();
            });
            dateChipsRow.addView(chip);
            addSpacer(dateChipsRow, 6);
        }

        // Scope toggle (Current vs Recursive)
        scopeChipsRow.removeAllViews();
        TextView cur = makeChip(activity.getString(R.string.explorer_scope_current), !filterState.recursive);
        TextView rec = makeChip(activity.getString(R.string.explorer_scope_recursive), filterState.recursive);
        cur.setOnClickListener(v -> {
            if (filterState.recursive) {
                filterState.recursive = false;
                renderStaticFilterRows();
                reloadCurrentFolder();
            }
        });
        rec.setOnClickListener(v -> {
            if (!filterState.recursive) {
                filterState.recursive = true;
                renderStaticFilterRows();
                reloadCurrentFolder();
            }
        });
        scopeChipsRow.addView(cur);
        addSpacer(scopeChipsRow, 6);
        scopeChipsRow.addView(rec);
    }

    private void renderFiltered() {
        ExplorerFilterEngine.Result res = ExplorerFilterEngine.apply(rawEntries, filterState);
        visibleEntries.clear();
        visibleEntries.addAll(res.items);

        int activeCount = filterState.activeFilterCount();
        if (activeCount > 0) {
            filterBadge.setText(String.valueOf(activeCount));
            filterBadge.setVisibility(View.VISIBLE);
        } else {
            filterBadge.setVisibility(View.GONE);
        }
        resetBtn.setVisibility(activeCount > 0 || !filterState.query.isEmpty()
                || filterState.category != SafFileHelper.Category.ALL ? View.VISIBLE : View.GONE);

        // Dynamic Top-12 extensions
        extChipsRow.removeAllViews();
        if (res.topExtensions.isEmpty()) {
            extTitle.setVisibility(View.GONE);
        } else {
            extTitle.setVisibility(View.VISIBLE);
            for (Map.Entry<String, Integer> ext : res.topExtensions) {
                String key = ext.getKey();
                boolean selected = filterState.selectedExtensions.contains(key);
                TextView chip = makeChip("." + key + " (" + ext.getValue() + ")", selected);
                chip.setOnClickListener(v -> {
                    if (selected) filterState.selectedExtensions.remove(key);
                    else filterState.selectedExtensions.add(key);
                    renderFiltered();
                });
                extChipsRow.addView(chip);
                addSpacer(extChipsRow, 6);
            }
        }

        // Category tabs with live counts
        categoryTabsRow.removeAllViews();
        SafFileHelper.Category[] cats = SafFileHelper.Category.values();
        int[] labels = {
                R.string.explorer_cat_all, R.string.explorer_cat_images, R.string.explorer_cat_docs,
                R.string.explorer_cat_media, R.string.explorer_cat_code, R.string.explorer_cat_archives,
                R.string.explorer_cat_other
        };
        for (int i = 0; i < cats.length; i++) {
            final SafFileHelper.Category cat = cats[i];
            int count = res.categoryCounts.getOrDefault(cat, 0);
            TextView chip = makeChip(activity.getString(labels[i]) + " " + count, filterState.category == cat);
            chip.setOnClickListener(v -> {
                filterState.category = cat;
                renderFiltered();
            });
            categoryTabsRow.addView(chip);
            addSpacer(categoryTabsRow, 6);
        }

        // Summary bar
        summaryView.setText(res.items.size() + " · " + SafFileHelper.formatBytes(res.totalBytes));
        selectAllBtn.setText(selectedUris.size() == visibleEntries.size() && !visibleEntries.isEmpty()
                ? R.string.action_deselect_all : R.string.action_select_all);

        renderSelectionBar();
        renderItems(res.items, res.parsedQuery.terms);
    }

    private void renderItems(List<SafFileHelper.DocEntry> items, List<String> terms) {
        itemsContainer.removeAllViews();
        if (items.isEmpty()) {
            folderEmpty.setVisibility(View.VISIBLE);
            return;
        }
        folderEmpty.setVisibility(View.GONE);
        LayoutInflater inflater = LayoutInflater.from(activity);
        int hlBg = activity.getColor(R.color.highlight_bg);
        int hlFg = activity.getColor(R.color.highlight_text);

        if (gridMode) {
            int gap = activity.getResources().getDimensionPixelSize(R.dimen.card_gap);
            for (int i = 0; i < items.size(); i += 2) {
                LinearLayout row = new LinearLayout(activity);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                if (i > 0) lp.topMargin = gap;
                row.setLayoutParams(lp);
                row.addView(bindGridItem(inflater, items.get(i), terms, hlBg, hlFg));
                Space sp = new Space(activity);
                sp.setLayoutParams(new LinearLayout.LayoutParams(gap, 1));
                row.addView(sp);
                if (i + 1 < items.size()) {
                    row.addView(bindGridItem(inflater, items.get(i + 1), terms, hlBg, hlFg));
                } else {
                    View empty = new View(activity);
                    empty.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
                    row.addView(empty);
                }
                itemsContainer.addView(row);
            }
        } else {
            for (int i = 0; i < items.size(); i++) {
                View row = bindListItem(inflater, items.get(i), terms, hlBg, hlFg);
                itemsContainer.addView(row);
                if (i < items.size() - 1) {
                    View div = new View(activity);
                    div.setLayoutParams(new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            activity.getResources().getDimensionPixelSize(R.dimen.stroke_hairline)));
                    div.setBackgroundResource(R.drawable.bg_divider_gradient);
                    itemsContainer.addView(div);
                }
            }
        }
    }

    private View bindListItem(
            LayoutInflater inflater,
            SafFileHelper.DocEntry entry,
            List<String> terms,
            int hlBg,
            int hlFg) {
        View row = inflater.inflate(R.layout.item_explorer_row, itemsContainer, false);
        ImageView check = row.findViewById(R.id.exp_row_check);
        ImageView icon = row.findViewById(R.id.exp_row_icon);
        TextView name = row.findViewById(R.id.exp_row_name);
        TextView meta = row.findViewById(R.id.exp_row_meta);
        TextView badge = row.findViewById(R.id.exp_row_badge);

        boolean selecting = !selectedUris.isEmpty();
        boolean isSelected = selectedUris.contains(entry.uri.toString());
        check.setVisibility(selecting ? View.VISIBLE : View.GONE);
        check.setImageResource(isSelected ? R.drawable.ic_checkbox_on : R.drawable.ic_checkbox_off);

        bindFileIcon(icon, entry);
        name.setText(ExplorerFilterEngine.highlightTerms(entry.name, terms, hlBg, hlFg));
        FoldaUiKit.applyWeight(name, 500);
        String metaText = entry.isDirectory
                ? SafFileHelper.formatDate(activity, entry.lastModified)
                : SafFileHelper.formatBytes(entry.size) + " · " + SafFileHelper.formatDate(activity, entry.lastModified);
        if (filterState.recursive && entry.relativePath.contains("/")) {
            metaText = entry.relativePath + " · " + metaText;
        }
        meta.setText(metaText);
        if (!entry.isDirectory && !entry.extension.isEmpty()) {
            badge.setText(entry.extension.toUpperCase(Locale.ROOT));
            badge.setVisibility(View.VISIBLE);
        }

        row.setOnClickListener(v -> onItemClick(entry));
        row.setOnLongClickListener(v -> {
            FoldaUiKit.hapticTap(v);
            toggleSelection(entry);
            return true;
        });
        return row;
    }

    private View bindGridItem(
            LayoutInflater inflater,
            SafFileHelper.DocEntry entry,
            List<String> terms,
            int hlBg,
            int hlFg) {
        View card = inflater.inflate(R.layout.item_explorer_grid, itemsContainer, false);
        ImageView icon = card.findViewById(R.id.exp_grid_icon);
        ImageView check = card.findViewById(R.id.exp_grid_check);
        TextView badge = card.findViewById(R.id.exp_grid_badge);
        TextView name = card.findViewById(R.id.exp_grid_name);
        TextView meta = card.findViewById(R.id.exp_grid_meta);

        boolean selecting = !selectedUris.isEmpty();
        boolean isSelected = selectedUris.contains(entry.uri.toString());
        check.setVisibility(selecting ? View.VISIBLE : View.GONE);
        check.setImageResource(isSelected ? R.drawable.ic_checkbox_on : R.drawable.ic_checkbox_off);
        if (!selecting && !entry.isDirectory && !entry.extension.isEmpty()) {
            badge.setText(entry.extension.toUpperCase(Locale.ROOT));
            badge.setVisibility(View.VISIBLE);
        }
        bindFileIcon(icon, entry);
        name.setText(ExplorerFilterEngine.highlightTerms(entry.name, terms, hlBg, hlFg));
        FoldaUiKit.applyWeight(name, 500);
        meta.setText(entry.isDirectory
                ? SafFileHelper.formatDate(activity, entry.lastModified)
                : SafFileHelper.formatBytes(entry.size));

        card.setOnClickListener(v -> onItemClick(entry));
        card.setOnLongClickListener(v -> {
            FoldaUiKit.hapticTap(v);
            toggleSelection(entry);
            return true;
        });
        return card;
    }

    private void bindFileIcon(ImageView icon, SafFileHelper.DocEntry entry) {
        if (entry.isDirectory) {
            icon.setImageResource(R.drawable.ic_glyph_folder);
            icon.setImageTintList(null);
            return;
        }
        int res;
        int colorRes;
        if (SafFileHelper.isPdf(entry)) {
            res = R.drawable.ic_pdf;
            colorRes = R.color.cat_documents;
        } else if (entry.category == SafFileHelper.Category.IMAGES) {
            res = R.drawable.ic_file_image;
            colorRes = R.color.cat_images;
        } else if (entry.category == SafFileHelper.Category.MEDIA) {
            res = R.drawable.ic_file_media;
            colorRes = R.color.cat_media;
        } else if (entry.category == SafFileHelper.Category.ARCHIVES) {
            res = R.drawable.ic_archive;
            colorRes = R.color.cat_archives;
        } else if (entry.category == SafFileHelper.Category.CODE) {
            res = R.drawable.ic_glyph_documents;
            colorRes = R.color.cat_code;
        } else {
            res = R.drawable.ic_glyph_documents;
            colorRes = R.color.cat_other;
        }
        icon.setImageResource(res);
        icon.setImageTintList(ColorStateList.valueOf(activity.getColor(colorRes)));
    }

    private void onItemClick(SafFileHelper.DocEntry entry) {
        if (!selectedUris.isEmpty()) {
            toggleSelection(entry);
            return;
        }
        if (entry.isDirectory) {
            breadcrumbs.add(new Crumb(entry.name, entry.documentId));
            currentDocId = entry.documentId;
            renderBreadcrumbs();
            reloadCurrentFolder();
        } else {
            QuickPreviewSheet.show(activity, backdropRoot, entry, single -> {
                List<SafFileHelper.DocEntry> list = new ArrayList<>();
                list.add(single);
                host.requestCreateZip(list);
            });
        }
    }

    private void toggleSelection(SafFileHelper.DocEntry entry) {
        String key = entry.uri.toString();
        if (selectedUris.contains(key)) selectedUris.remove(key);
        else selectedUris.add(key);
        renderSelectionBar();
        renderFiltered();
    }

    private void renderSelectionBar() {
        int count = selectedUris.size();
        selectionBar.setVisibility(count > 0 ? View.VISIBLE : View.GONE);
        if (count > 0) {
            selCount.setText(activity.getString(R.string.explorer_selected_count, count));
            selRename.setVisibility(count == 1 ? View.VISIBLE : View.GONE);
            selDetails.setVisibility(count == 1 ? View.VISIBLE : View.GONE);
        }
    }

    private List<SafFileHelper.DocEntry> getSelectedEntries() {
        List<SafFileHelper.DocEntry> list = new ArrayList<>();
        for (SafFileHelper.DocEntry e : rawEntries) {
            if (selectedUris.contains(e.uri.toString())) list.add(e);
        }
        return list;
    }

    private void pinCurrentFolder() {
        if (currentTreeUri == null || breadcrumbs.isEmpty()) return;
        String label = breadcrumbs.get(breadcrumbs.size() - 1).label;
        List<PrefsStore.ShortcutEntry> custom = PrefsStore.getCustomShortcuts(activity);
        custom.add(new PrefsStore.ShortcutEntry(label, "", currentTreeUri.toString()));
        PrefsStore.saveCustomShortcuts(activity, custom);
        host.onHomeDataChanged();
        Toast.makeText(activity, R.string.action_pinned, Toast.LENGTH_SHORT).show();
    }

    private void promptNewFolder() {
        if (currentTreeUri == null || currentDocId == null) return;
        FoldaDialogs.showTextPrompt(
                activity, backdropRoot,
                activity.getString(R.string.explorer_new_folder),
                activity.getString(R.string.explorer_folder_name_hint),
                "",
                activity.getString(R.string.action_save),
                raw -> {
                    String safe = SafFileHelper.sanitizeFileName(raw);
                    if (safe == null) return;
                    Uri parentUri = DocumentsContract.buildDocumentUriUsingTree(currentTreeUri, currentDocId);
                    AsyncTaskRunner.runBackground(() -> {
                        try {
                            SafFileHelper.createDirectory(activity, parentUri, safe);
                            AsyncTaskRunner.runOnMain(this::reloadCurrentFolder);
                        } catch (Exception e) {
                            AsyncTaskRunner.runOnMain(() -> Toast.makeText(activity,
                                    activity.getString(R.string.action_error, e.getMessage()),
                                    Toast.LENGTH_SHORT).show());
                        }
                    });
                });
    }

    private void promptRename(SafFileHelper.DocEntry entry) {
        if (!entry.canRename()) {
            Toast.makeText(activity, R.string.action_cancelled, Toast.LENGTH_SHORT).show();
            return;
        }
        FoldaDialogs.showTextPrompt(
                activity, backdropRoot,
                activity.getString(R.string.action_rename),
                entry.name,
                entry.name,
                activity.getString(R.string.action_save),
                raw -> {
                    String safe = SafFileHelper.sanitizeFileName(raw);
                    if (safe == null) return;
                    AsyncTaskRunner.runBackground(() -> {
                        try {
                            SafFileHelper.renameDocument(activity, entry.uri, safe);
                            AsyncTaskRunner.runOnMain(() -> {
                                selectedUris.clear();
                                reloadCurrentFolder();
                            });
                        } catch (Exception e) {
                            AsyncTaskRunner.runOnMain(() -> Toast.makeText(activity,
                                    activity.getString(R.string.action_error, e.getMessage()),
                                    Toast.LENGTH_SHORT).show());
                        }
                    });
                });
    }

    private void shareSelected() {
        List<SafFileHelper.DocEntry> sel = getSelectedEntries();
        ArrayList<Uri> uris = new ArrayList<>();
        for (SafFileHelper.DocEntry e : sel) {
            if (!e.isDirectory) uris.add(e.uri);
        }
        if (uris.isEmpty()) return;
        if (uris.size() == 1) {
            SafFileHelper.shareUri(activity, uris.get(0), sel.get(0).mimeType,
                    activity.getString(R.string.action_share));
            return;
        }
        Intent intent = new Intent(Intent.ACTION_SEND_MULTIPLE);
        intent.setType("*/*");
        intent.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            activity.startActivity(Intent.createChooser(intent, activity.getString(R.string.action_share)));
        } catch (Exception ignored) {
        }
    }

    private void confirmDeleteSelected() {
        List<SafFileHelper.DocEntry> sel = getSelectedEntries();
        if (sel.isEmpty()) return;
        FoldaDialogs.showConfirmDialog(
                activity, backdropRoot,
                activity.getString(R.string.action_confirm_delete_title),
                activity.getString(R.string.action_confirm_delete_body, sel.size()),
                activity.getString(R.string.action_delete),
                true,
                () -> {
                    FoldaDialogs.ProgressHandle p = FoldaDialogs.showProgress(
                            activity, backdropRoot, activity.getString(R.string.action_delete), "");
                    AsyncTaskRunner.runBackground(() -> {
                        int deleted = 0;
                        for (int i = 0; i < sel.size(); i++) {
                            if (p.cancelled.get()) break;
                            SafFileHelper.DocEntry e = sel.get(i);
                            p.update(e.name, i + 1, sel.size());
                            if (e.canDelete() && SafFileHelper.deleteDocument(activity, e.uri)) {
                                deleted++;
                            }
                        }
                        int finalDeleted = deleted;
                        AsyncTaskRunner.runOnMain(() -> {
                            p.dismiss();
                            selectedUris.clear();
                            Toast.makeText(activity,
                                    activity.getString(R.string.explorer_deleted_count, finalDeleted),
                                    Toast.LENGTH_SHORT).show();
                            reloadCurrentFolder();
                        });
                    });
                });
    }

    private void updateViewToggleIcon() {
        viewToggleBtn.setImageResource(gridMode ? R.drawable.ic_view_list : R.drawable.ic_view_grid);
    }

    private TextView makeChip(String text, boolean active) {
        TextView chip = new TextView(activity);
        chip.setText(text);
        chip.setTextSize(12f);
        chip.setFontFeatureSettings("tnum");
        chip.setGravity(android.view.Gravity.CENTER);
        chip.setSingleLine(true);
        chip.setMinHeight(FoldaUiKit.dp(tabRoot, 48));
        int ph = FoldaUiKit.dp(tabRoot, 12);
        chip.setPadding(ph, 0, ph, 0);
        chip.setBackgroundResource(active ? R.drawable.bg_chip_active : R.drawable.bg_chip_inactive);
        chip.setTextColor(activity.getColor(active ? R.color.chip_active_text : R.color.text_secondary));
        FoldaUiKit.applyWeight(chip, active ? 600 : 500);
        return chip;
    }

    private void addSpacer(LinearLayout row, int dpWidth) {
        Space s = new Space(activity);
        s.setLayoutParams(new LinearLayout.LayoutParams(FoldaUiKit.dp(row, dpWidth), 1));
        row.addView(s);
    }
}
