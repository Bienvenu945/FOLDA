package com.folda.launcher;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/** Offline AES-256-GCM Encrypted Vault Activity. */
public final class VaultActivity extends FoldaBaseActivity {
    private static final int REQ_IMPORT = 801;
    private static final int REQ_EXPORT = 802;

    private VaultEngine engine;
    private View root;
    private View lockPanel;
    private View contentPanel;
    private View lockBtn;
    private EditText passphraseInput;
    private TextView emptyView;
    private LinearLayout listView;
    private VaultEngine.VaultEntry pendingExport;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_vault);

        engine = new VaultEngine(this);
        root = findViewById(R.id.vault_root);
        lockPanel = findViewById(R.id.vault_lock_panel);
        contentPanel = findViewById(R.id.vault_content_panel);
        lockBtn = findViewById(R.id.vault_btn_lock);
        passphraseInput = findViewById(R.id.vault_passphrase_input);
        emptyView = findViewById(R.id.vault_empty);
        listView = findViewById(R.id.vault_list);

        FoldaUiKit.applyEdgeToEdgePadding(root, 0, 0, 0, 0);
        FoldaUiKit.applyWeight(findViewById(R.id.vault_title), 600);
        FoldaUiKit.applyWeight(findViewById(R.id.vault_lock_title), 600);
        FoldaUiKit.applyWeight(findViewById(R.id.vault_btn_unlock), 600);
        FoldaUiKit.applyWeight(findViewById(R.id.vault_btn_import), 600);

        updateLockTitle();

        findViewById(R.id.vault_btn_back).setOnClickListener(v -> finish());
        findViewById(R.id.vault_btn_unlock).setOnClickListener(v -> unlockVault());
        lockBtn.setOnClickListener(v -> lockVault());
        findViewById(R.id.vault_btn_import).setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            startActivityForResult(intent, REQ_IMPORT);
        });

        PrefsStore.recordRecentTool(this, "vault");
    }

    private void updateLockTitle() {
        TextView lockTitle = findViewById(R.id.vault_lock_title);
        TextView unlockBtn = findViewById(R.id.vault_btn_unlock);
        if (engine.isInitialized()) {
            lockTitle.setText(R.string.vault_unlock_title);
            unlockBtn.setText(R.string.vault_unlock);
        } else {
            lockTitle.setText(R.string.vault_create_title);
            unlockBtn.setText(R.string.vault_create);
        }
    }

    private void unlockVault() {
        String raw = passphraseInput.getText().toString();
        if (raw.length() < 4) {
            toast(R.string.vault_passphrase_short);
            return;
        }
        char[] chars = raw.toCharArray();
        FoldaDialogs.ProgressHandle p = FoldaDialogs.showProgress(
                this, root, getString(R.string.tool_vault_title), getString(R.string.action_working));
        AsyncTaskRunner.runBackground(() -> {
            try {
                List<VaultEngine.VaultEntry> entries = engine.createOrUnlock(chars);
                AsyncTaskRunner.runOnMain(() -> {
                    p.dismiss();
                    passphraseInput.setText("");
                    lockPanel.setVisibility(View.GONE);
                    contentPanel.setVisibility(View.VISIBLE);
                    lockBtn.setVisibility(View.VISIBLE);
                    renderEntries(entries);
                });
            } catch (Exception e) {
                AsyncTaskRunner.runOnMain(() -> {
                    p.dismiss();
                    toast(R.string.vault_wrong_passphrase);
                });
            }
        });
    }

    private void lockVault() {
        engine.lock();
        contentPanel.setVisibility(View.GONE);
        lockBtn.setVisibility(View.GONE);
        lockPanel.setVisibility(View.VISIBLE);
        listView.removeAllViews();
        updateLockTitle();
    }

    private void refreshEntries() {
        AsyncTaskRunner.runBackground(() -> {
            try {
                List<VaultEngine.VaultEntry> entries = engine.listEntries();
                AsyncTaskRunner.runOnMain(() -> renderEntries(entries));
            } catch (Exception e) {
                AsyncTaskRunner.runOnMain(() -> toast(getString(R.string.action_error, e.getMessage())));
            }
        });
    }

    private void renderEntries(List<VaultEngine.VaultEntry> entries) {
        listView.removeAllViews();
        if (entries.isEmpty()) {
            listView.setVisibility(View.GONE);
            emptyView.setVisibility(View.VISIBLE);
            return;
        }
        emptyView.setVisibility(View.GONE);
        listView.setVisibility(View.VISIBLE);
        for (int i = 0; i < entries.size(); i++) {
            VaultEngine.VaultEntry entry = entries.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(FoldaUiKit.dp(listView, 56));
            int pad = FoldaUiKit.dp(listView, 8);
            row.setPadding(pad, pad, pad, pad);

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView name = new TextView(this);
            name.setText(entry.name);
            name.setTextSize(13.5f);
            name.setMaxLines(1);
            name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            name.setTextColor(getColor(R.color.text_primary));
            FoldaUiKit.applyWeight(name, 500);
            col.addView(name);

            TextView meta = new TextView(this);
            meta.setText(SafFileHelper.formatBytes(entry.size) + " · " + SafFileHelper.formatDate(this, entry.addedMs));
            meta.setTextSize(11.5f);
            meta.setFontFeatureSettings("tnum");
            meta.setTextColor(getColor(R.color.text_subtle));
            col.addView(meta);
            row.addView(col);

            TextView exportBtn = new TextView(this);
            exportBtn.setText(R.string.vault_export);
            exportBtn.setTextSize(11.5f);
            exportBtn.setBackgroundResource(R.drawable.bg_chip_inactive);
            exportBtn.setTextColor(getColor(R.color.text_secondary));
            exportBtn.setGravity(Gravity.CENTER);
            exportBtn.setMinimumHeight(FoldaUiKit.dp(listView, 48));
            int hp = FoldaUiKit.dp(listView, 10);
            exportBtn.setPadding(hp, 0, hp, 0);
            exportBtn.setOnClickListener(v -> {
                pendingExport = entry;
                Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                create.addCategory(Intent.CATEGORY_OPENABLE);
                create.setType(entry.mimeType);
                create.putExtra(Intent.EXTRA_TITLE, entry.name);
                startActivityForResult(create, REQ_EXPORT);
            });
            row.addView(exportBtn);

            TextView delBtn = new TextView(this);
            delBtn.setText(R.string.action_delete);
            delBtn.setTextSize(11.5f);
            delBtn.setBackgroundResource(R.drawable.bg_button_danger);
            delBtn.setTextColor(getColor(R.color.danger_text));
            delBtn.setGravity(Gravity.CENTER);
            delBtn.setMinimumHeight(FoldaUiKit.dp(listView, 48));
            delBtn.setPadding(hp, 0, hp, 0);
            LinearLayout.LayoutParams delLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            delLp.setMarginStart(FoldaUiKit.dp(listView, 6));
            delBtn.setLayoutParams(delLp);
            delBtn.setOnClickListener(v -> FoldaDialogs.showConfirmDialog(
                    this, root,
                    getString(R.string.action_confirm_delete_title),
                    entry.name,
                    getString(R.string.action_delete),
                    true,
                    () -> AsyncTaskRunner.runBackground(() -> {
                        try {
                            engine.deleteEntry(entry);
                            AsyncTaskRunner.runOnMain(this::refreshEntries);
                        } catch (Exception e) {
                            AsyncTaskRunner.runOnMain(() -> toast(getString(R.string.action_error, e.getMessage())));
                        }
                    })));
            row.addView(delBtn);

            listView.addView(row);
            if (i < entries.size() - 1) {
                View div = new View(this);
                div.setLayoutParams(new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        getResources().getDimensionPixelSize(R.dimen.stroke_hairline)));
                div.setBackgroundResource(R.drawable.bg_divider_gradient);
                listView.addView(div);
            }
        }
    }

    @Override
    protected void onDestroy() {
        engine.lock();
        super.onDestroy();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (requestCode == REQ_IMPORT) {
            FoldaDialogs.ProgressHandle p = FoldaDialogs.showProgress(
                    this, root, getString(R.string.vault_import), SafFileHelper.queryDisplayName(this, uri));
            AsyncTaskRunner.runBackground(() -> {
                try {
                    engine.importFromUri(this, uri);
                    AsyncTaskRunner.runOnMain(() -> {
                        p.dismiss();
                        toast(R.string.action_done);
                        refreshEntries();
                    });
                } catch (Exception e) {
                    AsyncTaskRunner.runOnMain(() -> {
                        p.dismiss();
                        toast(getString(R.string.action_error, e.getMessage()));
                    });
                }
            });
        } else if (requestCode == REQ_EXPORT && pendingExport != null) {
            VaultEngine.VaultEntry target = pendingExport;
            FoldaDialogs.ProgressHandle p = FoldaDialogs.showProgress(
                    this, root, getString(R.string.vault_export), target.name);
            AsyncTaskRunner.runBackground(() -> {
                try {
                    engine.exportToUri(this, target, uri);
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
        }
    }
}
