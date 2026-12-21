package com.folda.launcher;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.UriPermission;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Storage Intelligence flagship studio:
 * - Primary StatFs cockpit with animated proportional bar & health badge
 * - 1-tap quick scan chips for granted SAF folders
 * - Multi-phase BFS audit (up to 15,000 items) with 3-stage SHA-256 duplicate finder
 * - 5 interactive views: Overview (KPI + Canvas Donut), Subfolders drill-down,
 *   Largest filters, Duplicates protected batch cleaner, and Hygiene anomalies
 * - Multi-format export (TXT / CSV / JSON)
 */
public final class StorageAnalysisActivity extends FoldaBaseActivity implements StorageReportBinder.Host {
    private static final int REQ_PICK_TREE = 601;
    private static final int REQ_EXPORT_REPORT = 602;

    private enum ExportFormat {
        TXT("text/plain", ".txt"),
        CSV("text/csv", ".csv"),
        JSON("application/json", ".json");

        final String mime;
        final String ext;

        ExportFormat(String mime, String ext) {
            this.mime = mime;
            this.ext = ext;
        }
    }

    private View root;
    private ImageView dupCheck;
    private ImageView tinyCheck;
    private View tinyToggle;
    private TextView stale90Chip;
    private TextView stale180Chip;
    private TextView stale365Chip;
    private View segScroll;
    private LinearLayout resultsContainer;
    private View exportBtn;
    private View rescanBtn;
    private View batchBar;
    private TextView batchSummary;

    private boolean detectDuplicates = true;
    private boolean ignoreTinyDuplicates = true;
    private int staleDays = 180;

    private Uri lastTreeUri;
    private StorageAuditEngine.AuditReport lastReport;
    private PrefsStore.StorageScanSnapshot previousSnapshot;
    private StorageReportBinder.Tab activeTab = StorageReportBinder.Tab.OVERVIEW;
    private SafFileHelper.Category donutSelectedCat = null;
    private String drillPath = "";
    private SafFileHelper.Category largestCatFilter = null;
    private long largestMinBytes = 0L;
    private StorageReportBinder.SortMode largestSortMode = StorageReportBinder.SortMode.SIZE;
    private final Map<String, SafFileHelper.DocEntry> selectedEntries = new LinkedHashMap<>();
    private ExportFormat pendingExportFormat = ExportFormat.TXT;
    private boolean animateNextOverview = true;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_storage_analysis);

        root = findViewById(R.id.storage_root);
        dupCheck = findViewById(R.id.storage_dup_checkbox);
        tinyCheck = findViewById(R.id.storage_tiny_checkbox);
        tinyToggle = findViewById(R.id.storage_tiny_toggle);
        stale90Chip = findViewById(R.id.storage_stale_90);
        stale180Chip = findViewById(R.id.storage_stale_180);
        stale365Chip = findViewById(R.id.storage_stale_365);
        segScroll = findViewById(R.id.storage_seg_scroll);
        resultsContainer = findViewById(R.id.storage_results);
        exportBtn = findViewById(R.id.storage_btn_export);
        rescanBtn = findViewById(R.id.storage_btn_rescan);
        batchBar = findViewById(R.id.storage_batch_bar);
        batchSummary = findViewById(R.id.storage_batch_summary);

        FoldaUiKit.applyEdgeToEdgePadding(root, 0, 0, 0, 0);
        FoldaUiKit.applyWeight(findViewById(R.id.storage_title), 600);
        FoldaUiKit.applyWeight(findViewById(R.id.storage_btn_pick), 600);

        bindStatFsSummary();
        bindQuickRoots();
        refreshOptionChips();

        findViewById(R.id.storage_btn_back).setOnClickListener(v -> finish());
        findViewById(R.id.storage_dup_toggle).setOnClickListener(v -> {
            FoldaUiKit.hapticTap(v);
            detectDuplicates = !detectDuplicates;
            refreshOptionChips();
        });
        tinyToggle.setOnClickListener(v -> {
            FoldaUiKit.hapticTap(v);
            ignoreTinyDuplicates = !ignoreTinyDuplicates;
            refreshOptionChips();
        });
        stale90Chip.setOnClickListener(v -> { staleDays = 90; refreshOptionChips(); });
        stale180Chip.setOnClickListener(v -> { staleDays = 180; refreshOptionChips(); });
        stale365Chip.setOnClickListener(v -> { staleDays = 365; refreshOptionChips(); });

        findViewById(R.id.storage_btn_pick).setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            try {
                startActivityForResult(intent, REQ_PICK_TREE);
            } catch (Exception e) {
                toast(getString(R.string.action_error, e.getMessage()));
            }
        });

        rescanBtn.setOnClickListener(v -> {
            if (lastTreeUri != null) analyzeTree(lastTreeUri);
        });
        exportBtn.setOnClickListener(v -> {
            if (lastReport != null) showExportFormatDialog();
        });

        findViewById(R.id.storage_tab_overview).setOnClickListener(v -> onSwitchTab(StorageReportBinder.Tab.OVERVIEW));
        findViewById(R.id.storage_tab_folders).setOnClickListener(v -> onSwitchTab(StorageReportBinder.Tab.FOLDERS));
        findViewById(R.id.storage_tab_largest).setOnClickListener(v -> onSwitchTab(StorageReportBinder.Tab.LARGEST));
        findViewById(R.id.storage_tab_duplicates).setOnClickListener(v -> onSwitchTab(StorageReportBinder.Tab.DUPLICATES));
        findViewById(R.id.storage_tab_hygiene).setOnClickListener(v -> onSwitchTab(StorageReportBinder.Tab.HYGIENE));

        findViewById(R.id.storage_batch_clear).setOnClickListener(v -> {
            selectedEntries.clear();
            updateBatchBar();
            renderActiveTab();
        });
        findViewById(R.id.storage_batch_delete).setOnClickListener(v -> confirmBatchDelete());

        PrefsStore.recordRecentTool(this, "storage");
    }

    private void refreshOptionChips() {
        dupCheck.setImageResource(detectDuplicates ? R.drawable.ic_checkbox_on : R.drawable.ic_checkbox_off);
        tinyCheck.setImageResource(ignoreTinyDuplicates ? R.drawable.ic_checkbox_on : R.drawable.ic_checkbox_off);
        tinyToggle.setVisibility(detectDuplicates ? View.VISIBLE : View.GONE);

        styleOptionChip(stale90Chip, getString(R.string.storage_stale_days, 90), staleDays == 90);
        styleOptionChip(stale180Chip, getString(R.string.storage_stale_days, 180), staleDays == 180);
        styleOptionChip(stale365Chip, getString(R.string.storage_stale_days, 365), staleDays == 365);
    }

    private void styleOptionChip(TextView chip, String text, boolean active) {
        chip.setText(text);
        chip.setBackgroundResource(active ? R.drawable.bg_chip_active : R.drawable.bg_chip_inactive);
        chip.setTextColor(getColor(active ? R.color.chip_active_text : R.color.text_secondary));
        FoldaUiKit.applyWeight(chip, active ? 600 : 500);
    }

    private void bindStatFsSummary() {
        FoldaToolsEngine.StorageSummary summary = FoldaToolsEngine.readPrimaryStorage();
        TextView text = findViewById(R.id.storage_summary_text);
        TextView badge = findViewById(R.id.storage_status_badge);
        StorageStackedBarView bar = findViewById(R.id.storage_stacked_bar);

        if (summary.totalBytes > 0L) {
            int pct = (int) Math.round((summary.usedBytes * 100.0) / summary.totalBytes);
            text.setText(getString(R.string.storage_used_of,
                    SafFileHelper.formatBytes(summary.usedBytes),
                    SafFileHelper.formatBytes(summary.totalBytes),
                    SafFileHelper.formatBytes(summary.freeBytes)));

            if (pct >= 85) {
                badge.setText(pct + "% · " + getString(R.string.storage_status_critical));
                badge.setTextColor(getColor(R.color.danger_text));
            } else if (pct >= 72) {
                badge.setText(pct + "% · " + getString(R.string.storage_status_high));
                badge.setTextColor(getColor(R.color.warning_text));
            } else {
                badge.setText(pct + "% · " + getString(R.string.storage_status_healthy));
                badge.setTextColor(getColor(R.color.status_dot));
            }

            List<StorageStackedBarView.BarPart> parts = new ArrayList<>();
            if (lastReport != null && lastReport.totalBytes > 0L && lastReport.totalBytes <= summary.usedBytes) {
                long otherUsed = Math.max(0L, summary.usedBytes - lastReport.totalBytes);
                parts.add(new StorageStackedBarView.BarPart(lastReport.totalBytes, getColor(R.color.cat_images)));
                parts.add(new StorageStackedBarView.BarPart(otherUsed, getColor(R.color.accent)));
            } else {
                parts.add(new StorageStackedBarView.BarPart(summary.usedBytes, getColor(R.color.accent)));
            }
            bar.setSegments(parts, summary.totalBytes, true);
        } else {
            text.setText("—");
            badge.setText("—");
            bar.setSegments(Collections.emptyList(), 1L, false);
        }
    }

    private void bindQuickRoots() {
        List<UriPermission> perms = SafFileHelper.getPersistedTreePermissions(this);
        View card = findViewById(R.id.storage_quick_roots_card);
        LinearLayout row = findViewById(R.id.storage_quick_roots_row);
        row.removeAllViews();
        if (perms.isEmpty()) {
            card.setVisibility(View.GONE);
            return;
        }
        card.setVisibility(View.VISIBLE);
        int gap = FoldaUiKit.dp(row, 8);
        for (int i = 0; i < perms.size(); i++) {
            Uri uri = perms.get(i).getUri();
            String label = SafFileHelper.queryDisplayName(this, uri);
            PrefsStore.StorageScanSnapshot snap = PrefsStore.getStorageScan(this, uri.toString());
            String chipText = snap != null && snap.totalBytes > 0L
                    ? label + " · " + SafFileHelper.formatBytes(snap.totalBytes)
                    : label;

            TextView chip = new TextView(this);
            chip.setText(chipText);
            chip.setTextSize(12f);
            chip.setFontFeatureSettings("tnum");
            chip.setGravity(Gravity.CENTER);
            chip.setMinimumHeight(FoldaUiKit.dp(row, 48));
            int ph = FoldaUiKit.dp(row, 14);
            chip.setPadding(ph, 0, ph, 0);
            boolean isCurrent = lastTreeUri != null && lastTreeUri.equals(uri);
            chip.setBackgroundResource(isCurrent ? R.drawable.bg_chip_active : R.drawable.bg_chip_inactive);
            chip.setTextColor(getColor(isCurrent ? R.color.chip_active_text : R.color.text_secondary));
            FoldaUiKit.applyWeight(chip, isCurrent ? 600 : 500);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.setMarginStart(gap);
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> {
                FoldaUiKit.hapticTap(v);
                analyzeTree(uri);
            });
            row.addView(chip);
        }
    }

    private void analyzeTree(Uri treeUri) {
        lastTreeUri = treeUri;
        String rootDocId = DocumentsContract.getTreeDocumentId(treeUri);
        String label = SafFileHelper.queryDisplayName(this, treeUri);
        StorageAuditEngine.ScanOptions opts = new StorageAuditEngine.ScanOptions(
                detectDuplicates, ignoreTinyDuplicates, staleDays);

        String p1 = getString(R.string.storage_phase_index);
        String p2 = getString(R.string.storage_phase_prehash);
        String p3 = getString(R.string.storage_phase_sha);

        FoldaDialogs.ProgressHandle progress = FoldaDialogs.showProgress(
                this, root, getString(R.string.tool_storage_title), label);

        AsyncTaskRunner.runBackground(() -> {
            StorageAuditEngine.AuditReport report = StorageAuditEngine.analyzeFolder(
                    this, treeUri, rootDocId, label, opts, p1, p2, p3,
                    (phase, item, cur, tot) -> progress.update(phase + " · " + item, cur, tot),
                    progress.cancelled);

            AsyncTaskRunner.runOnMain(() -> {
                progress.dismiss();
                if (progress.cancelled.get()) {
                    toast(R.string.action_cancelled);
                    return;
                }
                previousSnapshot = PrefsStore.getStorageScan(this, treeUri.toString());
                PrefsStore.recordStorageScan(this, treeUri.toString(), label, report.totalBytes, report.totalFiles);

                lastReport = report;
                selectedEntries.clear();
                drillPath = "";
                donutSelectedCat = null;
                largestCatFilter = null;
                largestMinBytes = 0L;
                activeTab = StorageReportBinder.Tab.OVERVIEW;
                animateNextOverview = true;

                exportBtn.setVisibility(View.VISIBLE);
                rescanBtn.setVisibility(View.VISIBLE);
                segScroll.setVisibility(View.VISIBLE);
                resultsContainer.setVisibility(View.VISIBLE);

                bindStatFsSummary();
                bindQuickRoots();
                updateBatchBar();
                refreshSegmentTabs();
                renderActiveTab();
            });
        });
    }

    private void refreshSegmentTabs() {
        if (lastReport == null) return;
        styleOptionChip(findViewById(R.id.storage_tab_overview),
                getString(R.string.storage_tab_overview), activeTab == StorageReportBinder.Tab.OVERVIEW);
        styleOptionChip(findViewById(R.id.storage_tab_folders),
                getString(R.string.storage_tab_folders) + " (" + lastReport.topSubfolders.size() + ")",
                activeTab == StorageReportBinder.Tab.FOLDERS);
        styleOptionChip(findViewById(R.id.storage_tab_largest),
                getString(R.string.storage_tab_largest),
                activeTab == StorageReportBinder.Tab.LARGEST);
        styleOptionChip(findViewById(R.id.storage_tab_duplicates),
                getString(R.string.storage_tab_duplicates) + " (" + lastReport.duplicateGroups.size() + ")",
                activeTab == StorageReportBinder.Tab.DUPLICATES);
        styleOptionChip(findViewById(R.id.storage_tab_hygiene),
                getString(R.string.storage_tab_hygiene) + " (" + lastReport.totalAnomaliesCount() + ")",
                activeTab == StorageReportBinder.Tab.HYGIENE);
    }

    private void renderActiveTab() {
        if (lastReport == null) return;
        resultsContainer.removeAllViews();
        switch (activeTab) {
            case OVERVIEW:
                StorageReportBinder.renderOverview(this, resultsContainer, lastReport,
                        previousSnapshot, donutSelectedCat, animateNextOverview, this);
                animateNextOverview = false;
                break;
            case FOLDERS:
                StorageReportBinder.renderFolders(this, resultsContainer, lastReport, drillPath, this);
                break;
            case LARGEST:
                StorageReportBinder.renderLargest(this, resultsContainer, lastReport,
                        largestCatFilter, largestMinBytes, largestSortMode, this);
                break;
            case DUPLICATES:
                StorageReportBinder.renderDuplicates(this, resultsContainer, lastReport, selectedEntries, this);
                break;
            case HYGIENE:
                StorageReportBinder.renderHygiene(this, resultsContainer, lastReport, selectedEntries, this);
                break;
        }
    }

    private void updateBatchBar() {
        if (selectedEntries.isEmpty()) {
            batchBar.setVisibility(View.GONE);
            return;
        }
        long bytes = 0L;
        for (SafFileHelper.DocEntry e : selectedEntries.values()) bytes += e.size;
        batchSummary.setText(getString(R.string.storage_batch_summary,
                selectedEntries.size(), SafFileHelper.formatBytes(bytes)));
        batchBar.setVisibility(View.VISIBLE);
    }

    private void confirmBatchDelete() {
        if (selectedEntries.isEmpty()) return;
        long bytes = 0L;
        for (SafFileHelper.DocEntry e : selectedEntries.values()) bytes += e.size;
        FoldaDialogs.showConfirmDialog(
                this, root,
                getString(R.string.action_confirm_delete_title),
                getString(R.string.storage_confirm_batch_delete,
                        selectedEntries.size(), SafFileHelper.formatBytes(bytes)),
                getString(R.string.storage_batch_delete),
                true,
                this::executeBatchDelete);
    }

    private void executeBatchDelete() {
        List<SafFileHelper.DocEntry> targets = new ArrayList<>(selectedEntries.values());
        FoldaDialogs.ProgressHandle progress = FoldaDialogs.showProgress(
                this, root, getString(R.string.action_delete), getString(R.string.action_working));

        AsyncTaskRunner.runBackground(() -> {
            Set<String> deletedUris = new HashSet<>();
            long freedBytes = 0L;
            for (int i = 0; i < targets.size(); i++) {
                if (progress.cancelled.get()) break;
                SafFileHelper.DocEntry e = targets.get(i);
                progress.update(e.name, i + 1, targets.size());
                if (SafFileHelper.deleteDocument(this, e.uri)) {
                    deletedUris.add(e.uri.toString());
                    freedBytes += e.size;
                }
            }
            final long finalFreed = freedBytes;
            AsyncTaskRunner.runOnMain(() -> {
                progress.dismiss();
                if (!deletedUris.isEmpty() && lastReport != null) {
                    StorageAuditEngine.removeDeletedEntries(lastReport, deletedUris);
                    for (String u : deletedUris) selectedEntries.remove(u);
                    if (lastTreeUri != null) {
                        PrefsStore.recordStorageScan(this, lastTreeUri.toString(),
                                lastReport.rootLabel, lastReport.totalBytes, lastReport.totalFiles);
                    }
                    bindStatFsSummary();
                    bindQuickRoots();
                    refreshSegmentTabs();
                    updateBatchBar();
                    renderActiveTab();
                }
                toast(getString(R.string.storage_deleted_result,
                        deletedUris.size(), SafFileHelper.formatBytes(finalFreed)));
            });
        });
    }

    private void showExportFormatDialog() {
        Dialog dialog = new Dialog(this, R.style.Theme_FoldaDialog);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundResource(R.drawable.bg_dialog_surface);
        int pad = FoldaUiKit.dp(root, 20);
        box.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText(R.string.storage_export_choose);
        title.setTextSize(16f);
        title.setTextColor(getColor(R.color.text_primary));
        FoldaUiKit.applyWeight(title, 600);
        title.setPadding(0, 0, 0, FoldaUiKit.dp(root, 12));
        box.addView(title);

        ExportFormat[] formats = {ExportFormat.TXT, ExportFormat.CSV, ExportFormat.JSON};
        int[] labels = {R.string.storage_export_txt, R.string.storage_export_csv, R.string.storage_export_json};
        for (int i = 0; i < formats.length; i++) {
            final ExportFormat fmt = formats[i];
            TextView row = new TextView(this);
            row.setText(labels[i]);
            row.setTextSize(14f);
            row.setTextColor(getColor(R.color.text_primary));
            row.setBackgroundResource(R.drawable.bg_dialog_item);
            row.setMinimumHeight(FoldaUiKit.dp(root, 48));
            row.setGravity(Gravity.CENTER_VERTICAL);
            int p = FoldaUiKit.dp(root, 12);
            row.setPadding(p, p, p, p);
            row.setOnClickListener(v -> {
                dialog.dismiss();
                launchExportPicker(fmt);
            });
            box.addView(row);
        }

        dialog.setContentView(box);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int sw = getResources().getDisplayMetrics().widthPixels;
            int margin = getResources().getDimensionPixelSize(R.dimen.dialog_margin_horizontal);
            int maxW = getResources().getDimensionPixelSize(R.dimen.content_max_width);
            w.setLayout(Math.min(sw - margin * 2, maxW), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dialog.setOnShowListener(d -> FoldaUiKit.setBackdropBlurred(root, true));
        dialog.setOnDismissListener(d -> FoldaUiKit.setBackdropBlurred(root, false));
        dialog.show();
    }

    private void launchExportPicker(ExportFormat fmt) {
        pendingExportFormat = fmt;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(fmt.mime);
        intent.putExtra(Intent.EXTRA_TITLE, "FOLDA_storage_report" + fmt.ext);
        try {
            startActivityForResult(intent, REQ_EXPORT_REPORT);
        } catch (Exception e) {
            toast(getString(R.string.action_error, e.getMessage()));
        }
    }

    private void exportReport(Uri destUri) {
        if (lastReport == null) return;
        ExportFormat fmt = pendingExportFormat;
        AsyncTaskRunner.runBackground(() -> {
            try {
                String content;
                if (fmt == ExportFormat.CSV) content = StorageAuditEngine.buildCsvReport(lastReport);
                else if (fmt == ExportFormat.JSON) content = StorageAuditEngine.buildJsonReport(lastReport);
                else content = StorageAuditEngine.buildTxtReport(lastReport);

                try (OutputStream out = getContentResolver().openOutputStream(destUri)) {
                    if (out == null) throw new Exception("Stream unavailable");
                    out.write(content.getBytes(StandardCharsets.UTF_8));
                    out.flush();
                }
                AsyncTaskRunner.runOnMain(() -> toast(R.string.action_done));
            } catch (Exception e) {
                AsyncTaskRunner.runOnMain(() -> toast(getString(R.string.action_error, e.getMessage())));
            }
        });
    }

    @Override
    public void onSwitchTab(StorageReportBinder.Tab tab) {
        activeTab = tab;
        refreshSegmentTabs();
        renderActiveTab();
    }

    @Override
    public void onCategoryInspect(SafFileHelper.Category category) {
        donutSelectedCat = category;
        renderActiveTab();
    }

    @Override
    public void onDrillPathChanged(String nextPath) {
        drillPath = nextPath == null ? "" : nextPath;
        renderActiveTab();
    }

    @Override
    public void onLargestFilterChanged(SafFileHelper.Category category, long minBytes, StorageReportBinder.SortMode sortMode) {
        largestCatFilter = category;
        largestMinBytes = minBytes;
        largestSortMode = sortMode;
        renderActiveTab();
    }

    @Override
    public void onToggleSelect(SafFileHelper.DocEntry entry) {
        if (entry == null || !entry.canDelete()) return;
        String key = entry.uri.toString();
        if (selectedEntries.containsKey(key)) selectedEntries.remove(key);
        else selectedEntries.put(key, entry);
        updateBatchBar();
        renderActiveTab();
    }

    @Override
    public void onApplyDuplicatePreset(int mode) {
        if (lastReport == null) return;
        for (StorageAuditEngine.DuplicateGroup g : lastReport.duplicateGroups) {
            for (SafFileHelper.DocEntry m : g.members) selectedEntries.remove(m.uri.toString());
        }
        if (mode != 3) {
            for (StorageAuditEngine.DuplicateGroup g : lastReport.duplicateGroups) {
                if (g.members.size() < 2) continue;
                List<SafFileHelper.DocEntry> sorted = new ArrayList<>(g.members);
                if (mode == 0) {
                    sorted.sort((a, b) -> Long.compare(b.lastModified, a.lastModified));
                } else if (mode == 1) {
                    sorted.sort(Comparator.comparingLong(a -> a.lastModified));
                } else {
                    sorted.sort(Comparator.comparingInt(a -> a.relativePath.length()));
                }
                // Index 0 is ALWAYS protected; only select deletable extras
                for (int i = 1; i < sorted.size(); i++) {
                    SafFileHelper.DocEntry extra = sorted.get(i);
                    if (extra.canDelete()) selectedEntries.put(extra.uri.toString(), extra);
                }
            }
        }
        updateBatchBar();
        renderActiveTab();
    }

    @Override
    public void onPreviewEntry(SafFileHelper.DocEntry entry) {
        QuickPreviewSheet.show(this, root, entry, null);
    }

    @Override
    public void onSingleDelete(SafFileHelper.DocEntry entry) {
        if (entry == null || !entry.canDelete()) return;
        FoldaDialogs.showConfirmDialog(
                this, root,
                getString(R.string.action_confirm_delete_title),
                entry.name,
                getString(R.string.action_delete),
                true,
                () -> AsyncTaskRunner.runBackground(() -> {
                    boolean ok = SafFileHelper.deleteDocument(this, entry.uri);
                    AsyncTaskRunner.runOnMain(() -> {
                        if (ok && lastReport != null) {
                            Set<String> set = new HashSet<>();
                            set.add(entry.uri.toString());
                            StorageAuditEngine.removeDeletedEntries(lastReport, set);
                            selectedEntries.remove(entry.uri.toString());
                            if (lastTreeUri != null) {
                                PrefsStore.recordStorageScan(this, lastTreeUri.toString(),
                                        lastReport.rootLabel, lastReport.totalBytes, lastReport.totalFiles);
                            }
                            bindStatFsSummary();
                            bindQuickRoots();
                            refreshSegmentTabs();
                            updateBatchBar();
                            renderActiveTab();
                            toast(R.string.action_done);
                        } else {
                            toast(R.string.action_cancelled);
                        }
                    });
                }));
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        SafFileHelper.takePersistablePermission(this, uri, data);
        if (requestCode == REQ_PICK_TREE) {
            analyzeTree(uri);
        } else if (requestCode == REQ_EXPORT_REPORT) {
            exportReport(uri);
        }
    }
}
