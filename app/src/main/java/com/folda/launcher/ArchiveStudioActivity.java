package com.folda.launcher;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Flagship Archive Studio:
 * - Multi-format creation (ZIP with level, 7z, TAR, TAR.GZ) from files or recursive SAF folders
 * - Magic-byte format detection & telemetry cockpit
 * - Interactive tree/flat explorer with search, category filter & isolated single-entry preview
 * - Selective or full extraction with dedicated subfolder & conflict policy (Rename/Skip/Overwrite)
 * - Integrity verification & 1-tap conversion to universal ZIP
 */
public final class ArchiveStudioActivity extends FoldaBaseActivity implements ArchiveExplorerBinder.Host {
    private static final int REQ_PICK_FILES_FOR_ARCHIVE = 701;
    private static final int REQ_PICK_FOLDER_FOR_ARCHIVE = 702;
    private static final int REQ_CREATE_ARCHIVE_DEST = 703;
    private static final int REQ_INSPECT_ARCHIVE = 704;
    private static final int REQ_EXTRACT_ARCHIVE = 705;
    private static final int REQ_EXTRACT_DEST = 706;
    private static final int REQ_CONVERT_ZIP_DEST = 707;

    private View root;
    private View reportCard;
    private View controlsCard;
    private TextView statusView;
    private LinearLayout listView;
    private View batchBar;
    private TextView batchSummary;
    private EditText searchInput;

    private final List<SafFileHelper.DocEntry> pendingCreateEntries = new ArrayList<>();
    private FoldaArchiveEngine.ArchiveFormat pendingCreateFormat = FoldaArchiveEngine.ArchiveFormat.ZIP;
    private int pendingZipLevel = 6;
    private String pendingCreateFilename = "FOLDA_archive.zip";

    private Uri activeArchiveUri;
    private FoldaArchiveEngine.ArchiveReport activeReport;
    private Uri pendingExtractUri;
    private FoldaArchiveEngine.ArchiveFormat pendingExtractFormat;
    private String pendingExtractSubfolder = "";
    private FoldaArchiveEngine.ConflictPolicy pendingConflictPolicy = FoldaArchiveEngine.ConflictPolicy.RENAME;
    private Set<String> pendingExtractSelection = null;

    private boolean treeMode = true;
    private String currentTreePath = "";
    private SafFileHelper.Category catFilter = null;
    private final Set<String> selectedPaths = new LinkedHashSet<>();
    private final List<File> ephemeralPreviews = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_archive_studio);

        root = findViewById(R.id.archive_root);
        reportCard = findViewById(R.id.archive_report_card);
        controlsCard = findViewById(R.id.archive_controls_card);
        statusView = findViewById(R.id.archive_status);
        listView = findViewById(R.id.archive_list);
        batchBar = findViewById(R.id.archive_batch_bar);
        batchSummary = findViewById(R.id.archive_batch_summary);
        searchInput = findViewById(R.id.archive_search);

        FoldaUiKit.applyEdgeToEdgePadding(root, 0, 0, 0, 0);
        FoldaUiKit.applyWeight(findViewById(R.id.archive_title), 600);
        FoldaUiKit.applyWeight(findViewById(R.id.archive_btn_create), 600);

        findViewById(R.id.archive_btn_back).setOnClickListener(v -> finish());
        findViewById(R.id.archive_btn_create).setOnClickListener(v -> pickFilesForArchive());
        findViewById(R.id.archive_btn_create_folder).setOnClickListener(v -> pickFolderForArchive());
        findViewById(R.id.archive_btn_inspect).setOnClickListener(v -> pickArchive(REQ_INSPECT_ARCHIVE));
        findViewById(R.id.archive_btn_extract).setOnClickListener(v -> pickArchive(REQ_EXTRACT_ARCHIVE));

        findViewById(R.id.archive_act_extract_all).setOnClickListener(v -> {
            if (activeArchiveUri == null || activeReport == null) return;
            openExtractOptionsDialog(activeArchiveUri, activeReport.format, activeReport.archiveName, null);
        });
        findViewById(R.id.archive_act_test).setOnClickListener(v -> runIntegrityCheck());
        findViewById(R.id.archive_act_to_zip).setOnClickListener(v -> launchConvertToZip());

        findViewById(R.id.archive_mode_tree).setOnClickListener(v -> {
            treeMode = true;
            refreshExplorerControls();
            renderExplorer();
        });
        findViewById(R.id.archive_mode_flat).setOnClickListener(v -> {
            treeMode = false;
            refreshExplorerControls();
            renderExplorer();
        });
        findViewById(R.id.archive_cat_all).setOnClickListener(v -> setCatFilter(null));
        findViewById(R.id.archive_cat_images).setOnClickListener(v -> setCatFilter(SafFileHelper.Category.IMAGES));
        findViewById(R.id.archive_cat_docs).setOnClickListener(v -> setCatFilter(SafFileHelper.Category.DOCUMENTS));
        findViewById(R.id.archive_cat_code).setOnClickListener(v -> setCatFilter(SafFileHelper.Category.CODE));

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void afterTextChanged(Editable s) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                renderExplorer();
            }
        });

        findViewById(R.id.archive_batch_clear).setOnClickListener(v -> {
            selectedPaths.clear();
            updateBatchBar();
            renderExplorer();
        });
        findViewById(R.id.archive_batch_extract).setOnClickListener(v -> {
            if (activeArchiveUri == null || activeReport == null || selectedPaths.isEmpty()) return;
            openExtractOptionsDialog(activeArchiveUri, activeReport.format,
                    activeReport.archiveName, new HashSet<>(selectedPaths));
        });

        PrefsStore.recordRecentTool(this, "archive");

        Uri initial = getIntent().getData();
        if (initial != null) inspectArchive(initial);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        for (File f : ephemeralPreviews) {
            try {
                if (f.exists()) f.delete();
            } catch (Exception ignored) {
            }
        }
        ephemeralPreviews.clear();
    }

    private void setCatFilter(SafFileHelper.Category cat) {
        catFilter = cat;
        refreshExplorerControls();
        renderExplorer();
    }

    private void refreshExplorerControls() {
        styleChip(findViewById(R.id.archive_mode_tree), treeMode);
        styleChip(findViewById(R.id.archive_mode_flat), !treeMode);
        styleChip(findViewById(R.id.archive_cat_all), catFilter == null);
        styleChip(findViewById(R.id.archive_cat_images), catFilter == SafFileHelper.Category.IMAGES);
        styleChip(findViewById(R.id.archive_cat_docs), catFilter == SafFileHelper.Category.DOCUMENTS);
        styleChip(findViewById(R.id.archive_cat_code), catFilter == SafFileHelper.Category.CODE);
    }

    private void styleChip(TextView chip, boolean active) {
        chip.setBackgroundResource(active ? R.drawable.bg_chip_active : R.drawable.bg_chip_inactive);
        chip.setTextColor(getColor(active ? R.color.chip_active_text : R.color.text_secondary));
        FoldaUiKit.applyWeight(chip, active ? 600 : 500);
    }

    private void pickFilesForArchive() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(intent, REQ_PICK_FILES_FOR_ARCHIVE);
    }

    private void pickFolderForArchive() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        startActivityForResult(intent, REQ_PICK_FOLDER_FOR_ARCHIVE);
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
                FoldaArchiveEngine.ArchiveReport report = FoldaArchiveEngine.inspectReport(this, uri, progress.cancelled);
                AsyncTaskRunner.runOnMain(() -> {
                    progress.dismiss();
                    activeArchiveUri = uri;
                    activeReport = report;
                    selectedPaths.clear();
                    currentTreePath = "";
                    treeMode = true;
                    catFilter = null;
                    searchInput.setText("");

                    bindReportCockpit(report);
                    refreshExplorerControls();
                    updateBatchBar();
                    renderExplorer();
                });
            } catch (Exception e) {
                AsyncTaskRunner.runOnMain(() -> {
                    progress.dismiss();
                    toast(getString(R.string.action_error, e.getMessage()));
                });
            }
        });
    }

    private void bindReportCockpit(FoldaArchiveEngine.ArchiveReport r) {
        reportCard.setVisibility(View.VISIBLE);
        controlsCard.setVisibility(View.VISIBLE);

        ((TextView) findViewById(R.id.archive_format_badge)).setText(r.format.label);
        ((TextView) findViewById(R.id.archive_name_label)).setText(r.archiveName);
        ((TextView) findViewById(R.id.archive_stats_text)).setText(getString(
                R.string.archive_stats_line,
                r.totalFiles, r.totalDirs, SafFileHelper.formatBytes(r.totalUncompressed)));

        TextView ratioBadge = findViewById(R.id.archive_ratio_badge);
        StorageStackedBarView bar = findViewById(R.id.archive_ratio_bar);
        long comp = r.archiveBytes > 0L ? r.archiveBytes : r.totalCompressed;
        if (r.totalUncompressed > 0L && comp > 0L) {
            int saved = Math.max(0, (int) Math.round(100.0 - (comp * 100.0 / r.totalUncompressed)));
            ratioBadge.setText(getString(R.string.archive_ratio_badge, saved));
            ratioBadge.setVisibility(View.VISIBLE);
            bar.setSegments(Arrays.asList(
                    new StorageStackedBarView.BarPart(comp, getColor(R.color.status_dot))),
                    Math.max(r.totalUncompressed, comp), true);
        } else {
            ratioBadge.setVisibility(View.GONE);
            bar.setSegments(new ArrayList<>(), 1L, false);
        }

        findViewById(R.id.archive_truncated_warn).setVisibility(r.truncated ? View.VISIBLE : View.GONE);
        findViewById(R.id.archive_act_to_zip).setVisibility(
                r.format == FoldaArchiveEngine.ArchiveFormat.ZIP ? View.GONE : View.VISIBLE);
    }

    private void renderExplorer() {
        if (activeReport == null) return;
        ArchiveExplorerBinder.render(this, listView, statusView, activeReport, treeMode,
                currentTreePath, searchInput.getText().toString(), catFilter, selectedPaths, this);
    }

    private void updateBatchBar() {
        if (selectedPaths.isEmpty()) {
            batchBar.setVisibility(View.GONE);
        } else {
            batchSummary.setText(getString(R.string.archive_batch_summary, selectedPaths.size()));
            batchBar.setVisibility(View.VISIBLE);
        }
    }

    private void showCreateOptionsDialog(String defaultBaseName) {
        Dialog dialog = createGlassDialog();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundResource(R.drawable.bg_dialog_surface);
        int pad = FoldaUiKit.dp(root, 20);
        box.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText(R.string.archive_create_options);
        title.setTextSize(16f);
        title.setTextColor(getColor(R.color.text_primary));
        FoldaUiKit.applyWeight(title, 600);
        box.addView(title);

        EditText nameInput = new EditText(this);
        nameInput.setTextColor(getColor(R.color.text_primary));
        nameInput.setHintTextColor(getColor(R.color.text_subtle));
        nameInput.setBackgroundResource(R.drawable.bg_input);
        int ip = FoldaUiKit.dp(root, 12);
        nameInput.setPadding(ip, ip, ip, ip);
        nameInput.setText(defaultBaseName);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        nlp.topMargin = FoldaUiKit.dp(root, 12);
        nameInput.setLayoutParams(nlp);
        box.addView(nameInput);

        TextView fmtLbl = makeLabel(getString(R.string.archive_format_label));
        box.addView(fmtLbl);

        final FoldaArchiveEngine.ArchiveFormat[] chosenFmt = {FoldaArchiveEngine.ArchiveFormat.ZIP};
        final int[] chosenLevel = {6};

        LinearLayout fmtRow = new LinearLayout(this);
        fmtRow.setOrientation(LinearLayout.HORIZONTAL);
        FoldaArchiveEngine.ArchiveFormat[] fmts = {
                FoldaArchiveEngine.ArchiveFormat.ZIP,
                FoldaArchiveEngine.ArchiveFormat.SEVEN_Z,
                FoldaArchiveEngine.ArchiveFormat.TAR_GZ,
                FoldaArchiveEngine.ArchiveFormat.TAR
        };
        TextView[] fmtChips = new TextView[fmts.length];

        TextView lvlLbl = makeLabel(getString(R.string.archive_level_label));
        LinearLayout lvlRow = new LinearLayout(this);
        lvlRow.setOrientation(LinearLayout.HORIZONTAL);
        int[] levels = {0, 6, 9};
        int[] lvlNames = {R.string.archive_level_store, R.string.archive_level_balanced, R.string.archive_level_max};
        TextView[] lvlChips = new TextView[levels.length];

        Runnable refresh = () -> {
            for (int i = 0; i < fmts.length; i++) {
                styleChip(fmtChips[i], fmts[i] == chosenFmt[0]);
            }
            boolean isZip = chosenFmt[0] == FoldaArchiveEngine.ArchiveFormat.ZIP;
            lvlLbl.setVisibility(isZip ? View.VISIBLE : View.GONE);
            lvlRow.setVisibility(isZip ? View.VISIBLE : View.GONE);
            for (int i = 0; i < levels.length; i++) {
                styleChip(lvlChips[i], levels[i] == chosenLevel[0]);
            }
        };

        for (int i = 0; i < fmts.length; i++) {
            final FoldaArchiveEngine.ArchiveFormat f = fmts[i];
            fmtChips[i] = makeDialogChip(f.label);
            if (i > 0) ((LinearLayout.LayoutParams) fmtChips[i].getLayoutParams()).setMarginStart(FoldaUiKit.dp(root, 6));
            fmtChips[i].setOnClickListener(v -> { chosenFmt[0] = f; refresh.run(); });
            fmtRow.addView(fmtChips[i]);
        }
        box.addView(fmtRow);
        box.addView(lvlLbl);

        for (int i = 0; i < levels.length; i++) {
            final int lv = levels[i];
            lvlChips[i] = makeDialogChip(getString(lvlNames[i]));
            if (i > 0) ((LinearLayout.LayoutParams) lvlChips[i].getLayoutParams()).setMarginStart(FoldaUiKit.dp(root, 6));
            lvlChips[i].setOnClickListener(v -> { chosenLevel[0] = lv; refresh.run(); });
            lvlRow.addView(lvlChips[i]);
        }
        box.addView(lvlRow);
        refresh.run();

        TextView confirm = new TextView(this);
        confirm.setText(R.string.archive_continue_dest);
        confirm.setBackgroundResource(R.drawable.bg_button_primary_small);
        confirm.setTextColor(getColor(R.color.accent_foreground));
        confirm.setGravity(Gravity.CENTER);
        confirm.setMinimumHeight(FoldaUiKit.dp(root, 48));
        FoldaUiKit.applyWeight(confirm, 600);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.topMargin = FoldaUiKit.dp(root, 16);
        confirm.setLayoutParams(clp);
        confirm.setOnClickListener(v -> {
            dialog.dismiss();
            String base = nameInput.getText().toString().trim();
            if (base.isEmpty()) base = "FOLDA_archive";
            pendingCreateFormat = chosenFmt[0];
            pendingZipLevel = chosenLevel[0];
            pendingCreateFilename = base.endsWith(pendingCreateFormat.ext) ? base : base + pendingCreateFormat.ext;
            Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            create.addCategory(Intent.CATEGORY_OPENABLE);
            create.setType(pendingCreateFormat.mime);
            create.putExtra(Intent.EXTRA_TITLE, pendingCreateFilename);
            startActivityForResult(create, REQ_CREATE_ARCHIVE_DEST);
        });
        box.addView(confirm);

        showGlassContent(dialog, box);
    }

    private void openExtractOptionsDialog(
            Uri arcUri,
            FoldaArchiveEngine.ArchiveFormat fmt,
            String arcName,
            Set<String> selection) {
        Dialog dialog = createGlassDialog();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundResource(R.drawable.bg_dialog_surface);
        int pad = FoldaUiKit.dp(root, 20);
        box.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText(R.string.archive_extract_options);
        title.setTextSize(16f);
        title.setTextColor(getColor(R.color.text_primary));
        FoldaUiKit.applyWeight(title, 600);
        box.addView(title);

        final boolean[] useSub = {true};
        LinearLayout subRow = new LinearLayout(this);
        subRow.setOrientation(LinearLayout.HORIZONTAL);
        subRow.setGravity(Gravity.CENTER_VERTICAL);
        subRow.setMinimumHeight(FoldaUiKit.dp(root, 48));
        ImageView cb = new ImageView(this);
        cb.setImageResource(R.drawable.ic_checkbox_on);
        cb.setLayoutParams(new LinearLayout.LayoutParams(FoldaUiKit.dp(root, 20), FoldaUiKit.dp(root, 20)));
        TextView subLbl = new TextView(this);
        subLbl.setText(R.string.archive_use_subfolder);
        subLbl.setTextColor(getColor(R.color.text_primary));
        subLbl.setTextSize(13f);
        subLbl.setPadding(FoldaUiKit.dp(root, 10), 0, 0, 0);
        subRow.addView(cb);
        subRow.addView(subLbl);
        subRow.setOnClickListener(v -> {
            useSub[0] = !useSub[0];
            cb.setImageResource(useSub[0] ? R.drawable.ic_checkbox_on : R.drawable.ic_checkbox_off);
        });
        LinearLayout.LayoutParams srlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        srlp.topMargin = FoldaUiKit.dp(root, 10);
        subRow.setLayoutParams(srlp);
        box.addView(subRow);

        box.addView(makeLabel(getString(R.string.archive_conflict_label)));
        final FoldaArchiveEngine.ConflictPolicy[] chosenPolicy = {FoldaArchiveEngine.ConflictPolicy.RENAME};
        LinearLayout polRow = new LinearLayout(this);
        polRow.setOrientation(LinearLayout.HORIZONTAL);
        FoldaArchiveEngine.ConflictPolicy[] policies = {
                FoldaArchiveEngine.ConflictPolicy.RENAME,
                FoldaArchiveEngine.ConflictPolicy.SKIP,
                FoldaArchiveEngine.ConflictPolicy.OVERWRITE
        };
        int[] polLabels = {R.string.archive_conflict_rename, R.string.archive_conflict_skip, R.string.archive_conflict_overwrite};
        TextView[] polChips = new TextView[policies.length];

        Runnable refresh = () -> {
            for (int i = 0; i < policies.length; i++) styleChip(polChips[i], policies[i] == chosenPolicy[0]);
        };
        for (int i = 0; i < policies.length; i++) {
            final FoldaArchiveEngine.ConflictPolicy p = policies[i];
            polChips[i] = makeDialogChip(getString(polLabels[i]));
            if (i > 0) ((LinearLayout.LayoutParams) polChips[i].getLayoutParams()).setMarginStart(FoldaUiKit.dp(root, 6));
            polChips[i].setOnClickListener(v -> { chosenPolicy[0] = p; refresh.run(); });
            polRow.addView(polChips[i]);
        }
        refresh.run();
        box.addView(polRow);

        TextView go = new TextView(this);
        go.setText(R.string.archive_continue_dest);
        go.setBackgroundResource(R.drawable.bg_button_primary_small);
        go.setTextColor(getColor(R.color.accent_foreground));
        go.setGravity(Gravity.CENTER);
        go.setMinimumHeight(FoldaUiKit.dp(root, 48));
        FoldaUiKit.applyWeight(go, 600);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        glp.topMargin = FoldaUiKit.dp(root, 16);
        go.setLayoutParams(glp);
        go.setOnClickListener(v -> {
            dialog.dismiss();
            pendingExtractUri = arcUri;
            pendingExtractFormat = fmt;
            pendingExtractSelection = selection;
            pendingConflictPolicy = chosenPolicy[0];
            pendingExtractSubfolder = useSub[0] ? stripArchiveExt(arcName) : "";
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_EXTRACT_DEST);
        });
        box.addView(go);

        showGlassContent(dialog, box);
    }

    private void runIntegrityCheck() {
        if (activeArchiveUri == null || activeReport == null) return;
        FoldaDialogs.ProgressHandle progress = FoldaDialogs.showProgress(
                this, root, getString(R.string.archive_test_integrity), activeReport.archiveName);
        AsyncTaskRunner.runBackground(() -> {
            try {
                FoldaArchiveEngine.IntegrityReport ir = FoldaArchiveEngine.verifyIntegrity(
                        this, activeArchiveUri, activeReport.format, progress::update, progress.cancelled);
                AsyncTaskRunner.runOnMain(() -> {
                    progress.dismiss();
                    LinkedHashMap<String, String> rows = new LinkedHashMap<>();
                    rows.put(activeReport.archiveName, ir.failedFiles == 0
                            ? getString(R.string.archive_integrity_ok, ir.testedFiles, ir.testedFiles,
                            SafFileHelper.formatBytes(ir.bytesVerified))
                            : getString(R.string.archive_integrity_fail, ir.failedFiles, ir.testedFiles));
                    for (int i = 0; i < Math.min(5, ir.errorMessages.size()); i++) {
                        rows.put("#" + (i + 1), ir.errorMessages.get(i));
                    }
                    FoldaDialogs.showInfoCard(this, root, getString(R.string.archive_test_integrity),
                            rows, null, null);
                });
            } catch (Exception e) {
                AsyncTaskRunner.runOnMain(() -> {
                    progress.dismiss();
                    toast(getString(R.string.action_error, e.getMessage()));
                });
            }
        });
    }

    private void launchConvertToZip() {
        if (activeArchiveUri == null || activeReport == null) return;
        Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        create.addCategory(Intent.CATEGORY_OPENABLE);
        create.setType("application/zip");
        create.putExtra(Intent.EXTRA_TITLE, stripArchiveExt(activeReport.archiveName) + ".zip");
        startActivityForResult(create, REQ_CONVERT_ZIP_DEST);
    }

    @Override
    public void onNavigatePath(String nextPath) {
        currentTreePath = nextPath == null ? "" : nextPath;
        renderExplorer();
    }

    @Override
    public void onToggleSelectPath(String cleanPath) {
        if (selectedPaths.contains(cleanPath)) selectedPaths.remove(cleanPath);
        else selectedPaths.add(cleanPath);
        updateBatchBar();
        renderExplorer();
    }

    @Override
    public void onPreviewArchiveEntry(FoldaArchiveEngine.ArchiveItem item) {
        if (activeArchiveUri == null || activeReport == null || item.isDirectory) return;
        FoldaDialogs.ProgressHandle progress = FoldaDialogs.showProgress(
                this, root, getString(R.string.action_preview), item.name);
        AsyncTaskRunner.runBackground(() -> {
            try {
                File tmp = FoldaArchiveEngine.extractEntryToCache(
                        this, activeArchiveUri, activeReport.format, item.cleanPath, progress.cancelled);
                ephemeralPreviews.add(tmp);
                SafFileHelper.DocEntry previewEntry = new SafFileHelper.DocEntry(
                        Uri.fromFile(tmp), "", item.name, "", tmp.length(),
                        item.lastModifiedMs, 0, item.cleanPath);
                AsyncTaskRunner.runOnMain(() -> {
                    progress.dismiss();
                    QuickPreviewSheet.show(this, root, previewEntry, null);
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

        if (requestCode == REQ_PICK_FILES_FOR_ARCHIVE) {
            pendingCreateEntries.clear();
            ClipData clip = data.getClipData();
            if (clip != null) {
                for (int i = 0; i < clip.getItemCount(); i++) {
                    Uri u = clip.getItemAt(i).getUri();
                    if (u != null) pendingCreateEntries.add(SafFileHelper.querySingleDocument(this, u));
                }
            } else if (data.getData() != null) {
                pendingCreateEntries.add(SafFileHelper.querySingleDocument(this, data.getData()));
            }
            if (!pendingCreateEntries.isEmpty()) showCreateOptionsDialog("FOLDA_archive");
        } else if (requestCode == REQ_PICK_FOLDER_FOR_ARCHIVE && data.getData() != null) {
            Uri treeUri = data.getData();
            SafFileHelper.takePersistablePermission(this, treeUri, data);
            String folderName = SafFileHelper.queryDisplayName(this, treeUri);
            FoldaDialogs.ProgressHandle progress = FoldaDialogs.showProgress(
                    this, root, getString(R.string.archive_create_folder), folderName);
            AsyncTaskRunner.runBackground(() -> {
                List<SafFileHelper.DocEntry> all = SafFileHelper.listChildren(
                        this, treeUri, DocumentsContract.getTreeDocumentId(treeUri),
                        true, "", 5000, progress.cancelled);
                pendingCreateEntries.clear();
                for (SafFileHelper.DocEntry e : all) {
                    if (!e.isDirectory) pendingCreateEntries.add(e);
                }
                AsyncTaskRunner.runOnMain(() -> {
                    progress.dismiss();
                    if (!pendingCreateEntries.isEmpty()) showCreateOptionsDialog(folderName);
                });
            });
        } else if (requestCode == REQ_CREATE_ARCHIVE_DEST && data.getData() != null) {
            Uri dest = data.getData();
            List<SafFileHelper.DocEntry> entries = new ArrayList<>(pendingCreateEntries);
            FoldaArchiveEngine.ArchiveFormat fmt = pendingCreateFormat;
            int level = pendingZipLevel;
            FoldaDialogs.ProgressHandle progress = FoldaDialogs.showProgress(
                    this, root, getString(R.string.archive_create), pendingCreateFilename);
            AsyncTaskRunner.runBackground(() -> {
                try {
                    int count = FoldaArchiveEngine.createArchive(
                            this, entries, fmt, level, dest, progress::update, progress.cancelled);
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
            Uri u = data.getData();
            String name = SafFileHelper.queryDisplayName(this, u);
            FoldaArchiveEngine.ArchiveFormat fmt = FoldaArchiveEngine.detectFormat(this, u, name);
            if (fmt == FoldaArchiveEngine.ArchiveFormat.RAR5) {
                toast(getString(R.string.action_error, "RAR5"));
                return;
            }
            openExtractOptionsDialog(u, fmt, name, null);
        } else if (requestCode == REQ_EXTRACT_DEST && data.getData() != null && pendingExtractUri != null) {
            Uri arcUri = pendingExtractUri;
            Uri treeUri = data.getData();
            SafFileHelper.takePersistablePermission(this, treeUri, data);
            String docId = DocumentsContract.getTreeDocumentId(treeUri);
            FoldaDialogs.ProgressHandle progress = FoldaDialogs.showProgress(
                    this, root, getString(R.string.archive_extract), "");
            AsyncTaskRunner.runBackground(() -> {
                try {
                    int count = FoldaArchiveEngine.extractSelected(
                            this, arcUri, pendingExtractFormat, treeUri, docId,
                            pendingExtractSubfolder, pendingExtractSelection, pendingConflictPolicy,
                            progress::update, progress.cancelled);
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
        } else if (requestCode == REQ_CONVERT_ZIP_DEST && data.getData() != null && activeArchiveUri != null && activeReport != null) {
            Uri dest = data.getData();
            FoldaDialogs.ProgressHandle progress = FoldaDialogs.showProgress(
                    this, root, getString(R.string.archive_convert_zip), activeReport.archiveName);
            AsyncTaskRunner.runBackground(() -> {
                try {
                    int count = FoldaArchiveEngine.convertToZip(
                            this, activeArchiveUri, activeReport.format, dest, progress::update, progress.cancelled);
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
        }
    }

    private Dialog createGlassDialog() {
        Dialog d = new Dialog(this, R.style.Theme_FoldaDialog);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        return d;
    }

    private void showGlassContent(Dialog dialog, View box) {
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

    private TextView makeLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text.toUpperCase(Locale.ROOT));
        tv.setTextSize(10.5f);
        tv.setLetterSpacing(0.06f);
        tv.setTextColor(getColor(R.color.text_muted));
        FoldaUiKit.applyWeight(tv, 600);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = FoldaUiKit.dp(root, 14);
        lp.bottomMargin = FoldaUiKit.dp(root, 6);
        tv.setLayoutParams(lp);
        return tv;
    }

    private TextView makeDialogChip(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(12f);
        tv.setGravity(Gravity.CENTER);
        tv.setMinimumHeight(FoldaUiKit.dp(root, 48));
        int ph = FoldaUiKit.dp(root, 10);
        tv.setPadding(ph, 0, ph, 0);
        tv.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        return tv;
    }

    private static String stripArchiveExt(String name) {
        if (name == null || name.isEmpty()) return "extracted";
        String lower = name.toLowerCase(Locale.ROOT);
        String[] exts = {".tar.gz", ".tar.bz2", ".tar.xz", ".tgz", ".tbz2", ".txz", ".zip", ".7z", ".rar", ".tar"};
        for (String ext : exts) {
            if (lower.endsWith(ext)) return name.substring(0, name.length() - ext.length());
        }
        return name;
    }
}
