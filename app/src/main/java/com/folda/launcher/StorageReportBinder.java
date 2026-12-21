package com.folda.launcher;

import android.app.Activity;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Modular UI binder for the 5 Storage Intelligence views:
 * Overview (KPI + Donut), Subfolders (in-memory drill-down), Largest (filters & sort),
 * Duplicates (protected batch presets), and Hygiene (empty/temp/stale cleanup).
 */
public final class StorageReportBinder {
    public enum Tab {
        OVERVIEW, FOLDERS, LARGEST, DUPLICATES, HYGIENE
    }

    public enum SortMode {
        SIZE, DATE, NAME
    }

    public interface Host {
        void onSwitchTab(Tab tab);
        void onCategoryInspect(SafFileHelper.Category category);
        void onDrillPathChanged(String nextPath);
        void onLargestFilterChanged(SafFileHelper.Category category, long minBytes, SortMode sortMode);
        void onToggleSelect(SafFileHelper.DocEntry entry);
        void onApplyDuplicatePreset(int mode); // 0=newest, 1=oldest, 2=shortest, 3=clear
        void onPreviewEntry(SafFileHelper.DocEntry entry);
        void onSingleDelete(SafFileHelper.DocEntry entry);
    }

    private static final SafFileHelper.Category[] CAT_ORDER = {
            SafFileHelper.Category.IMAGES,
            SafFileHelper.Category.DOCUMENTS,
            SafFileHelper.Category.MEDIA,
            SafFileHelper.Category.CODE,
            SafFileHelper.Category.ARCHIVES,
            SafFileHelper.Category.OTHER
    };

    private static final int[] CAT_COLORS = {
            R.color.cat_images,
            R.color.cat_documents,
            R.color.cat_media,
            R.color.cat_code,
            R.color.cat_archives,
            R.color.cat_other
    };

    private static final int[] CAT_LABELS = {
            R.string.explorer_cat_images,
            R.string.explorer_cat_docs,
            R.string.explorer_cat_media,
            R.string.explorer_cat_code,
            R.string.explorer_cat_archives,
            R.string.explorer_cat_other
    };

    private StorageReportBinder() {}

    public static void renderOverview(
            Activity act,
            LinearLayout container,
            StorageAuditEngine.AuditReport report,
            PrefsStore.StorageScanSnapshot previousSnapshot,
            SafFileHelper.Category selectedCat,
            boolean animateCharts,
            Host host) {
        if (report.truncated) {
            TextView warn = new TextView(act);
            warn.setText(R.string.storage_truncated_warn);
            warn.setTextColor(act.getColor(R.color.warning_text));
            warn.setBackgroundResource(R.drawable.bg_panel_group);
            warn.setTextSize(12f);
            int p = dp(container, 12);
            warn.setPadding(p, p, p, p);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(container, 10);
            warn.setLayoutParams(lp);
            container.addView(warn);
        }

        // Delta badge if prior scan exists
        if (previousSnapshot != null && previousSnapshot.totalBytes > 0L) {
            long diff = report.totalBytes - previousSnapshot.totalBytes;
            TextView delta = new TextView(act);
            delta.setTextSize(12f);
            delta.setFontFeatureSettings("tnum");
            delta.setBackgroundResource(R.drawable.bg_mono_pill);
            int ph = dp(container, 12);
            int pv = dp(container, 6);
            delta.setPadding(ph, pv, ph, pv);
            if (diff < 0L) {
                delta.setText(act.getString(R.string.storage_delta_less, SafFileHelper.formatBytes(-diff)));
                delta.setTextColor(act.getColor(R.color.status_dot));
            } else if (diff > 0L) {
                delta.setText(act.getString(R.string.storage_delta_more, SafFileHelper.formatBytes(diff)));
                delta.setTextColor(act.getColor(R.color.warning_text));
            } else {
                delta.setText(R.string.storage_delta_same);
                delta.setTextColor(act.getColor(R.color.text_muted));
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(container, 10);
            delta.setLayoutParams(lp);
            container.addView(delta);
        }

        // 2x2 KPI Grid
        LinearLayout row1 = makeKpiRow(act, container);
        row1.addView(makeKpiTile(act, container,
                act.getString(R.string.storage_kpi_scanned),
                SafFileHelper.formatBytes(report.totalBytes),
                report.rootLabel,
                R.color.text_primary,
                () -> host.onSwitchTab(Tab.FOLDERS)));
        row1.addView(makeGap(container, 8));
        row1.addView(makeKpiTile(act, container,
                act.getString(R.string.storage_kpi_reclaimable),
                SafFileHelper.formatBytes(report.totalReclaimableBytes),
                report.duplicateGroups.size() + " grp",
                report.totalReclaimableBytes > 0 ? R.color.warning_text : R.color.status_dot,
                () -> host.onSwitchTab(Tab.DUPLICATES)));
        container.addView(row1);

        LinearLayout row2 = makeKpiRow(act, container);
        row2.addView(makeKpiTile(act, container,
                act.getString(R.string.storage_kpi_elements),
                report.totalFiles + " / " + report.totalDirs,
                String.format(Locale.ROOT, "%.1fs", report.scanDurationMs / 1000.0),
                R.color.text_primary,
                () -> host.onSwitchTab(Tab.LARGEST)));
        row2.addView(makeGap(container, 8));
        row2.addView(makeKpiTile(act, container,
                act.getString(R.string.storage_kpi_clutter),
                String.valueOf(report.totalAnomaliesCount()),
                SafFileHelper.formatBytes(report.hygieneBytes()),
                report.totalAnomaliesCount() > 0 ? R.color.cat_archives : R.color.status_dot,
                () -> host.onSwitchTab(Tab.HYGIENE)));
        container.addView(row2);

        // Donut + Categories Card
        LinearLayout donutCard = makeCard(act, container);
        donutCard.addView(makeSectionTitle(act, container, act.getString(R.string.storage_categories)));

        StorageDonutView donut = new StorageDonutView(act);
        int donutSize = dp(container, 188);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(donutSize, donutSize);
        dlp.gravity = Gravity.CENTER_HORIZONTAL;
        dlp.topMargin = dp(container, 12);
        dlp.bottomMargin = dp(container, 6);
        donut.setLayoutParams(dlp);
        donut.setContentDescription(act.getString(R.string.storage_categories));

        List<StorageDonutView.Segment> segments = new ArrayList<>();
        for (int i = 0; i < CAT_ORDER.length; i++) {
            SafFileHelper.Category c = CAT_ORDER[i];
            long bytes = report.bytesByCategory.getOrDefault(c, 0L);
            int count = report.countByCategory.getOrDefault(c, 0);
            segments.add(new StorageDonutView.Segment(
                    c, act.getString(CAT_LABELS[i]), bytes, count, act.getColor(CAT_COLORS[i])));
        }
        donut.setSelectedCategory(selectedCat);
        donut.setData(segments,
                SafFileHelper.formatBytes(report.totalBytes),
                report.totalFiles + " files",
                animateCharts);
        donut.setOnSegmentClickListener(cat -> {
            host.onCategoryInspect(cat);
        });
        donutCard.addView(donut);

        TextView hint = new TextView(act);
        hint.setText(R.string.storage_donut_hint);
        hint.setTextSize(11f);
        hint.setTextColor(act.getColor(R.color.text_subtle));
        hint.setGravity(Gravity.CENTER_HORIZONTAL);
        hint.setPadding(0, 0, 0, dp(container, 10));
        donutCard.addView(hint);

        long denom = Math.max(1L, report.totalBytes);
        for (int i = 0; i < CAT_ORDER.length; i++) {
            SafFileHelper.Category c = CAT_ORDER[i];
            long bytes = report.bytesByCategory.getOrDefault(c, 0L);
            int count = report.countByCategory.getOrDefault(c, 0);
            int pct = (int) Math.round((bytes * 100.0) / denom);
            boolean active = selectedCat == c;

            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(container, 48));
            row.setBackgroundResource(active ? R.drawable.bg_chip_inactive : R.drawable.bg_dialog_item);
            int p = dp(container, 8);
            row.setPadding(p, p, p, p);

            View dot = new View(act);
            dot.setBackgroundColor(act.getColor(CAT_COLORS[i]));
            LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(container, 10), dp(container, 10));
            dotLp.setMarginEnd(dp(container, 10));
            dot.setLayoutParams(dotLp);
            row.addView(dot);

            TextView label = new TextView(act);
            label.setText(act.getString(CAT_LABELS[i]) + " (" + count + ")");
            label.setTextSize(13f);
            label.setTextColor(act.getColor(R.color.text_primary));
            FoldaUiKit.applyWeight(label, active ? 700 : 500);
            label.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(label);

            TextView val = new TextView(act);
            val.setText(SafFileHelper.formatBytes(bytes) + " · " + pct + "%");
            val.setTextSize(12f);
            val.setFontFeatureSettings("tnum");
            val.setTextColor(act.getColor(R.color.text_subtle));
            row.addView(val);

            row.setOnClickListener(v -> {
                FoldaUiKit.hapticTap(v);
                host.onCategoryInspect(active ? null : c);
            });
            donutCard.addView(row);
        }

        if (selectedCat != null) {
            TextView jumpBtn = new TextView(act);
            jumpBtn.setBackgroundResource(R.drawable.bg_button_primary_small);
            jumpBtn.setTextColor(act.getColor(R.color.accent_foreground));
            jumpBtn.setGravity(Gravity.CENTER);
            jumpBtn.setMinimumHeight(dp(container, 48));
            jumpBtn.setText(act.getString(R.string.storage_inspect_category, categoryLabel(act, selectedCat)));
            FoldaUiKit.applyWeight(jumpBtn, 600);
            LinearLayout.LayoutParams jlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            jlp.topMargin = dp(container, 10);
            jumpBtn.setLayoutParams(jlp);
            jumpBtn.setOnClickListener(v -> {
                host.onLargestFilterChanged(selectedCat, 0L, SortMode.SIZE);
                host.onSwitchTab(Tab.LARGEST);
            });
            donutCard.addView(jumpBtn);
        }
        container.addView(donutCard);

        // Top 5 Subfolders Preview Card
        if (!report.topSubfolders.isEmpty()) {
            LinearLayout subCard = makeCard(act, container);
            subCard.addView(makeSectionTitle(act, container, act.getString(R.string.storage_tab_folders)));
            int limit = Math.min(5, report.topSubfolders.size());
            long baseBytes = Math.max(1L, report.totalBytes);
            for (int i = 0; i < limit; i++) {
                StorageAuditEngine.FolderNode node = report.topSubfolders.get(i);
                subCard.addView(makeSubfolderRow(act, container, node, baseBytes, () -> {
                    host.onDrillPathChanged(node.relativePath);
                    host.onSwitchTab(Tab.FOLDERS);
                }));
            }
            container.addView(subCard);
        }
    }

    public static void renderFolders(
            Activity act,
            LinearLayout container,
            StorageAuditEngine.AuditReport report,
            String drillPath,
            Host host) {
        String safePath = drillPath == null ? "" : drillPath;
        StorageAuditEngine.FolderNode current = report.folderMap.get(safePath);
        if (current == null) {
            safePath = "";
            current = report.folderMap.get("");
        }
        if (current == null) return;

        // Breadcrumb bar
        LinearLayout crumbCard = makeCard(act, container);
        LinearLayout crumbRow = new LinearLayout(act);
        crumbRow.setOrientation(LinearLayout.HORIZONTAL);
        crumbRow.setGravity(Gravity.CENTER_VERTICAL);

        if (!safePath.isEmpty()) {
            TextView upBtn = makeChip(act, container, "← " + act.getString(R.string.action_back), false);
            final String parent = StorageAuditEngine.parentPathOf(safePath);
            upBtn.setOnClickListener(v -> host.onDrillPathChanged(parent));
            crumbRow.addView(upBtn);
            crumbRow.addView(makeGap(container, 8));
        }

        TextView pathTv = new TextView(act);
        pathTv.setText((safePath.isEmpty() ? act.getString(R.string.storage_root_label) : safePath)
                + " · " + SafFileHelper.formatBytes(current.cumulativeBytes)
                + " (" + current.cumulativeFiles + ")");
        pathTv.setTextSize(13f);
        pathTv.setFontFeatureSettings("tnum");
        pathTv.setTextColor(act.getColor(R.color.text_primary));
        FoldaUiKit.applyWeight(pathTv, 600);
        pathTv.setEllipsize(TextUtils.TruncateAt.START);
        pathTv.setMaxLines(1);
        crumbRow.addView(pathTv);
        crumbCard.addView(crumbRow);
        container.addView(crumbCard);

        // Child folders sorted by cumulative size
        List<StorageAuditEngine.FolderNode> subNodes = new ArrayList<>();
        for (String childPath : current.childDirPaths) {
            StorageAuditEngine.FolderNode n = report.folderMap.get(childPath);
            if (n != null) subNodes.add(n);
        }
        subNodes.sort((a, b) -> Long.compare(b.cumulativeBytes, a.cumulativeBytes));

        if (!subNodes.isEmpty()) {
            LinearLayout foldersCard = makeCard(act, container);
            foldersCard.addView(makeSectionTitle(act, container, act.getString(R.string.storage_tab_folders)));
            long denom = Math.max(1L, current.cumulativeBytes);
            for (StorageAuditEngine.FolderNode n : subNodes) {
                foldersCard.addView(makeSubfolderRow(act, container, n, denom, () -> host.onDrillPathChanged(n.relativePath)));
            }
            container.addView(foldersCard);
        }

        // Direct files inside this folder
        List<SafFileHelper.DocEntry> files = new ArrayList<>(current.childFiles);
        files.sort((a, b) -> Long.compare(b.size, a.size));
        if (!files.isEmpty()) {
            LinearLayout filesCard = makeCard(act, container);
            filesCard.addView(makeSectionTitle(act, container,
                    act.getString(R.string.storage_largest) + " (" + files.size() + ")"));
            int limit = Math.min(80, files.size());
            for (int i = 0; i < limit; i++) {
                filesCard.addView(makeFileActionRow(act, container, files.get(i), null, false, host));
            }
            container.addView(filesCard);
        } else if (subNodes.isEmpty()) {
            addEmptyCard(act, container, R.string.storage_subfolders_empty);
        }
    }

    public static void renderLargest(
            Activity act,
            LinearLayout container,
            StorageAuditEngine.AuditReport report,
            SafFileHelper.Category catFilter,
            long minBytesFilter,
            SortMode sortMode,
            Host host) {
        // Filter chips card
        LinearLayout filterCard = makeCard(act, container);

        HorizontalScrollView catScroll = new HorizontalScrollView(act);
        catScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout catRow = new LinearLayout(act);
        catRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView allChip = makeChip(act, container, act.getString(R.string.storage_filter_all), catFilter == null);
        allChip.setOnClickListener(v -> host.onLargestFilterChanged(null, minBytesFilter, sortMode));
        catRow.addView(allChip);
        for (int i = 0; i < CAT_ORDER.length; i++) {
            final SafFileHelper.Category c = CAT_ORDER[i];
            catRow.addView(makeGap(container, 6));
            TextView ch = makeChip(act, container, act.getString(CAT_LABELS[i]), catFilter == c);
            ch.setOnClickListener(v -> host.onLargestFilterChanged(c, minBytesFilter, sortMode));
            catRow.addView(ch);
        }
        catScroll.addView(catRow);
        filterCard.addView(catScroll);

        HorizontalScrollView sizeScroll = new HorizontalScrollView(act);
        sizeScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(container, 8);
        sizeScroll.setLayoutParams(slp);
        LinearLayout sizeRow = new LinearLayout(act);
        sizeRow.setOrientation(LinearLayout.HORIZONTAL);

        long[] thresholds = {0L, 1024L * 1024L, 10L * 1024L * 1024L, 50L * 1024L * 1024L};
        String[] thLabels = {act.getString(R.string.storage_filter_all), "> 1 MB", "> 10 MB", "> 50 MB"};
        for (int i = 0; i < thresholds.length; i++) {
            final long th = thresholds[i];
            if (i > 0) sizeRow.addView(makeGap(container, 6));
            TextView ch = makeChip(act, container, thLabels[i], minBytesFilter == th);
            ch.setOnClickListener(v -> host.onLargestFilterChanged(catFilter, th, sortMode));
            sizeRow.addView(ch);
        }
        sizeRow.addView(makeGap(container, 10));
        SortMode nextSort = sortMode == SortMode.SIZE ? SortMode.DATE
                : (sortMode == SortMode.DATE ? SortMode.NAME : SortMode.SIZE);
        String sortTitle = sortMode == SortMode.SIZE ? "↓ Size" : (sortMode == SortMode.DATE ? "↓ Date" : "↑ Name");
        TextView sortChip = makeChip(act, container, sortTitle, true);
        sortChip.setOnClickListener(v -> host.onLargestFilterChanged(catFilter, minBytesFilter, nextSort));
        sizeRow.addView(sortChip);

        sizeScroll.addView(sizeRow);
        filterCard.addView(sizeScroll);
        container.addView(filterCard);

        List<SafFileHelper.DocEntry> filtered = new ArrayList<>();
        for (SafFileHelper.DocEntry e : report.allFiles) {
            if (catFilter != null && e.category != catFilter) continue;
            if (e.size < minBytesFilter) continue;
            filtered.add(e);
        }
        if (sortMode == SortMode.SIZE) {
            filtered.sort((a, b) -> Long.compare(b.size, a.size));
        } else if (sortMode == SortMode.DATE) {
            filtered.sort((a, b) -> Long.compare(b.lastModified, a.lastModified));
        } else {
            filtered.sort(Comparator.comparing(a -> a.name.toLowerCase(Locale.ROOT)));
        }

        LinearLayout listCard = makeCard(act, container);
        listCard.addView(makeSectionTitle(act, container,
                act.getString(R.string.storage_largest) + " (" + Math.min(50, filtered.size()) + "/" + filtered.size() + ")"));
        if (filtered.isEmpty()) {
            TextView empty = new TextView(act);
            empty.setText("—");
            empty.setTextColor(act.getColor(R.color.text_muted));
            empty.setPadding(0, dp(container, 8), 0, 0);
            listCard.addView(empty);
        } else {
            int limit = Math.min(50, filtered.size());
            for (int i = 0; i < limit; i++) {
                listCard.addView(makeFileActionRow(act, container, filtered.get(i), null, false, host));
            }
        }
        container.addView(listCard);
    }

    public static void renderDuplicates(
            Activity act,
            LinearLayout container,
            StorageAuditEngine.AuditReport report,
            Map<String, SafFileHelper.DocEntry> selectedMap,
            Host host) {
        if (!report.duplicatesScanned || report.duplicateGroups.isEmpty()) {
            addEmptyCard(act, container, R.string.storage_no_duplicates);
            return;
        }

        // Smart Protected Presets Bar
        LinearLayout presetCard = makeCard(act, container);
        HorizontalScrollView scroll = new HorizontalScrollView(act);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);

        TextView newest = makeChip(act, container, act.getString(R.string.storage_keep_newest), false);
        newest.setOnClickListener(v -> host.onApplyDuplicatePreset(0));
        row.addView(newest);
        row.addView(makeGap(container, 6));

        TextView oldest = makeChip(act, container, act.getString(R.string.storage_keep_oldest), false);
        oldest.setOnClickListener(v -> host.onApplyDuplicatePreset(1));
        row.addView(oldest);
        row.addView(makeGap(container, 6));

        TextView shortest = makeChip(act, container, act.getString(R.string.storage_keep_shortest), false);
        shortest.setOnClickListener(v -> host.onApplyDuplicatePreset(2));
        row.addView(shortest);
        row.addView(makeGap(container, 6));

        TextView clear = makeChip(act, container, act.getString(R.string.action_deselect_all), false);
        clear.setOnClickListener(v -> host.onApplyDuplicatePreset(3));
        row.addView(clear);

        scroll.addView(row);
        presetCard.addView(scroll);
        container.addView(presetCard);

        for (int g = 0; g < report.duplicateGroups.size(); g++) {
            StorageAuditEngine.DuplicateGroup group = report.duplicateGroups.get(g);
            LinearLayout groupCard = makeCard(act, container);

            LinearLayout header = new LinearLayout(act);
            header.setOrientation(LinearLayout.HORIZONTAL);
            header.setGravity(Gravity.CENTER_VERTICAL);
            header.setPadding(0, 0, 0, dp(container, 6));

            TextView title = new TextView(act);
            title.setText("#" + (g + 1) + " · " + group.members.size() + " × "
                    + SafFileHelper.formatBytes(group.fileSize));
            title.setTextSize(13f);
            title.setFontFeatureSettings("tnum");
            title.setTextColor(act.getColor(R.color.text_primary));
            FoldaUiKit.applyWeight(title, 600);
            title.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            header.addView(title);

            TextView waste = new TextView(act);
            waste.setText(act.getString(R.string.storage_waste_badge, SafFileHelper.formatBytes(group.wastedBytes())));
            waste.setTextSize(11f);
            waste.setFontFeatureSettings("tnum");
            waste.setTextColor(act.getColor(R.color.warning_text));
            waste.setBackgroundResource(R.drawable.bg_mono_pill);
            int ph = dp(container, 8);
            int pv = dp(container, 3);
            waste.setPadding(ph, pv, ph, pv);
            header.addView(waste);
            groupCard.addView(header);

            for (SafFileHelper.DocEntry m : group.members) {
                groupCard.addView(makeFileActionRow(act, container, m, selectedMap, true, host));
            }
            container.addView(groupCard);
        }
    }

    public static void renderHygiene(
            Activity act,
            LinearLayout container,
            StorageAuditEngine.AuditReport report,
            Map<String, SafFileHelper.DocEntry> selectedMap,
            Host host) {
        if (report.totalAnomaliesCount() == 0) {
            addEmptyCard(act, container, R.string.storage_hygiene_clean);
            return;
        }
        if (!report.tempFiles.isEmpty()) {
            addHygieneSection(act, container, act.getString(R.string.storage_hygiene_temp_files),
                    report.tempFiles, selectedMap, host);
        }
        if (!report.emptyFiles.isEmpty()) {
            addHygieneSection(act, container, act.getString(R.string.storage_hygiene_empty_files),
                    report.emptyFiles, selectedMap, host);
        }
        if (!report.emptyDirs.isEmpty()) {
            LinearLayout dirCard = makeCard(act, container);
            dirCard.addView(makeSectionTitle(act, container,
                    act.getString(R.string.storage_hygiene_empty_dirs) + " (" + report.emptyDirs.size() + ")"));
            int limit = Math.min(40, report.emptyDirs.size());
            for (int i = 0; i < limit; i++) {
                StorageAuditEngine.FolderNode dir = report.emptyDirs.get(i);
                if (dir.dirEntry != null) {
                    dirCard.addView(makeFileActionRow(act, container, dir.dirEntry, selectedMap, true, host));
                }
            }
            container.addView(dirCard);
        }
        if (!report.staleFiles.isEmpty()) {
            addHygieneSection(act, container,
                    act.getString(R.string.storage_hygiene_stale_files, report.staleDays),
                    report.staleFiles, selectedMap, host);
        }
    }

    private static void addHygieneSection(
            Activity act,
            LinearLayout container,
            String title,
            List<SafFileHelper.DocEntry> items,
            Map<String, SafFileHelper.DocEntry> selectedMap,
            Host host) {
        LinearLayout card = makeCard(act, container);
        card.addView(makeSectionTitle(act, container, title + " (" + items.size() + ")"));
        int limit = Math.min(40, items.size());
        for (int i = 0; i < limit; i++) {
            card.addView(makeFileActionRow(act, container, items.get(i), selectedMap, true, host));
        }
        container.addView(card);
    }

    private static View makeSubfolderRow(
            Activity act,
            LinearLayout parent,
            StorageAuditEngine.FolderNode node,
            long denomBytes,
            Runnable onClick) {
        LinearLayout wrap = new LinearLayout(act);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setBackgroundResource(R.drawable.bg_dialog_item);
        wrap.setMinimumHeight(dp(parent, 48));
        int p = dp(parent, 8);
        wrap.setPadding(p, p, p, p);

        LinearLayout top = new LinearLayout(act);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView name = new TextView(act);
        name.setText(node.relativePath);
        name.setTextSize(13f);
        name.setMaxLines(1);
        name.setEllipsize(TextUtils.TruncateAt.START);
        name.setTextColor(act.getColor(R.color.text_primary));
        FoldaUiKit.applyWeight(name, 500);
        name.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        top.addView(name);

        int pct = (int) Math.round((node.cumulativeBytes * 100.0) / Math.max(1L, denomBytes));
        TextView val = new TextView(act);
        val.setText(SafFileHelper.formatBytes(node.cumulativeBytes) + " · " + pct + "%");
        val.setTextSize(12f);
        val.setFontFeatureSettings("tnum");
        val.setTextColor(act.getColor(R.color.text_subtle));
        val.setPadding(dp(parent, 8), 0, 0, 0);
        top.addView(val);
        wrap.addView(top);

        StorageStackedBarView bar = new StorageStackedBarView(act);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(parent, 5));
        blp.topMargin = dp(parent, 6);
        bar.setLayoutParams(blp);
        bar.setSegments(Collections.singletonList(
                new StorageStackedBarView.BarPart(node.cumulativeBytes, act.getColor(R.color.accent))),
                Math.max(1L, denomBytes), false);
        wrap.addView(bar);

        wrap.setOnClickListener(v -> {
            FoldaUiKit.hapticTap(v);
            onClick.run();
        });
        return wrap;
    }

    private static View makeFileActionRow(
            Activity act,
            LinearLayout parent,
            SafFileHelper.DocEntry entry,
            Map<String, SafFileHelper.DocEntry> selectedMap,
            boolean selectable,
            Host host) {
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundResource(R.drawable.bg_dialog_item);
        row.setMinimumHeight(dp(parent, 48));
        int p = dp(parent, 6);
        row.setPadding(p, p, p, p);

        if (selectable && selectedMap != null && entry.canDelete()) {
            boolean checked = selectedMap.containsKey(entry.uri.toString());
            ImageView cb = new ImageView(act);
            cb.setImageResource(checked ? R.drawable.ic_checkbox_on : R.drawable.ic_checkbox_off);
            cb.setContentDescription(entry.name);
            int hit = dp(parent, 48);
            int pad = dp(parent, 14);
            cb.setPadding(pad, pad, pad, pad);
            cb.setLayoutParams(new LinearLayout.LayoutParams(hit, hit));
            cb.setOnClickListener(v -> {
                FoldaUiKit.hapticTap(v);
                host.onToggleSelect(entry);
            });
            row.addView(cb);
        }

        LinearLayout textCol = new LinearLayout(act);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView name = new TextView(act);
        name.setText(entry.name);
        name.setTextSize(13f);
        name.setMaxLines(1);
        name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        name.setTextColor(act.getColor(R.color.text_primary));
        FoldaUiKit.applyWeight(name, 500);
        textCol.addView(name);

        TextView sub = new TextView(act);
        String meta = (entry.isDirectory ? act.getString(R.string.storage_hygiene_empty_dirs)
                : SafFileHelper.formatBytes(entry.size))
                + (entry.lastModified > 0 ? " · " + SafFileHelper.formatDate(act, entry.lastModified) : "")
                + (entry.relativePath.isEmpty() ? "" : " · " + entry.relativePath);
        sub.setText(meta);
        sub.setTextSize(11f);
        sub.setFontFeatureSettings("tnum");
        sub.setMaxLines(1);
        sub.setEllipsize(TextUtils.TruncateAt.START);
        sub.setTextColor(act.getColor(R.color.text_subtle));
        textCol.addView(sub);
        row.addView(textCol);

        row.setOnClickListener(v -> {
            if (!entry.isDirectory) {
                host.onPreviewEntry(entry);
            } else if (selectable && entry.canDelete()) {
                host.onToggleSelect(entry);
            }
        });

        if (!selectable && entry.canDelete()) {
            TextView del = new TextView(act);
            del.setText(R.string.action_delete);
            del.setTextSize(11.5f);
            del.setTextColor(act.getColor(R.color.danger_text));
            del.setBackgroundResource(R.drawable.bg_button_danger);
            int dpH = dp(parent, 10);
            del.setPadding(dpH, dp(parent, 6), dpH, dp(parent, 6));
            del.setMinimumHeight(dp(parent, 48));
            del.setGravity(Gravity.CENTER);
            del.setOnClickListener(v -> host.onSingleDelete(entry));
            row.addView(del);
        }
        return row;
    }

    private static LinearLayout makeKpiRow(Activity act, LinearLayout parent) {
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(parent, 8);
        row.setLayoutParams(lp);
        return row;
    }

    private static LinearLayout makeKpiTile(
            Activity act,
            LinearLayout parent,
            String label,
            String value,
            String sub,
            int valueColorRes,
            Runnable onClick) {
        LinearLayout tile = new LinearLayout(act);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setBackgroundResource(R.drawable.bg_panel_group);
        tile.setMinimumHeight(dp(parent, 78));
        int p = dp(parent, 12);
        tile.setPadding(p, p, p, p);
        tile.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView k = new TextView(act);
        k.setText(label.toUpperCase(Locale.ROOT));
        k.setTextSize(10f);
        k.setLetterSpacing(0.06f);
        k.setTextColor(act.getColor(R.color.text_muted));
        FoldaUiKit.applyWeight(k, 600);
        tile.addView(k);

        TextView v = new TextView(act);
        v.setText(value);
        v.setTextSize(17f);
        v.setFontFeatureSettings("tnum");
        v.setTextColor(act.getColor(valueColorRes));
        v.setPadding(0, dp(parent, 4), 0, dp(parent, 2));
        FoldaUiKit.applyWeight(v, 700);
        tile.addView(v);

        TextView s = new TextView(act);
        s.setText(sub);
        s.setTextSize(11f);
        s.setFontFeatureSettings("tnum");
        s.setMaxLines(1);
        s.setEllipsize(TextUtils.TruncateAt.END);
        s.setTextColor(act.getColor(R.color.text_subtle));
        tile.addView(s);

        tile.setOnClickListener(view -> {
            FoldaUiKit.hapticTap(view);
            onClick.run();
        });
        return tile;
    }

    private static TextView makeChip(Activity act, LinearLayout parent, String text, boolean active) {
        TextView tv = new TextView(act);
        tv.setText(text);
        tv.setTextSize(12f);
        tv.setFontFeatureSettings("tnum");
        tv.setGravity(Gravity.CENTER);
        tv.setMinimumHeight(dp(parent, 48));
        int ph = dp(parent, 12);
        tv.setPadding(ph, 0, ph, 0);
        tv.setBackgroundResource(active ? R.drawable.bg_chip_active : R.drawable.bg_chip_inactive);
        tv.setTextColor(act.getColor(active ? R.color.chip_active_text : R.color.text_secondary));
        FoldaUiKit.applyWeight(tv, active ? 600 : 500);
        return tv;
    }

    private static LinearLayout makeCard(Activity act, LinearLayout parent) {
        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_panel_group);
        int pad = dp(parent, 14);
        card.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(parent, 10);
        card.setLayoutParams(lp);
        return card;
    }

    private static void addEmptyCard(Activity act, LinearLayout container, int msgRes) {
        LinearLayout card = makeCard(act, container);
        TextView tv = new TextView(act);
        tv.setText(msgRes);
        tv.setTextColor(act.getColor(R.color.text_muted));
        tv.setTextSize(13f);
        card.addView(tv);
        container.addView(card);
    }

    private static TextView makeSectionTitle(Activity act, LinearLayout parent, String text) {
        TextView tv = new TextView(act);
        tv.setText(text.toUpperCase(Locale.ROOT));
        tv.setTextSize(11f);
        tv.setLetterSpacing(0.08f);
        tv.setTextColor(act.getColor(R.color.text_muted));
        tv.setPadding(0, 0, 0, dp(parent, 6));
        FoldaUiKit.applyWeight(tv, 600);
        return tv;
    }

    private static View makeGap(LinearLayout parent, int dpVal) {
        View v = new View(parent.getContext());
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(parent, dpVal), 1));
        return v;
    }

    private static String categoryLabel(Activity act, SafFileHelper.Category cat) {
        for (int i = 0; i < CAT_ORDER.length; i++) {
            if (CAT_ORDER[i] == cat) return act.getString(CAT_LABELS[i]);
        }
        return "";
    }

    private static int dp(View v, int value) {
        return FoldaUiKit.dp(v, value);
    }
}
