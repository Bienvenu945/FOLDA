package com.folda.launcher;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Xml;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;

/**
 * Local Text & Code Studio (≤ 1 MB SAF files):
 * system monospace editor, line numbers gutter, Find & Replace,
 * JSON/XML syntax validation, Save / Save As, unsaved-changes prompt.
 */
public final class TextEditorActivity extends FoldaBaseActivity {
    private static final int REQ_OPEN = 401;
    private static final int REQ_SAVE_AS = 402;
    private static final long MAX_BYTES = 1024L * 1024L;

    private View root;
    private TextView titleView;
    private TextView metaView;
    private TextView gutterView;
    private EditText contentView;
    private View findBar;
    private EditText findInput;
    private EditText replaceInput;

    private Uri currentUri;
    private String currentName = "";
    private boolean dirty = false;
    private boolean suppressingWatcher = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_text_editor);

        root = findViewById(R.id.editor_root);
        titleView = findViewById(R.id.editor_title);
        metaView = findViewById(R.id.editor_meta);
        gutterView = findViewById(R.id.editor_gutter);
        contentView = findViewById(R.id.editor_content);
        findBar = findViewById(R.id.editor_find_bar);
        findInput = findViewById(R.id.editor_find_input);
        replaceInput = findViewById(R.id.editor_replace_input);

        FoldaUiKit.applyEdgeToEdgePadding(root, 0, 0, 0, 0);
        FoldaUiKit.applyWeight(titleView, 600);

        findViewById(R.id.editor_btn_back).setOnClickListener(v -> handleBack());
        findViewById(R.id.editor_btn_open).setOnClickListener(v -> openFilePicker());
        findViewById(R.id.editor_btn_save).setOnClickListener(v -> saveCurrent(false));
        findViewById(R.id.editor_act_save_as).setOnClickListener(v -> saveCurrent(true));
        findViewById(R.id.editor_act_find).setOnClickListener(v -> {
            FoldaUiKit.animateLayoutChange((android.view.ViewGroup) root);
            findBar.setVisibility(findBar.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
        });
        findViewById(R.id.editor_btn_replace_all).setOnClickListener(v -> replaceAll());
        findViewById(R.id.editor_act_validate).setOnClickListener(v -> validateSyntax());
        findViewById(R.id.editor_act_copy).setOnClickListener(v ->
                FoldaToolDialogs.copyToClipboard(this, currentName.isEmpty() ? "FOLDA" : currentName,
                        contentView.getText().toString()));
        findViewById(R.id.editor_act_share).setOnClickListener(v -> {
            if (currentUri != null) {
                SafFileHelper.shareUri(this, currentUri, "text/plain", getString(R.string.action_share));
            } else {
                Intent share = new Intent(Intent.ACTION_SEND);
                share.setType("text/plain");
                share.putExtra(Intent.EXTRA_TEXT, contentView.getText().toString());
                startActivity(Intent.createChooser(share, getString(R.string.action_share)));
            }
        });

        contentView.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void afterTextChanged(Editable s) {}
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (!suppressingWatcher) {
                    dirty = true;
                }
                updateGutterAndMeta();
            }
        });

        PrefsStore.recordRecentTool(this, "editor");
        updateGutterAndMeta();

        Uri initial = getIntent().getData();
        if (initial != null) {
            loadUri(initial);
        }
    }

    private void openFilePicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQ_OPEN);
        } catch (Exception e) {
            toast(getString(R.string.action_error, e.getMessage()));
        }
    }

    private void loadUri(Uri uri) {
        SafFileHelper.DocEntry info = SafFileHelper.querySingleDocument(this, uri);
        if (info != null && info.size > MAX_BYTES) {
            toast(R.string.editor_too_large);
            return;
        }
        FoldaDialogs.ProgressHandle p = FoldaDialogs.showProgress(this, root,
                getString(R.string.tool_editor_title), info != null ? info.name : "");
        AsyncTaskRunner.runBackground(() -> {
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new Exception("Stream unavailable");
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int read;
                long total = 0L;
                while ((read = in.read(buf)) != -1) {
                    total += read;
                    if (total > MAX_BYTES) throw new Exception(getString(R.string.editor_too_large));
                    out.write(buf, 0, read);
                }
                String text = new String(out.toByteArray(), StandardCharsets.UTF_8);
                String name = info != null ? info.name : SafFileHelper.queryDisplayName(this, uri);
                AsyncTaskRunner.runOnMain(() -> {
                    p.dismiss();
                    currentUri = uri;
                    currentName = name;
                    titleView.setText(name);
                    suppressingWatcher = true;
                    contentView.setText(text);
                    suppressingWatcher = false;
                    dirty = false;
                    updateGutterAndMeta();
                });
            } catch (Exception e) {
                AsyncTaskRunner.runOnMain(() -> {
                    p.dismiss();
                    toast(getString(R.string.action_error, e.getMessage()));
                });
            }
        });
    }

    private void saveCurrent(boolean forceSaveAs) {
        if (forceSaveAs || currentUri == null) {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("text/plain");
            intent.putExtra(Intent.EXTRA_TITLE, currentName.isEmpty() ? "note.txt" : currentName);
            try {
                startActivityForResult(intent, REQ_SAVE_AS);
            } catch (Exception e) {
                toast(getString(R.string.action_error, e.getMessage()));
            }
            return;
        }
        writeToUri(currentUri);
    }

    private void writeToUri(Uri target) {
        byte[] bytes = contentView.getText().toString().getBytes(StandardCharsets.UTF_8);
        AsyncTaskRunner.runBackground(() -> {
            try (OutputStream out = getContentResolver().openOutputStream(target, "wt")) {
                if (out == null) throw new Exception("Write stream unavailable");
                out.write(bytes);
                out.flush();
                String name = SafFileHelper.queryDisplayName(this, target);
                AsyncTaskRunner.runOnMain(() -> {
                    currentUri = target;
                    currentName = name;
                    titleView.setText(name);
                    dirty = false;
                    updateGutterAndMeta();
                    toast(R.string.editor_saved);
                });
            } catch (Exception e) {
                AsyncTaskRunner.runOnMain(() -> toast(getString(R.string.action_error, e.getMessage())));
            }
        });
    }

    private void replaceAll() {
        String find = findInput.getText().toString();
        if (find.isEmpty()) return;
        String replace = replaceInput.getText().toString();
        String updated = contentView.getText().toString().replace(find, replace);
        contentView.setText(updated);
    }

    private void validateSyntax() {
        String ext = SafFileHelper.getExtension(currentName);
        String text = contentView.getText().toString().trim();
        try {
            if ("json".equals(ext) || text.startsWith("{") || text.startsWith("[")) {
                if (text.startsWith("[")) new JSONArray(text);
                else new JSONObject(text);
                toast(R.string.editor_valid_ok);
            } else if ("xml".equals(ext) || "svg".equals(ext) || text.startsWith("<")) {
                XmlPullParser parser = Xml.newPullParser();
                parser.setInput(new StringReader(text));
                while (parser.next() != XmlPullParser.END_DOCUMENT) {
                    // iterate to validate structure
                }
                toast(R.string.editor_valid_ok);
            } else {
                toast(text.isEmpty() ? "0 chars" : text.length() + " chars");
            }
        } catch (Exception e) {
            toast(getString(R.string.action_error, e.getMessage()));
        }
    }

    private void updateGutterAndMeta() {
        CharSequence text = contentView.getText();
        int lines = 1;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') lines++;
        }
        StringBuilder sb = new StringBuilder();
        int cap = Math.min(lines, 1500);
        for (int i = 1; i <= cap; i++) {
            sb.append(i);
            if (i < cap) sb.append('\n');
        }
        gutterView.setText(sb.toString());
        metaView.setText((dirty ? "● " : "") + lines + " lines · "
                + SafFileHelper.formatBytes(text.toString().getBytes(StandardCharsets.UTF_8).length));
    }

    private void handleBack() {
        if (!dirty) {
            finish();
            return;
        }
        FoldaDialogs.showConfirmDialog(
                this,
                root,
                getString(R.string.editor_unsaved_title),
                getString(R.string.editor_unsaved_body),
                getString(R.string.editor_discard),
                true,
                this::finish);
    }

    @Override
    public void onBackPressed() {
        handleBack();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        SafFileHelper.takePersistablePermission(this, uri, data);
        if (requestCode == REQ_OPEN) {
            loadUri(uri);
        } else if (requestCode == REQ_SAVE_AS) {
            writeToUri(uri);
        }
    }
}
