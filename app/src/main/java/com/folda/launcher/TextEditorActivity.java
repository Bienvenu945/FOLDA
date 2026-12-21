package com.folda.launcher;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.Layout;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Local Text & Code Studio (<= 1 MB SAF files):
 * - Multi-language debounced syntax highlighting (JSON, XML, Markdown, Code, CSS)
 * - Bounded Undo/Redo stack + Quick Developer Symbol Strip
 * - Regex / Case-Sensitive Find & Replace with match navigation & scroll-to-match
 * - JSON/XML validation (line/col), Pretty-Print, Minify & 12 Text/Code Transforms
 * - Native Markdown Live Preview, Word Wrap toggle, Font Size, EOL & Encoding controls
 */
public final class TextEditorActivity extends FoldaBaseActivity {
    private static final int REQ_OPEN = 401;
    private static final int REQ_SAVE_AS = 402;
    private static final long MAX_BYTES = 1024L * 1024L;
    private static final long HIGHLIGHT_DEBOUNCE_MS = 120L;

    private View root;
    private TextView titleView;
    private TextView metaView;
    private TextView undoBtn;
    private TextView redoBtn;
    private ScrollView editorScroll;
    private TextView gutterView;
    private EditText contentView;
    private ScrollView previewScroll;
    private TextView previewText;
    private View symbolScroll;
    private LinearLayout symbolStrip;

    private View findBar;
    private EditText findInput;
    private EditText replaceInput;
    private TextView caseBtn;
    private TextView regexBtn;
    private TextView matchCounterView;
    private TextView previewBtn;
    private TextView wrapBtn;

    private Uri currentUri;
    private String currentName = "";
    private TextStudioEngine.Language currentLang = TextStudioEngine.Language.PLAIN;
    private Charset currentCharset = StandardCharsets.UTF_8;
    private String currentCharsetLabel = "UTF-8";
    private boolean currentBom = false;
    private String currentEol = "\n";
    private int fontSp = 13;
    private boolean wordWrap = true;
    private boolean previewMode = false;

    private boolean dirty = false;
    private boolean suppressingWatcher = false;
    private int lastLineCount = -1;

    private boolean matchCase = false;
    private boolean useRegex = false;
    private final List<int[]> searchMatches = new ArrayList<>();
    private int activeMatchIndex = -1;

    private final TextUndoManager undoManager = new TextUndoManager();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private TextStudioEngine.SyntaxPalette syntaxPalette;

    private final Runnable highlightTask = () -> {
        if (contentView == null || syntaxPalette == null) return;
        Editable ed = contentView.getText();
        TextStudioEngine.applySyntaxHighlighting(ed, currentLang, syntaxPalette);
        if (findBar.getVisibility() == View.VISIBLE) {
            TextStudioEngine.applySearchHighlights(ed, searchMatches, activeMatchIndex, syntaxPalette);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_text_editor);

        root = findViewById(R.id.editor_root);
        titleView = findViewById(R.id.editor_title);
        metaView = findViewById(R.id.editor_meta);
        undoBtn = findViewById(R.id.editor_btn_undo);
        redoBtn = findViewById(R.id.editor_btn_redo);
        editorScroll = findViewById(R.id.editor_scroll);
        gutterView = findViewById(R.id.editor_gutter);
        contentView = findViewById(R.id.editor_content);
        previewScroll = findViewById(R.id.editor_preview_scroll);
        previewText = findViewById(R.id.editor_preview_text);
        symbolScroll = findViewById(R.id.editor_symbol_scroll);
        symbolStrip = findViewById(R.id.editor_symbol_strip);

        findBar = findViewById(R.id.editor_find_bar);
        findInput = findViewById(R.id.editor_find_input);
        replaceInput = findViewById(R.id.editor_replace_input);
        caseBtn = findViewById(R.id.editor_btn_case);
        regexBtn = findViewById(R.id.editor_btn_regex);
        matchCounterView = findViewById(R.id.editor_match_counter);
        previewBtn = findViewById(R.id.editor_act_preview);
        wrapBtn = findViewById(R.id.editor_act_wrap);

        syntaxPalette = new TextStudioEngine.SyntaxPalette(
                getColor(R.color.syntax_keyword),
                getColor(R.color.syntax_string),
                getColor(R.color.syntax_comment),
                getColor(R.color.syntax_number),
                getColor(R.color.syntax_key),
                getColor(R.color.syntax_tag),
                getColor(R.color.highlight_bg),
                getColor(R.color.syntax_active_match),
                getColor(R.color.highlight_text)
        );

        FoldaUiKit.applyEdgeToEdgePadding(root, 0, 0, 0, 0);
        FoldaUiKit.applyWeight(titleView, 600);
        buildSymbolStrip();

        findViewById(R.id.editor_btn_back).setOnClickListener(v -> handleBack());
        findViewById(R.id.editor_title_wrap).setOnClickListener(v -> openGoToLinePrompt());
        findViewById(R.id.editor_btn_open).setOnClickListener(v -> openFilePicker());
        findViewById(R.id.editor_btn_save).setOnClickListener(v -> saveCurrent(false));
        findViewById(R.id.editor_act_save_as).setOnClickListener(v -> saveCurrent(true));

        undoBtn.setOnClickListener(v -> performUndo());
        redoBtn.setOnClickListener(v -> performRedo());

        findViewById(R.id.editor_act_find).setOnClickListener(v -> {
            FoldaUiKit.animateLayoutChange((ViewGroup) root);
            boolean show = findBar.getVisibility() != View.VISIBLE;
            findBar.setVisibility(show ? View.VISIBLE : View.GONE);
            if (show) {
                refreshSearchMatches(true);
                findInput.requestFocus();
            } else {
                searchMatches.clear();
                activeMatchIndex = -1;
                TextStudioEngine.applySearchHighlights(
                        contentView.getText(), searchMatches, -1, syntaxPalette);
            }
        });

        caseBtn.setOnClickListener(v -> {
            FoldaUiKit.hapticTap(v);
            matchCase = !matchCase;
            styleToggleChip(caseBtn, matchCase);
            refreshSearchMatches(true);
        });
        regexBtn.setOnClickListener(v -> {
            FoldaUiKit.hapticTap(v);
            useRegex = !useRegex;
            styleToggleChip(regexBtn, useRegex);
            refreshSearchMatches(true);
        });
        findViewById(R.id.editor_btn_find_prev).setOnClickListener(v -> navigateMatch(-1));
        findViewById(R.id.editor_btn_find_next).setOnClickListener(v -> navigateMatch(1));
        findViewById(R.id.editor_btn_replace_one).setOnClickListener(v -> replaceCurrentMatch());
        findViewById(R.id.editor_btn_replace_all).setOnClickListener(v -> replaceAll());

        findViewById(R.id.editor_act_format).setOnClickListener(v -> formatDocument(false));
        findViewById(R.id.editor_act_validate).setOnClickListener(v -> validateSyntax());
        findViewById(R.id.editor_act_tools).setOnClickListener(v -> openTransformsMenu());
        previewBtn.setOnClickListener(v -> toggleMarkdownPreview());
        wrapBtn.setOnClickListener(v -> toggleWordWrap());
        findViewById(R.id.editor_act_settings).setOnClickListener(v -> openSettingsDialog());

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

        findInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void afterTextChanged(Editable s) {}
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                refreshSearchMatches(true);
            }
        });

        contentView.addTextChangedListener(new TextWatcher() {
            private boolean boundaryTyped = false;

            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                boundaryTyped = false;
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (count == 1 && start < s.length()) {
                    char c = s.charAt(start);
                    boundaryTyped = Character.isWhitespace(c);
                }
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (!suppressingWatcher) {
                    dirty = true;
                    undoManager.onTextChanged(s.toString(), Math.max(0, contentView.getSelectionStart()), boundaryTyped);
                    updateUndoRedoButtons();
                }
                if (currentUri == null && currentName.isEmpty()) {
                    currentLang = TextStudioEngine.detectLanguage("", s.toString());
                }
                updateGutterAndMeta();
                scheduleSyntaxHighlight();
                if (findBar.getVisibility() == View.VISIBLE) {
                    refreshSearchMatches(false);
                }
            }
        });

        contentView.setOnClickListener(v -> updateMetaOnly());
        contentView.setOnKeyListener((v, keyCode, event) -> {
            mainHandler.post(this::updateMetaOnly);
            return false;
        });

        undoManager.reset("", 0);
        updateUndoRedoButtons();
        applyWordWrapUi();
        updateGutterAndMeta();
        PrefsStore.recordRecentTool(this, "editor");

        Uri initial = getIntent().getData();
        if (initial != null) {
            loadUri(initial);
        }
    }

    private void buildSymbolStrip() {
        String[] labels = {"Tab", "{", "}", "(", ")", "[", "]", "\"", "'", ":", ";", "=", "/", "<", ">", "#"};
        String[] inserts = {"  ", "{", "}", "(", ")", "[", "]", "\"", "'", ":", ";", "=", "/", "<", ">", "#"};
        for (int i = 0; i < labels.length; i++) {
            final String textToInsert = inserts[i];
            TextView key = new TextView(this);
            key.setText(labels[i]);
            key.setTextSize(13f);
            key.setTypeface(android.graphics.Typeface.MONOSPACE);
            key.setGravity(Gravity.CENTER);
            key.setMinWidth(dp(48));
            key.setMinHeight(dp(48));
            key.setPadding(dp(10), 0, dp(10), 0);
            key.setBackgroundResource(R.drawable.bg_chip_inactive);
            key.setTextColor(getColor(R.color.text_primary));
            key.setClickable(true);
            key.setFocusable(true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.setMarginStart(dp(6));
            key.setLayoutParams(lp);
            key.setOnClickListener(v -> {
                if (previewMode) return;
                FoldaUiKit.hapticTap(v);
                Editable ed = contentView.getText();
                int start = Math.max(0, contentView.getSelectionStart());
                int end = Math.max(0, contentView.getSelectionEnd());
                int lo = Math.min(start, end);
                int hi = Math.max(start, end);
                ed.replace(lo, hi, textToInsert);
            });
            symbolStrip.addView(key);
        }
    }

    private void performUndo() {
        TextUndoManager.Snapshot snap = undoManager.undo();
        if (snap == null) return;
        FoldaUiKit.hapticTap(undoBtn);
        applySnapshot(snap);
    }

    private void performRedo() {
        TextUndoManager.Snapshot snap = undoManager.redo();
        if (snap == null) return;
        FoldaUiKit.hapticTap(redoBtn);
        applySnapshot(snap);
    }

    private void applySnapshot(TextUndoManager.Snapshot snap) {
        suppressingWatcher = true;
        contentView.setText(snap.text);
        int sel = Math.max(0, Math.min(snap.text.length(), snap.selection));
        contentView.setSelection(sel);
        suppressingWatcher = false;
        dirty = true;
        updateUndoRedoButtons();
        updateGutterAndMeta();
        scheduleSyntaxHighlight();
        if (previewMode) refreshMarkdownPreview();
    }

    private void replaceEditorContent(String updated, int nextCursor) {
        String current = contentView.getText().toString();
        if (current.equals(updated)) return;
        undoManager.pushCheckpointNow(current, Math.max(0, contentView.getSelectionStart()));
        suppressingWatcher = true;
        contentView.setText(updated);
        int sel = Math.max(0, Math.min(updated.length(), nextCursor));
        contentView.setSelection(sel);
        suppressingWatcher = false;
        undoManager.pushCheckpointNow(updated, sel);
        dirty = true;
        updateUndoRedoButtons();
        updateGutterAndMeta();
        scheduleSyntaxHighlight();
        if (previewMode) refreshMarkdownPreview();
    }

    private void updateUndoRedoButtons() {
        boolean u = undoManager.canUndo();
        boolean r = undoManager.canRedo();
        undoBtn.setEnabled(u);
        undoBtn.setAlpha(u ? 1f : 0.32f);
        redoBtn.setEnabled(r);
        redoBtn.setAlpha(r ? 1f : 0.32f);
    }

    private void scheduleSyntaxHighlight() {
        mainHandler.removeCallbacks(highlightTask);
        mainHandler.postDelayed(highlightTask, HIGHLIGHT_DEBOUNCE_MS);
    }

    private void refreshSearchMatches(boolean jumpToFirst) {
        String query = findInput.getText().toString();
        String full = contentView.getText().toString();
        searchMatches.clear();
        searchMatches.addAll(TextStudioEngine.findAllMatches(full, query, matchCase, useRegex));
        if (searchMatches.isEmpty()) {
            activeMatchIndex = -1;
            matchCounterView.setText(R.string.editor_matches_none);
        } else {
            if (jumpToFirst || activeMatchIndex < 0 || activeMatchIndex >= searchMatches.size()) {
                activeMatchIndex = 0;
            }
            matchCounterView.setText(getString(R.string.editor_matches_count,
                    activeMatchIndex + 1, searchMatches.size()));
            if (jumpToFirst) {
                focusMatch(activeMatchIndex, false);
            }
        }
        TextStudioEngine.applySearchHighlights(
                contentView.getText(), searchMatches, activeMatchIndex, syntaxPalette);
    }

    private void navigateMatch(int delta) {
        if (searchMatches.isEmpty()) {
            refreshSearchMatches(true);
            return;
        }
        FoldaUiKit.hapticTap(findBar);
        activeMatchIndex = (activeMatchIndex + delta + searchMatches.size()) % searchMatches.size();
        matchCounterView.setText(getString(R.string.editor_matches_count,
                activeMatchIndex + 1, searchMatches.size()));
        TextStudioEngine.applySearchHighlights(
                contentView.getText(), searchMatches, activeMatchIndex, syntaxPalette);
        focusMatch(activeMatchIndex, true);
    }

    private void focusMatch(int index, boolean selectInEditor) {
        if (index < 0 || index >= searchMatches.size()) return;
        int[] pair = searchMatches.get(index);
        if (selectInEditor) {
            contentView.requestFocus();
            contentView.setSelection(pair[0], pair[1]);
        }
        scrollOffsetIntoView(pair[0]);
    }

    private void scrollOffsetIntoView(int offset) {
        Layout layout = contentView.getLayout();
        if (layout == null) return;
        int clamped = Math.max(0, Math.min(contentView.length(), offset));
        int line = layout.getLineForOffset(clamped);
        int y = Math.max(0, layout.getLineTop(line) - dp(40));
        editorScroll.smoothScrollTo(0, y);
    }

    private void replaceCurrentMatch() {
        if (searchMatches.isEmpty() || activeMatchIndex < 0 || activeMatchIndex >= searchMatches.size()) {
            return;
        }
        int[] pair = searchMatches.get(activeMatchIndex);
        String text = contentView.getText().toString();
        String replacement = replaceInput.getText().toString();
        String updated = text.substring(0, pair[0]) + replacement + text.substring(pair[1]);
        replaceEditorContent(updated, pair[0] + replacement.length());
        refreshSearchMatches(false);
        if (!searchMatches.isEmpty()) {
            focusMatch(Math.min(activeMatchIndex, searchMatches.size() - 1), true);
        }
    }

    private void replaceAll() {
        String find = findInput.getText().toString();
        if (find.isEmpty()) return;
        String replace = replaceInput.getText().toString();
        String source = contentView.getText().toString();
        String updated;
        try {
            int flags = matchCase ? 0 : (Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
            if (!useRegex) flags |= Pattern.LITERAL;
            Pattern pat = Pattern.compile(find, flags);
            Matcher m = pat.matcher(source);
            updated = useRegex ? m.replaceAll(replace) : m.replaceAll(Matcher.quoteReplacement(replace));
        } catch (Exception e) {
            toast(getString(R.string.action_error, e.getMessage()));
            return;
        }
        if (!updated.equals(source)) {
            FoldaUiKit.hapticTap(findBar);
            replaceEditorContent(updated, 0);
            refreshSearchMatches(false);
        }
    }

    private void formatDocument(boolean minify) {
        String raw = contentView.getText().toString();
        try {
            String out = TextStudioEngine.formatCode(currentLang, raw, minify);
            replaceEditorContent(out, 0);
            toast(R.string.editor_formatted);
        } catch (Exception e) {
            toast(getString(R.string.action_error, e.getMessage()));
        }
    }

    private void validateSyntax() {
        TextStudioEngine.ValidationResult res = TextStudioEngine.validateSyntax(
                currentLang, contentView.getText().toString());
        if (res.valid) {
            toast(R.string.editor_valid_ok);
        } else {
            toast(getString(R.string.action_error, res.message));
        }
    }

    private void openTransformsMenu() {
        TextToolsDialogs.showTransformsDialog(
                this,
                root,
                type -> {
                    try {
                        String raw = contentView.getText().toString();
                        String out = TextStudioEngine.applyTransform(raw, type);
                        replaceEditorContent(out, 0);
                    } catch (Exception e) {
                        toast(getString(R.string.action_error, e.getMessage()));
                    }
                },
                () -> formatDocument(true));
    }

    private void toggleMarkdownPreview() {
        FoldaUiKit.hapticTap(previewBtn);
        previewMode = !previewMode;
        if (previewMode) {
            refreshMarkdownPreview();
            editorScroll.setVisibility(View.GONE);
            symbolScroll.setVisibility(View.GONE);
            previewScroll.setVisibility(View.VISIBLE);
            previewBtn.setText(R.string.editor_edit_mode);
        } else {
            previewScroll.setVisibility(View.GONE);
            editorScroll.setVisibility(View.VISIBLE);
            symbolScroll.setVisibility(View.VISIBLE);
            previewBtn.setText(R.string.editor_preview);
        }
        styleToggleChip(previewBtn, previewMode);
    }

    private void refreshMarkdownPreview() {
        previewText.setText(TextStudioEngine.renderMarkdownPreview(
                contentView.getText().toString(),
                getColor(R.color.text_primary),
                getColor(R.color.text_muted),
                getColor(R.color.surface_chip_subtle),
                getColor(R.color.syntax_key)));
    }

    private void toggleWordWrap() {
        FoldaUiKit.hapticTap(wrapBtn);
        wordWrap = !wordWrap;
        applyWordWrapUi();
    }

    private void applyWordWrapUi() {
        contentView.setHorizontallyScrolling(!wordWrap);
        wrapBtn.setText(wordWrap ? R.string.editor_wrap_on : R.string.editor_wrap_off);
        styleToggleChip(wrapBtn, !wordWrap);
    }

    private void openGoToLinePrompt() {
        int totalLines = Math.max(1, countLines(contentView.getText()));
        FoldaDialogs.showTextPrompt(
                this,
                root,
                getString(R.string.editor_goto_title, totalLines),
                getString(R.string.editor_goto_hint),
                "1",
                getString(R.string.editor_goto_action),
                val -> {
                    try {
                        int targetLine = Math.max(1, Math.min(totalLines, Integer.parseInt(val.trim())));
                        int offset = offsetForLine(contentView.getText(), targetLine);
                        if (previewMode) toggleMarkdownPreview();
                        contentView.requestFocus();
                        contentView.setSelection(offset);
                        scrollOffsetIntoView(offset);
                        updateMetaOnly();
                    } catch (NumberFormatException ignored) {
                    }
                });
    }

    private void openSettingsDialog() {
        String text = contentView.getText().toString();
        int lines = countLines(text);
        String trimmed = text.trim();
        int words = trimmed.isEmpty() ? 0 : trimmed.split("\\s+").length;
        byte[] encoded = TextStudioEngine.encodeText(text, currentCharset, currentBom, currentEol);
        String stats = lines + " ln · " + words + " w · " + SafFileHelper.formatBytes(encoded.length);

        TextToolsDialogs.showSettingsDialog(
                this,
                root,
                fontSp,
                currentLang,
                currentEol,
                currentCharsetLabel,
                stats,
                new TextToolsDialogs.OnSettingsChanged() {
                    @Override
                    public void onFontSize(int sp) {
                        fontSp = sp;
                        contentView.setTextSize(sp);
                        gutterView.setTextSize(sp);
                    }

                    @Override
                    public void onLanguage(TextStudioEngine.Language lang) {
                        currentLang = lang;
                        updateMetaOnly();
                        scheduleSyntaxHighlight();
                    }

                    @Override
                    public void onEol(String eol) {
                        currentEol = eol;
                        dirty = true;
                        updateMetaOnly();
                    }

                    @Override
                    public void onCharset(Charset charset, String label) {
                        currentCharset = charset;
                        currentCharsetLabel = label;
                        currentBom = false;
                        dirty = true;
                        updateMetaOnly();
                    }
                });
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
                TextStudioEngine.DecodedFile decoded = TextStudioEngine.decodeBytes(out.toByteArray());
                String name = info != null ? info.name : SafFileHelper.queryDisplayName(this, uri);
                TextStudioEngine.Language detectedLang = TextStudioEngine.detectLanguage(name, decoded.normalizedText);
                AsyncTaskRunner.runOnMain(() -> {
                    p.dismiss();
                    currentUri = uri;
                    currentName = name;
                    currentCharset = decoded.charset;
                    currentCharsetLabel = decoded.charsetLabel;
                    currentBom = decoded.hasBom;
                    currentEol = decoded.eol;
                    currentLang = detectedLang;
                    titleView.setText(name);
                    suppressingWatcher = true;
                    contentView.setText(decoded.normalizedText);
                    suppressingWatcher = false;
                    dirty = false;
                    undoManager.reset(decoded.normalizedText, 0);
                    updateUndoRedoButtons();
                    lastLineCount = -1;
                    updateGutterAndMeta();
                    scheduleSyntaxHighlight();
                    if (previewMode) refreshMarkdownPreview();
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
        String text = contentView.getText().toString();
        byte[] bytes = TextStudioEngine.encodeText(text, currentCharset, currentBom, currentEol);
        AsyncTaskRunner.runBackground(() -> {
            try (OutputStream out = getContentResolver().openOutputStream(target, "wt")) {
                if (out == null) throw new Exception("Write stream unavailable");
                out.write(bytes);
                out.flush();
                String name = SafFileHelper.queryDisplayName(this, target);
                AsyncTaskRunner.runOnMain(() -> {
                    currentUri = target;
                    currentName = name;
                    currentLang = TextStudioEngine.detectLanguage(name, text);
                    titleView.setText(name);
                    dirty = false;
                    updateMetaOnly();
                    toast(R.string.editor_saved);
                });
            } catch (Exception e) {
                AsyncTaskRunner.runOnMain(() -> toast(getString(R.string.action_error, e.getMessage())));
            }
        });
    }

    private void updateGutterAndMeta() {
        CharSequence text = contentView.getText();
        int lines = countLines(text);
        if (lines != lastLineCount) {
            lastLineCount = lines;
            StringBuilder sb = new StringBuilder();
            int cap = Math.min(lines, 12000);
            for (int i = 1; i <= cap; i++) {
                sb.append(i);
                if (i < cap) sb.append('\n');
            }
            gutterView.setText(sb.toString());
        }
        updateMetaOnly();
    }

    private void updateMetaOnly() {
        CharSequence text = contentView.getText();
        int sel = Math.max(0, Math.min(text.length(), contentView.getSelectionStart()));
        int ln = 1;
        int lastNl = -1;
        for (int i = 0; i < sel; i++) {
            if (text.charAt(i) == '\n') {
                ln++;
                lastNl = i;
            }
        }
        int col = (sel - lastNl);
        String eolBadge = "\r\n".equals(currentEol) ? "CRLF" : "LF";
        String prefix = dirty ? "● " : "";
        String status = getString(R.string.editor_cursor_status,
                currentLang.label, currentCharsetLabel + " " + eolBadge, ln, col);
        metaView.setText(String.format(Locale.getDefault(), "%s%s", prefix, status));
    }

    private static int countLines(CharSequence text) {
        int lines = 1;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') lines++;
        }
        return lines;
    }

    private static int offsetForLine(CharSequence text, int targetLine) {
        if (targetLine <= 1) return 0;
        int line = 1;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                line++;
                if (line == targetLine) return i + 1;
            }
        }
        return text.length();
    }

    private void styleToggleChip(TextView chip, boolean active) {
        chip.setBackgroundResource(active ? R.drawable.bg_chip_active : R.drawable.bg_chip_inactive);
        chip.setTextColor(getColor(active ? R.color.chip_active_text : R.color.text_secondary));
        FoldaUiKit.applyWeight(chip, active ? 600 : 500);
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
    protected void onDestroy() {
        mainHandler.removeCallbacks(highlightTask);
        super.onDestroy();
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

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
