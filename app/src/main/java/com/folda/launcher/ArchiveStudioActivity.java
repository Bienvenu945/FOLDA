package com.folda.launcher;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** Local Archive Studio: Create ZIP, inspect & safely extract ZIP, 7z, RAR4, TAR & TAR.GZ. */
public final class ArchiveStudioActivity extends FoldaBaseActivity {
    private static final int REQ_PICK_FILES_FOR_ZIP = 701;
    private static final int REQ_CREATE_ZIP_DEST = 702;
    private static final int REQ_INSPECT_ARCHIVE = 703;
    private static final int REQ_EXTRACT_ARCHIVE = 704;
    private static final int REQ_EXTRACT_DEST = 705;

    private View root;
    private TextView statusView;
    private LinearLayout listView;

    private final List<SafFileHelper.DocEntry> pendingZipEntries = new ArrayList<>();
    private Uri pendingExtractUri;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_archive_studio);

        root = findViewById(R.id.archive_root);
        statusView = findViewById(R.id.archive_status);
        listView = findViewById(R.id.archive_list);

        FoldaUiKit.applyEdgeToEdgePadding(root, 0, 0, 0, 0);
        FoldaUiKit.applyWeight(findViewById(R.id.archive_title), 600);
        FoldaUiKit.applyWeight(findViewById(R.id.archive_btn_create), 600);
        FoldaUiKit.applyWeight(findViewById(R.id.archive_btn_inspect), 500);
        FoldaUiKit.applyWeight(findViewById(R.id.archive_btn_extract), 500);

        findViewById(R.id.archive_btn_back).setOnClickListener(v -> finish());
        findViewById(R.id.archive_btn_create).setOnClickListener(v -> pickFilesToZip());
        findViewById(R.id.archive_btn_inspect).setOnClickListener(v -> pickArchive(REQ_INSPECT_ARCHIVE));
        findViewById(R.id.archive_btn_extract).setOnClickListener(v -> pickArchive(REQ_EXTRACT_ARCHIVE));

        PrefsStore.recordRecentTool(this, "archive");

        Uri initial = getIntent().getData();
        if (initial != null) inspectArchive(initial);
    }

    private void pickFilesToZip() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(intent, REQ_PICK_FILES_FOR_ZIP);
    }

    private void pickArchive(int requestCode) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        startActivityForResult(intent, requestCode);
    }

    private void inspectArchive(Uri uri) {
        FoldaDialogs.ProgressHandle progress = FoldaDialogs.showProgress(
                this, root, getString(R.string.archive_inspect), SafFileHelper.queryDisplayName(this, uri));
        AsyncTaskRunner.runBackground(() -> {
            try {
                List<FoldaArchiveEngine.ArchiveItem> items =
                        FoldaArchiveEngine.inspect(this, uri, progress.cancelled);
                AsyncTaskRunner.runOnMain(() -> {
                    progress.dismiss();
                    statusView.setText(getString(R.string.archive_entries_count, items.size()));
                    statusView.setVisibility(View.VISIBLE);
                    listView.removeAllViews();
                    listView.setVisibility(items.isEmpty() ? View.GONE : View.VISIBLE);
                    for (int i = 0; i < items.size(); i++) {
                        FoldaArchiveEngine.ArchiveItem item = items.get(i);
                        LinearLayout row = new LinearLayout(this);
                        row.setOrientation(LinearLayout.VERTICAL);
                        int pad = FoldaUiKit.dp(listView, 6);
                        row.setPadding(0, pad, 0, pad);

                        TextView name = new TextView(this);
                        name.setText((item.isDirectory ? "📁 " : "") + item.name);
                        name.setTextColor(getColor(R.color.text_primary));
                        name.setTextSize(13f);
                        FoldaUiKit.applyWeight(name, item.isDirectory ? 600 : 400);
                        row.addView(name);

                        if (!item.isDirectory && item.size > 0) {
                            TextView meta = new TextView(this);
                            String text = SafFileHelper.formatBytes(item.size);
                            if (item.compressedSize > 0) {
                                int ratio = (int) Math.round(100.0 - (item.compressedSize * 100.0 / item.size));
                                text += " → " + SafFileHelper.formatBytes(item.compressedSize)
                                        + " (" + Math.max(0, ratio) + "%)";
                            }
                            meta.setText(text);
                            meta.setTextColor(getColor(R.color.text_subtle));
                            meta.setTextSize(11f);
                            meta.setFontFeatureSettings("tnum");
                            row.addView(meta);
                        }
                        listView.addView(row);
                        if (i < items.size() - 1) {
                            View div = new View(this);
                            div.setLayoutParams(new LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.MATCH_PARENT,
                                    getResources().getDimensionPixelSize(R.dimen.stroke_hairline)));
                            div.setBackgroundResource(R.drawable.bg_divider_gradient);
                            listView.addView(div);
                        }
                    }
                });
            } catch (Exception e) {
                AsyncTaskRunner.runOnMain(() -> {
                    progress.dismiss();
                    toast(getString(R.string.action_error, e.getMessage()));
                });
            }
        });
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != Activity.RESULT_OK || data == null) return;

        if (requestCode == REQ_PICK_FILES_FOR_ZIP) {
            pendingZipEntries.clear();
            ClipData clip = data.getClipData();
            if (clip != null) {
                for (int i = 0; i < clip.getItemCount(); i++) {
                    Uri u = clip.getItemAt(i).getUri();
                    if (u != null) pendingZipEntries.add(SafFileHelper.querySingleDocument(this, u));
                }
            } else if (data.getData() != null) {
                pendingZipEntries.add(SafFileHelper.querySingleDocument(this, data.getData()));
            }
            if (!pendingZipEntries.isEmpty()) {
                Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                create.addCategory(Intent.CATEGORY_OPENABLE);
                create.setType("application/zip");
                create.putExtra(Intent.EXTRA_TITLE, "FOLDA_archive.zip");
                startActivityForResult(create, REQ_CREATE_ZIP_DEST);
            }
        } else if (requestCode == REQ_CREATE_ZIP_DEST && data.getData() != null) {
            Uri dest = data.getData();
            List<SafFileHelper.DocEntry> entries = new ArrayList<>(pendingZipEntries);
            FoldaDialogs.ProgressHandle progress = FoldaDialogs.showProgress(
                    this, root, getString(R.string.archive_create), "");
            AsyncTaskRunner.runBackground(() -> {
                try {
                    int count = FoldaToolsEngine.createZip(this, entries, dest, progress::update, progress.cancelled);
                    AsyncTaskRunner.runOnMain(() -> {
                        progress.dismiss();
                        toast(getString(R.string.explorer_zip_created, count));
                        inspectArchive(dest);
                    });
                } catch (Exception e) {
                    AsyncTaskRunner.runOnMain(() -> {
                        progress.dismiss();
                        toast(getString(R.string.action_error, e.getMessage()));
                    });
                }
            });
        } else if (requestCode == REQ_INSPECT_ARCHIVE && data.getData() != null) {
            inspectArchive(data.getData());
        } else if (requestCode == REQ_EXTRACT_ARCHIVE && data.getData() != null) {
            pendingExtractUri = data.getData();
            Intent destTree = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            startActivityForResult(destTree, REQ_EXTRACT_DEST);
        } else if (requestCode == REQ_EXTRACT_DEST && data.getData() != null && pendingExtractUri != null) {
            Uri arcUri = pendingExtractUri;
            Uri treeUri = data.getData();
            SafFileHelper.takePersistablePermission(this, treeUri, data);
            String docId = DocumentsContract.getTreeDocumentId(treeUri);
            FoldaDialogs.ProgressHandle progress = FoldaDialogs.showProgress(
                    this, root, getString(R.string.archive_extract), "");
            AsyncTaskRunner.runBackground(() -> {
                try {
                    int count = FoldaArchiveEngine.extract(
                            this, arcUri, treeUri, docId, progress::update, progress.cancelled);
                    AsyncTaskRunner.runOnMain(() -> {
                        progress.dismiss();
                        toast(getString(R.string.archive_extracted_count, count));
                    });
                } catch (Exception e) {
                    AsyncTaskRunner.runOnMain(() -> {
                        progress.dismiss();
                        toast(getString(R.string.action_error, e.getMessage()));
                    });
                }
            });
        }
    }
}
