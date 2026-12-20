package com.folda.launcher;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * Storage Intelligence studio:
 * - Real accessible StatFs primary storage summary
 * - Cancellable SAF folder analysis with category breakdown bars
 * - Top 12 largest files
 * - Optional SHA-256 duplicate finder (manual delete confirmation only)
 * - TXT report export via SAF
 */
public final class StorageAnalysisActivity extends FoldaBaseActivity {
    private static final int REQ_PICK_TREE = 601;
    private static final int REQ_EXPORT_REPORT = 602;

    private View root;
    private ImageView dupCheck;
    private LinearLayout resultsContainer;
    private View exportBtn;
    private boolean detectDuplicates = true;

    private FoldaToolsEngine.AnalysisReport lastReport;
    private String lastFolderLabel = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_storage_analysis);

        root = findViewById(R.id.storage_root);
        dupCheck = findViewById(R.id.storage_dup_checkbox);
        resultsContainer = findViewById(R.id.storage_results);
        exportBtn = findViewById(R.id.storage_btn_export);

        FoldaUiKit.applyEdgeToEdgePadding(root, 0, 0, 0, 0);
        FoldaUiKit.applyWeight(findViewById(R.id.storage_title), 600);
        FoldaUiKit.applyWeight(findViewById(R.id.storage_btn_pick), 600);

        bindStatFsSummary();

        findViewById(R.id.storage_btn_back).setOnClickListener(v -> finish());
        findViewById(R.id.storage_dup_toggle).setOnClickListener(v -> {
            detectDuplicates = !detectDuplicates;
            dupCheck.setImageResource(detectDuplicates ? R.drawable.ic_checkbox_on : R.drawable.ic_checkbox_off);
        });
        findViewById(R.id.storage_btn_pick).setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            try {
                startActivityForResult(intent, REQ_PICK_TREE);
            } catch (Exception e) {
                toast(getString(R.string.action_error, e.getMessage()));
            }
        });
        exportBtn.setOnClickListener(v -> {
            if (lastReport == null) return;
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("text/plain");
            intent.putExtra(Intent.EXTRA_TITLE, "FOLDA_storage_report.txt");
            startActivityForResult(intent, REQ_EXPORT_REPORT);
        });

        PrefsStore.recordRecentTool(this, "storage");
    }

    private void bindStatFsSummary() {
        FoldaToolsEngine.StorageSummary summary = FoldaToolsEngine.readPrimaryStorage();
        TextView text = findViewById(R.id.storage_summary_text);
        ProgressBar bar = findViewById(R.id.storage_progress_bar);
        if (summary.totalBytes > 0L) {
            text.setText(getString(R.string.storage_used_of,
                    SafFileHelper.formatBytes(summary.usedBytes),
                    SafFileHelper.formatBytes(summary.totalBytes),
                    SafFileHelper.formatBytes(summary.freeBytes)));
            bar.setProgress((int) Math.round((summary.usedBytes * 100.0) / summary.totalBytes));
        } else {
            text.setText("—");
            bar.setProgress(0);
        }
    }

    private void analyzeTree(Uri treeUri) {
        String rootDocId = DocumentsContract.getTreeDocumentId(treeUri);
        String label = SafFileHelper.queryDisplayName(this, treeUri);
        FoldaDialogs.ProgressHandle progress = FoldaDialogs.showProgress(
                this, root, getString(R.string.tool_storage_title), label);

        AsyncTaskRunner.runBackground(() -> {
            FoldaToolsEngine.AnalysisReport report = FoldaToolsEngine.analyzeFolder(
                    this, treeUri, rootDocId, detectDuplicates, progress::update, progress.cancelled);
            AsyncTaskRunner.runOnMain(() -> {
                progress.dismiss();
                lastReport = report;
                lastFolderLabel = label;
                exportBtn.setVisibility(View.VISIBLE);
                renderReport(report);
            });
        });
    }

    private void renderReport(FoldaToolsEngine.AnalysisReport report) {
        resultsContainer.removeAllViews();
        resultsContainer.setVisibility(View.VISIBLE);

        // Categories card
        LinearLayout catCard = makeCard();
        catCard.addView(makeSectionTitle(getString(R.string.storage_categories)
                + " · " + report.totalFiles + " (" + SafFileHelper.formatBytes(report.totalBytes) + ")"));

        SafFileHelper.Category[] order = {
                SafFileHelper.Category.IMAGES, SafFileHelper.Category.DOCUMENTS,
                SafFileHelper.Category.MEDIA, SafFileHelper.Category.CODE,
                SafFileHelper.Category.ARCHIVES, SafFileHelper.Category.OTHER
        };
        int[] colors = {
                R.color.cat_images, R.color.cat_documents, R.color.cat_media,
                R.color.cat_code, R.color.cat_archives, R.color.cat_other
        };
        int[] labels = {
                R.string.explorer_cat_images, R.string.explorer_cat_docs, R.string.explorer_cat_media,
                R.string.explorer_cat_code, R.string.explorer_cat_archives, R.string.explorer_cat_other
        };

        long denom = Math.max(1L, report.totalBytes);
        for (int i = 0; i < order.length; i++) {
            long bytes = report.bytesByCategory.getOrDefault(order[i], 0L);
            int count = report.countByCategory.getOrDefault(order[i], 0);
            int pct = (int) Math.round((bytes * 100.0) / denom);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, FoldaUiKit.dp(catCard, 8), 0, FoldaUiKit.dp(catCard, 3));

            TextView name = new TextView(this);
            name.setText(getString(labels[i]) + " (" + count + ")");
            name.setTextSize(13f);
            name.setTextColor(getColor(R.color.text_primary));
            FoldaUiKit.applyWeight(name, 500);
            name.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView size = new TextView(this);
            size.setText(SafFileHelper.formatBytes(bytes) + " · " + pct + "%");
            size.setTextSize(12f);
            size.setFontFeatureSettings("tnum");
            size.setTextColor(getColor(R.color.text_subtle));
            row.addView(name);
            row.addView(size);
            catCard.addView(row);

            ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            pb.setMax(100);
            pb.setProgress(pct);
            pb.setProgressTintList(android.content.res.ColorStateList.valueOf(getColor(colors[i])));
            pb.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, FoldaUiKit.dp(catCard, 5)));
            catCard.addView(pb);
        }
        resultsContainer.addView(catCard);

        // Largest files card
        if (!report.largestFiles.isEmpty()) {
            LinearLayout bigCard = makeCard();
            bigCard.addView(makeSectionTitle(getString(R.string.storage_largest)));
            for (SafFileHelper.DocEntry e : report.largestFiles) {
                bigCard.addView(makeFileRow(e, false));
            }
            resultsContainer.addView(bigCard);
        }

        // Duplicate groups card
        if (detectDuplicates) {
            LinearLayout dupCard = makeCard();
            dupCard.addView(makeSectionTitle(getString(R.string.storage_duplicates)
                    + " (" + report.duplicateGroups.size() + ")"));
            if (report.duplicateGroups.isEmpty()) {
                TextView empty = new TextView(this);
                empty.setText(R.string.storage_no_duplicates);
                empty.setTextColor(getColor(R.color.text_muted));
                empty.setTextSize(13f);
                empty.setPadding(0, FoldaUiKit.dp(dupCard, 8), 0, 0);
                dupCard.addView(empty);
            } else {
                for (int g = 0; g < report.duplicateGroups.size(); g++) {
                    List<SafFileHelper.DocEntry> group = report.duplicateGroups.get(g);
                    TextView header = new TextView(this);
                    header.setText("#" + (g + 1) + " · " + group.size() + " × "
                            + SafFileHelper.formatBytes(group.get(0).size));
                    header.setTextColor(getColor(R.color.warning_text));
                    header.setTextSize(12f);
                    header.setFontFeatureSettings("tnum");
                    header.setPadding(0, FoldaUiKit.dp(dupCard, 10), 0, FoldaUiKit.dp(dupCard, 2));
                    FoldaUiKit.applyWeight(header, 600);
                    dupCard.addView(header);
                    for (SafFileHelper.DocEntry e : group) {
                        dupCard.addView(makeFileRow(e, true));
                    }
                }
            }
            resultsContainer.addView(dupCard);
        }
    }

    private View makeFileRow(SafFileHelper.DocEntry entry, boolean showDelete) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundResource(R.drawable.bg_dialog_item);
        row.setMinimumHeight(FoldaUiKit.dp(resultsContainer, 48));
        int p = FoldaUiKit.dp(resultsContainer, 6);
        row.setPadding(p, p, p, p);

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView name = new TextView(this);
        name.setText(entry.name);
        name.setTextSize(13f);
        name.setMaxLines(1);
        name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        name.setTextColor(getColor(R.color.text_primary));
        FoldaUiKit.applyWeight(name, 500);
        textCol.addView(name);

        TextView sub = new TextView(this);
        sub.setText(SafFileHelper.formatBytes(entry.size)
                + (entry.relativePath.isEmpty() ? "" : " · " + entry.relativePath));
        sub.setTextSize(11f);
        sub.setFontFeatureSettings("tnum");
        sub.setMaxLines(1);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.START);
        sub.setTextColor(getColor(R.color.text_subtle));
        textCol.addView(sub);

        row.addView(textCol);
        row.setOnClickListener(v -> QuickPreviewSheet.show(this, root, entry, null));

        if (showDelete && entry.canDelete()) {
            TextView del = new TextView(this);
            del.setText(R.string.action_delete);
            del.setTextSize(11.5f);
            del.setTextColor(getColor(R.color.danger_text));
            del.setBackgroundResource(R.drawable.bg_button_danger);
            int dp = FoldaUiKit.dp(resultsContainer, 10);
            del.setPadding(dp, FoldaUiKit.dp(resultsContainer, 6), dp, FoldaUiKit.dp(resultsContainer, 6));
            del.setMinimumHeight(FoldaUiKit.dp(resultsContainer, 48));
            del.setGravity(Gravity.CENTER);
            del.setOnClickListener(v -> FoldaDialogs.showConfirmDialog(
                    this, root,
                    getString(R.string.action_confirm_delete_title),
                    entry.name,
                    getString(R.string.action_delete),
                    true,
                    () -> AsyncTaskRunner.runBackground(() -> {
                        boolean ok = SafFileHelper.deleteDocument(this, entry.uri);
                        AsyncTaskRunner.runOnMain(() -> toast(ok ? R.string.action_done : R.string.action_cancelled));
                    })));
            row.addView(del);
        }
        return row;
    }

    private LinearLayout makeCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_panel_group);
        int pad = FoldaUiKit.dp(resultsContainer, 14);
        card.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = FoldaUiKit.dp(resultsContainer, 10);
        card.setLayoutParams(lp);
        return card;
    }

    private TextView makeSectionTitle(String text) {
        TextView tv = new TextView(this);
        tv.setText(text.toUpperCase());
        tv.setTextSize(11f);
        tv.setLetterSpacing(0.08f);
        tv.setTextColor(getColor(R.color.text_muted));
        FoldaUiKit.applyWeight(tv, 600);
        return tv;
    }

    private void exportReport(Uri destUri) {
        if (lastReport == null) return;
        StringBuilder sb = new StringBuilder();
        sb.append("FOLDA Storage Intelligence Report\n");
        sb.append("Folder: ").append(lastFolderLabel).append('\n');
        sb.append("Files: ").append(lastReport.totalFiles).append(" | Folders: ").append(lastReport.totalDirs).append('\n');
        sb.append("Total size: ").append(SafFileHelper.formatBytes(lastReport.totalBytes)).append("\n\n");
        sb.append("Categories:\n");
        for (Map.Entry<SafFileHelper.Category, Long> entry : lastReport.bytesByCategory.entrySet()) {
            if (entry.getKey() == SafFileHelper.Category.ALL) continue;
            sb.append("  - ").append(entry.getKey().name()).append(": ")
                    .append(SafFileHelper.formatBytes(entry.getValue())).append(" (")
                    .append(lastReport.countByCategory.getOrDefault(entry.getKey(), 0)).append(")\n");
        }
        sb.append("\nLargest files:\n");
        for (SafFileHelper.DocEntry e : lastReport.largestFiles) {
            sb.append("  - ").append(e.relativePath).append(" (").append(SafFileHelper.formatBytes(e.size)).append(")\n");
        }
        sb.append("\nDuplicate groups: ").append(lastReport.duplicateGroups.size()).append('\n');
        AsyncTaskRunner.runBackground(() -> {
            try (OutputStream out = getContentResolver().openOutputStream(destUri)) {
                if (out == null) throw new Exception("Stream unavailable");
                out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
                out.flush();
                AsyncTaskRunner.runOnMain(() -> toast(R.string.action_done));
            } catch (Exception e) {
                AsyncTaskRunner.runOnMain(() -> toast(getString(R.string.action_error, e.getMessage())));
            }
        });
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
