package com.folda.launcher;

import android.app.Activity;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Renders the interactive archive explorer inside ArchiveStudioActivity:
 * - Hierarchical tree navigation with breadcrumbs & cumulative folder sizes
 * - Flat & filtered search view (up to 300 visible rows for fluid rendering)
 * - Selective extraction checkboxes & 1-tap single-entry preview
 */
public final class ArchiveExplorerBinder {
    public interface Host {
        void onNavigatePath(String nextPath);
        void onToggleSelectPath(String cleanPath);
        void onPreviewArchiveEntry(FoldaArchiveEngine.ArchiveItem item);
    }

    private ArchiveExplorerBinder() {}

    public static void render(
            Activity act,
            LinearLayout container,
            TextView statusView,
            FoldaArchiveEngine.ArchiveReport report,
            boolean treeMode,
            String currentPath,
            String query,
            SafFileHelper.Category catFilter,
            Set<String> selectedPaths,
            Host host) {
        container.removeAllViews();
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        boolean useTree = treeMode && q.isEmpty() && catFilter == null;

        if (useTree) {
            renderTree(act, container, statusView, report, currentPath, selectedPaths, host);
        } else {
            renderFlat(act, container, statusView, report, q, catFilter, selectedPaths, host);
        }
    }

    private static void renderTree(
            Activity act,
            LinearLayout container,
            TextView statusView,
            FoldaArchiveEngine.ArchiveReport report,
            String currentPath,
            Set<String> selectedPaths,
            Host host) {
        String safePath = currentPath == null ? "" : currentPath;
        FoldaArchiveEngine.ArchiveNode node = report.tree.get(safePath);
        if (node == null) {
            safePath = "";
            node = report.tree.get("");
        }
        if (node == null) return;

        statusView.setText((safePath.isEmpty() ? act.getString(R.string.storage_root_label) : safePath)
                + " · " + SafFileHelper.formatBytes(node.totalSize)
                + " (" + node.totalFiles + ")");
        statusView.setVisibility(View.VISIBLE);

        if (!safePath.isEmpty()) {
            LinearLayout navRow = new LinearLayout(act);
            navRow.setOrientation(LinearLayout.HORIZONTAL);
            navRow.setGravity(Gravity.CENTER_VERTICAL);
            navRow.setPadding(0, 0, 0, FoldaUiKit.dp(container, 8));

            TextView backChip = new TextView(act);
            backChip.setText("← " + act.getString(R.string.action_back));
            backChip.setTextSize(12f);
            backChip.setGravity(Gravity.CENTER);
            backChip.setMinimumHeight(FoldaUiKit.dp(container, 48));
            int ph = FoldaUiKit.dp(container, 12);
            backChip.setPadding(ph, 0, ph, 0);
            backChip.setBackgroundResource(R.drawable.bg_chip_inactive);
            backChip.setTextColor(act.getColor(R.color.text_secondary));
            FoldaUiKit.applyWeight(backChip, 600);
            final String parent = safePath.contains("/") ? safePath.substring(0, safePath.lastIndexOf('/')) : "";
            backChip.setOnClickListener(v -> host.onNavigatePath(parent));
            navRow.addView(backChip);
            container.addView(navRow);
        }

        List<FoldaArchiveEngine.ArchiveNode> childNodes = new ArrayList<>();
        for (String childPath : node.childDirs) {
            FoldaArchiveEngine.ArchiveNode cn = report.tree.get(childPath);
            if (cn != null) childNodes.add(cn);
        }
        childNodes.sort((a, b) -> Long.compare(b.totalSize, a.totalSize));

        List<FoldaArchiveEngine.ArchiveItem> files = new ArrayList<>(node.directFiles);
        files.sort((a, b) -> Long.compare(b.size, a.size));

        if (childNodes.isEmpty() && files.isEmpty()) {
            container.setVisibility(View.GONE);
            return;
        }
        container.setVisibility(View.VISIBLE);

        for (FoldaArchiveEngine.ArchiveNode cn : childNodes) {
            String dirName = cn.path.contains("/") ? cn.path.substring(cn.path.lastIndexOf('/') + 1) : cn.path;
            String meta = cn.totalFiles + " · " + SafFileHelper.formatBytes(cn.totalSize);
            container.addView(makeRow(act, container, "📁 " + dirName, meta, true,
                    selectedPaths.contains(cn.path),
                    () -> host.onToggleSelectPath(cn.path),
                    () -> host.onNavigatePath(cn.path)));
        }

        for (FoldaArchiveEngine.ArchiveItem item : files) {
            container.addView(makeRow(act, container, item.name, formatItemMeta(item), false,
                    selectedPaths.contains(item.cleanPath),
                    () -> host.onToggleSelectPath(item.cleanPath),
                    () -> host.onPreviewArchiveEntry(item)));
        }
    }

    private static void renderFlat(
            Activity act,
            LinearLayout container,
            TextView statusView,
            FoldaArchiveEngine.ArchiveReport report,
            String queryLower,
            SafFileHelper.Category catFilter,
            Set<String> selectedPaths,
            Host host) {
        List<FoldaArchiveEngine.ArchiveItem> matched = new ArrayList<>();
        for (FoldaArchiveEngine.ArchiveItem item : report.items) {
            if (item.isDirectory) continue;
            if (!queryLower.isEmpty() && !item.cleanPath.toLowerCase(Locale.ROOT).contains(queryLower)) {
                continue;
            }
            if (catFilter != null) {
                String ext = SafFileHelper.getExtension(item.name);
                SafFileHelper.Category c = SafFileHelper.categorize(ext, "");
                if (c != catFilter) continue;
            }
            matched.add(item);
        }

        statusView.setText(act.getString(R.string.archive_entries_count, matched.size()));
        statusView.setVisibility(View.VISIBLE);
        if (matched.isEmpty()) {
            container.setVisibility(View.GONE);
            return;
        }
        container.setVisibility(View.VISIBLE);

        int limit = Math.min(300, matched.size());
        for (int i = 0; i < limit; i++) {
            FoldaArchiveEngine.ArchiveItem item = matched.get(i);
            String sub = item.parentPath.isEmpty()
                    ? formatItemMeta(item)
                    : item.parentPath + " · " + formatItemMeta(item);
            container.addView(makeRow(act, container, item.name, sub, false,
                    selectedPaths.contains(item.cleanPath),
                    () -> host.onToggleSelectPath(item.cleanPath),
                    () -> host.onPreviewArchiveEntry(item)));
        }
    }

    private static View makeRow(
            Activity act,
            LinearLayout parent,
            String titleText,
            String metaText,
            boolean bold,
            boolean selected,
            Runnable onCheck,
            Runnable onOpen) {
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundResource(R.drawable.bg_dialog_item);
        row.setMinimumHeight(FoldaUiKit.dp(parent, 48));
        int p = FoldaUiKit.dp(parent, 4);
        row.setPadding(p, p, p, p);

        ImageView cb = new ImageView(act);
        cb.setImageResource(selected ? R.drawable.ic_checkbox_on : R.drawable.ic_checkbox_off);
        cb.setContentDescription(titleText);
        int hit = FoldaUiKit.dp(parent, 48);
        int pad = FoldaUiKit.dp(parent, 14);
        cb.setPadding(pad, pad, pad, pad);
        cb.setLayoutParams(new LinearLayout.LayoutParams(hit, hit));
        cb.setOnClickListener(v -> {
            FoldaUiKit.hapticTap(v);
            onCheck.run();
        });
        row.addView(cb);

        LinearLayout textCol = new LinearLayout(act);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView title = new TextView(act);
        title.setText(titleText);
        title.setTextColor(act.getColor(R.color.text_primary));
        title.setTextSize(13f);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        FoldaUiKit.applyWeight(title, bold ? 600 : 400);
        textCol.addView(title);

        if (metaText != null && !metaText.isEmpty()) {
            TextView meta = new TextView(act);
            meta.setText(metaText);
            meta.setTextColor(act.getColor(R.color.text_subtle));
            meta.setTextSize(11f);
            meta.setFontFeatureSettings("tnum");
            meta.setMaxLines(1);
            meta.setEllipsize(TextUtils.TruncateAt.START);
            textCol.addView(meta);
        }
        row.addView(textCol);

        row.setOnClickListener(v -> {
            FoldaUiKit.hapticTap(v);
            onOpen.run();
        });
        return row;
    }

    private static String formatItemMeta(FoldaArchiveEngine.ArchiveItem item) {
        if (item.size <= 0L) return "0 B";
        String text = SafFileHelper.formatBytes(item.size);
        if (item.compressedSize > 0L) {
            int ratio = (int) Math.round(100.0 - (item.compressedSize * 100.0 / item.size));
            text += " → " + SafFileHelper.formatBytes(item.compressedSize)
                    + " (" + Math.max(0, ratio) + "%)";
        }
        return text;
    }
}
