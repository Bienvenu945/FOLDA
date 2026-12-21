package com.folda.launcher;

import android.graphics.Typeface;
import android.text.Editable;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.LeadingMarginSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.util.Base64;
import android.util.Xml;

import org.json.JSONArray;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

import java.io.StringReader;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-SDK engine for Text & Code Studio:
 * - Language & encoding/EOL detection (UTF-8 / UTF-16 / ISO-8859-1, LF / CRLF)
 * - Fast debounced syntax highlighting via isolated marker spans (safe with IME)
 * - Regex / literal match search
 * - JSON/XML validation (with line/col), Pretty-Print & Minify
 * - Developer text transforms & native Markdown preview rendering
 */
public final class TextStudioEngine {
    public enum Language {
        PLAIN("Plain"),
        JSON("JSON"),
        XML("XML"),
        MARKDOWN("Markdown"),
        CODE("Code"),
        CSS("CSS"),
        CSV("CSV");

        public final String label;

        Language(String label) {
            this.label = label;
        }
    }

    public enum TransformType {
        SORT_ASC,
        SORT_DESC,
        DEDUPE_LINES,
        TRIM_TRAILING,
        NUMBER_LINES,
        UPPERCASE,
        LOWERCASE,
        TITLE_CASE,
        BASE64_ENCODE,
        BASE64_DECODE,
        URL_ENCODE,
        URL_DECODE
    }

    public static final class DecodedFile {
        public final Charset charset;
        public final String charsetLabel;
        public final boolean hasBom;
        public final String eol;
        public final String normalizedText;

        DecodedFile(Charset charset, String charsetLabel, boolean hasBom, String eol, String normalizedText) {
            this.charset = charset;
            this.charsetLabel = charsetLabel;
            this.hasBom = hasBom;
            this.eol = eol;
            this.normalizedText = normalizedText;
        }
    }

    public static final class SyntaxPalette {
        public final int keyword;
        public final int string;
        public final int comment;
        public final int number;
        public final int key;
        public final int tag;
        public final int matchBg;
        public final int activeMatchBg;
        public final int matchText;

        public SyntaxPalette(int keyword, int string, int comment, int number,
                             int key, int tag, int matchBg, int activeMatchBg, int matchText) {
            this.keyword = keyword;
            this.string = string;
            this.comment = comment;
            this.number = number;
            this.key = key;
            this.tag = tag;
            this.matchBg = matchBg;
            this.activeMatchBg = activeMatchBg;
            this.matchText = matchText;
        }
    }

    public static final class ValidationResult {
        public final boolean valid;
        public final String message;

        ValidationResult(boolean valid, String message) {
            this.valid = valid;
            this.message = message;
        }
    }

    // Isolated marker spans so IME composing underlines are never disturbed
    private static final class FoldaColorSpan extends ForegroundColorSpan {
        FoldaColorSpan(int color) { super(color); }
    }

    private static final class FoldaStyleSpan extends StyleSpan {
        FoldaStyleSpan(int style) { super(style); }
    }

    private static final class FoldaMatchSpan extends BackgroundColorSpan {
        FoldaMatchSpan(int color) { super(color); }
    }

    private static final class FoldaMatchFgSpan extends ForegroundColorSpan {
        FoldaMatchFgSpan(int color) { super(color); }
    }

    private static final int MAX_SYNTAX_CHARS = 240_000;
    private static final int MAX_MATCHES = 2000;

    private static final Pattern JSON_KEY_PAT = Pattern.compile("\"(\\\\.|[^\"\\\\])*\"(?=\\s*:)");
    private static final Pattern STRING_PAT = Pattern.compile("\"(?:\\\\.|[^\"\\\\])*\"|'(?:\\\\.|[^'\\\\])*'");
    private static final Pattern NUMBER_PAT = Pattern.compile("\\b-?(?:0x[0-9a-fA-F]+|\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?)\\b");
    private static final Pattern JSON_LIT_PAT = Pattern.compile("\\b(true|false|null)\\b");

    private static final Pattern XML_COMMENT_PAT = Pattern.compile("<!--[\\s\\S]*?-->");
    private static final Pattern XML_TAG_PAT = Pattern.compile("</?[A-Za-z_][\\w:.-]*|/?>");
    private static final Pattern XML_ATTR_PAT = Pattern.compile("\\b([A-Za-z_:][\\w:.-]*)(?=\\s*=)");

    private static final Pattern CODE_COMMENT_PAT = Pattern.compile("//[^\\n]*|/\\*[\\s\\S]*?\\*/|#[^\\n]*");
    private static final Pattern CODE_KEYWORD_PAT = Pattern.compile(
            "\\b(abstract|as|async|await|boolean|break|byte|case|catch|char|class|const|continue|"
                    + "def|default|delete|do|double|elif|else|enum|export|extends|false|final|finally|"
                    + "float|for|from|fun|function|if|implements|import|in|int|interface|is|let|long|"
                    + "new|null|object|override|package|private|protected|public|return|short|static|"
                    + "struct|super|switch|this|throw|throws|true|try|typeof|val|var|void|while|"
                    + "SELECT|FROM|WHERE|INSERT|INTO|VALUES|UPDATE|SET|DELETE|CREATE|TABLE|JOIN|ORDER|BY|GROUP|LIMIT)\\b");

    private static final Pattern MD_HEADING_PAT = Pattern.compile("(?m)^#{1,6}\\s+.*$");
    private static final Pattern MD_CODE_PAT = Pattern.compile("```[\\s\\S]*?```|`[^`\\n]+`");
    private static final Pattern MD_QUOTE_PAT = Pattern.compile("(?m)^>.*$");
    private static final Pattern MD_LINK_PAT = Pattern.compile("\\[[^\\]\\n]+\\]\\([^)\\n]+\\)");

    private TextStudioEngine() {}

    public static DecodedFile decodeBytes(byte[] raw) {
        if (raw == null || raw.length == 0) {
            return new DecodedFile(StandardCharsets.UTF_8, "UTF-8", false, "\n", "");
        }
        Charset charset = StandardCharsets.UTF_8;
        String label = "UTF-8";
        boolean bom = false;
        int offset = 0;

        if (raw.length >= 3 && (raw[0] & 0xFF) == 0xEF && (raw[1] & 0xFF) == 0xBB && (raw[2] & 0xFF) == 0xBF) {
            charset = StandardCharsets.UTF_8;
            label = "UTF-8 BOM";
            bom = true;
            offset = 3;
        } else if (raw.length >= 2 && (raw[0] & 0xFF) == 0xFE && (raw[1] & 0xFF) == 0xFF) {
            charset = StandardCharsets.UTF_16BE;
            label = "UTF-16 BE";
            bom = true;
            offset = 2;
        } else if (raw.length >= 2 && (raw[0] & 0xFF) == 0xFF && (raw[1] & 0xFF) == 0xFE) {
            charset = StandardCharsets.UTF_16LE;
            label = "UTF-16 LE";
            bom = true;
            offset = 2;
        }

        String text;
        if (bom) {
            text = new String(raw, offset, raw.length - offset, charset);
        } else {
            try {
                CharBuffer cb = StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(raw));
                text = cb.toString();
            } catch (CharacterCodingException ex) {
                charset = StandardCharsets.ISO_8859_1;
                label = "ISO-8859-1";
                text = new String(raw, charset);
            }
        }

        String eol = text.contains("\r\n") ? "\r\n" : "\n";
        String normalized = text.replace("\r\n", "\n").replace("\r", "\n");
        return new DecodedFile(charset, label, bom, eol, normalized);
    }

    public static byte[] encodeText(String normalizedText, Charset charset, boolean hasBom, String eol) {
        String safe = normalizedText == null ? "" : normalizedText;
        if ("\r\n".equals(eol)) {
            safe = safe.replace("\n", "\r\n");
        }
        Charset cs = charset == null ? StandardCharsets.UTF_8 : charset;
        byte[] payload = safe.getBytes(cs);
        if (!hasBom) return payload;

        byte[] bomBytes;
        if (cs.equals(StandardCharsets.UTF_16BE)) {
            bomBytes = new byte[]{(byte) 0xFE, (byte) 0xFF};
        } else if (cs.equals(StandardCharsets.UTF_16LE)) {
            bomBytes = new byte[]{(byte) 0xFF, (byte) 0xFE};
        } else {
            bomBytes = new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
        }
        byte[] out = new byte[bomBytes.length + payload.length];
        System.arraycopy(bomBytes, 0, out, 0, bomBytes.length);
        System.arraycopy(payload, 0, out, bomBytes.length, payload.length);
        return out;
    }

    public static Language detectLanguage(String fileName, String text) {
        String ext = SafFileHelper.getExtension(fileName == null ? "" : fileName).toLowerCase(Locale.ROOT);
        switch (ext) {
            case "json":
            case "geojson":
            case "arb":
                return Language.JSON;
            case "xml":
            case "svg":
            case "html":
            case "htm":
            case "xhtml":
            case "plist":
                return Language.XML;
            case "md":
            case "markdown":
                return Language.MARKDOWN;
            case "css":
            case "scss":
                return Language.CSS;
            case "csv":
            case "tsv":
                return Language.CSV;
            case "java":
            case "kt":
            case "kts":
            case "js":
            case "jsx":
            case "ts":
            case "tsx":
            case "py":
            case "sql":
            case "sh":
            case "bash":
            case "c":
            case "cpp":
            case "h":
            case "hpp":
            case "rs":
            case "go":
            case "yaml":
            case "yml":
            case "gradle":
            case "properties":
            case "ini":
            case "toml":
                return Language.CODE;
            default:
                break;
        }
        String trimmed = text == null ? "" : text.trim();
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) return Language.JSON;
        if (trimmed.startsWith("<") && trimmed.contains(">")) return Language.XML;
        if (trimmed.startsWith("# ") || trimmed.contains("\n## ")) return Language.MARKDOWN;
        return Language.PLAIN;
    }

    public static void applySyntaxHighlighting(Editable editable, Language lang, SyntaxPalette p) {
        if (editable == null || p == null) return;
        clearSyntaxSpans(editable);
        if (lang == null || lang == Language.PLAIN || lang == Language.CSV) return;
        if (editable.length() == 0 || editable.length() > MAX_SYNTAX_CHARS) return;

        String src = editable.toString();
        if (lang == Language.JSON) {
            applyPatternColor(editable, NUMBER_PAT, src, p.number, false);
            applyPatternColor(editable, JSON_LIT_PAT, src, p.keyword, true);
            applyPatternColor(editable, STRING_PAT, src, p.string, false);
            applyPatternColor(editable, JSON_KEY_PAT, src, p.key, false);
        } else if (lang == Language.XML) {
            applyPatternColor(editable, XML_TAG_PAT, src, p.tag, true);
            applyPatternColor(editable, XML_ATTR_PAT, src, p.key, false);
            applyPatternColor(editable, STRING_PAT, src, p.string, false);
            applyPatternColor(editable, XML_COMMENT_PAT, src, p.comment, false);
        } else if (lang == Language.MARKDOWN) {
            applyPatternColor(editable, MD_LINK_PAT, src, p.string, false);
            applyPatternColor(editable, MD_QUOTE_PAT, src, p.comment, false);
            applyPatternColor(editable, MD_CODE_PAT, src, p.tag, false);
            applyPatternColor(editable, MD_HEADING_PAT, src, p.keyword, true);
        } else {
            applyPatternColor(editable, NUMBER_PAT, src, p.number, false);
            applyPatternColor(editable, CODE_KEYWORD_PAT, src, p.keyword, true);
            applyPatternColor(editable, STRING_PAT, src, p.string, false);
            applyPatternColor(editable, CODE_COMMENT_PAT, src, p.comment, false);
        }
    }

    public static void applySearchHighlights(
            Editable editable, List<int[]> matches, int activeIdx, SyntaxPalette p) {
        if (editable == null || p == null) return;
        FoldaMatchSpan[] oldBg = editable.getSpans(0, editable.length(), FoldaMatchSpan.class);
        for (FoldaMatchSpan s : oldBg) editable.removeSpan(s);
        FoldaMatchFgSpan[] oldFg = editable.getSpans(0, editable.length(), FoldaMatchFgSpan.class);
        for (FoldaMatchFgSpan s : oldFg) editable.removeSpan(s);

        if (matches == null || matches.isEmpty()) return;
        int len = editable.length();
        for (int i = 0; i < matches.size(); i++) {
            int[] pair = matches.get(i);
            int start = Math.max(0, pair[0]);
            int end = Math.min(len, pair[1]);
            if (start < end) {
                int bg = (i == activeIdx) ? p.activeMatchBg : p.matchBg;
                editable.setSpan(new FoldaMatchSpan(bg), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (i == activeIdx) {
                    editable.setSpan(new FoldaMatchFgSpan(p.matchText), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
        }
    }

    private static void clearSyntaxSpans(Editable editable) {
        FoldaColorSpan[] colors = editable.getSpans(0, editable.length(), FoldaColorSpan.class);
        for (FoldaColorSpan s : colors) editable.removeSpan(s);
        FoldaStyleSpan[] styles = editable.getSpans(0, editable.length(), FoldaStyleSpan.class);
        for (FoldaStyleSpan s : styles) editable.removeSpan(s);
    }

    private static void applyPatternColor(
            Editable editable, Pattern pat, String src, int color, boolean bold) {
        Matcher m = pat.matcher(src);
        while (m.find()) {
            int s = m.start();
            int e = m.end();
            if (s < e) {
                editable.setSpan(new FoldaColorSpan(color), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (bold) {
                    editable.setSpan(new FoldaStyleSpan(Typeface.BOLD), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
        }
    }

    public static List<int[]> findAllMatches(String text, String query, boolean matchCase, boolean regex) {
        List<int[]> matches = new ArrayList<>();
        if (text == null || query == null || query.isEmpty()) return matches;
        try {
            int flags = matchCase ? 0 : (Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
            if (!regex) flags |= Pattern.LITERAL;
            Pattern pat = Pattern.compile(query, flags);
            Matcher m = pat.matcher(text);
            while (m.find()) {
                if (m.start() == m.end()) {
                    if (m.end() >= text.length()) break;
                    continue;
                }
                matches.add(new int[]{m.start(), m.end()});
                if (matches.size() >= MAX_MATCHES) break;
            }
        } catch (Exception ignored) {
        }
        return matches;
    }

    public static ValidationResult validateSyntax(Language lang, String text) {
        String trimmed = text == null ? "" : text.trim();
        if (trimmed.isEmpty()) {
            return new ValidationResult(true, "0 chars");
        }
        try {
            if (lang == Language.JSON || trimmed.startsWith("{") || trimmed.startsWith("[")) {
                if (trimmed.startsWith("[")) new JSONArray(trimmed);
                else new JSONObject(trimmed);
                return new ValidationResult(true, "JSON OK");
            } else if (lang == Language.XML || trimmed.startsWith("<")) {
                XmlPullParser parser = Xml.newPullParser();
                parser.setInput(new StringReader(trimmed));
                while (parser.next() != XmlPullParser.END_DOCUMENT) {
                    // iterate all nodes
                }
                return new ValidationResult(true, "XML OK");
            }
            return new ValidationResult(true, trimmed.length() + " chars");
        } catch (XmlPullParserException xe) {
            return new ValidationResult(false, "Ln " + xe.getLineNumber() + ", Col "
                    + xe.getColumnNumber() + ": " + xe.getMessage());
        } catch (Exception e) {
            return new ValidationResult(false, e.getMessage() == null ? "Syntax error" : e.getMessage());
        }
    }

    public static String formatCode(Language lang, String text, boolean minify) throws Exception {
        String trimmed = text == null ? "" : text.trim();
        if (trimmed.isEmpty()) return "";
        if (lang == Language.JSON || trimmed.startsWith("{") || trimmed.startsWith("[")) {
            if (trimmed.startsWith("[")) {
                JSONArray arr = new JSONArray(trimmed);
                return minify ? arr.toString() : arr.toString(2);
            } else {
                JSONObject obj = new JSONObject(trimmed);
                return minify ? obj.toString() : obj.toString(2);
            }
        }
        if (lang == Language.XML || trimmed.startsWith("<")) {
            return minify ? minifyXml(trimmed) : prettyPrintXml(trimmed);
        }
        throw new IllegalStateException("Formatting applies to JSON or XML");
    }

    private static String minifyXml(String xml) {
        return xml.replaceAll(">\\s+<", "><").trim();
    }

    private static String prettyPrintXml(String xml) throws Exception {
        XmlPullParser parser = Xml.newPullParser();
        parser.setInput(new StringReader(xml));
        StringBuilder out = new StringBuilder();
        int depth = 0;
        int event = parser.getEventType();
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                indent(out, depth);
                out.append('<').append(parser.getName());
                for (int i = 0; i < parser.getAttributeCount(); i++) {
                    out.append(' ').append(parser.getAttributeName(i))
                            .append("=\"").append(escapeXmlAttr(parser.getAttributeValue(i))).append('"');
                }
                out.append(">\n");
                depth++;
            } else if (event == XmlPullParser.TEXT) {
                String t = parser.getText();
                if (t != null && !t.trim().isEmpty()) {
                    indent(out, depth);
                    out.append(t.trim()).append('\n');
                }
            } else if (event == XmlPullParser.END_TAG) {
                depth = Math.max(0, depth - 1);
                indent(out, depth);
                out.append("</").append(parser.getName()).append(">\n");
            }
            event = parser.next();
        }
        return out.toString().trim();
    }

    private static void indent(StringBuilder sb, int depth) {
        for (int i = 0; i < depth; i++) sb.append("  ");
    }

    private static String escapeXmlAttr(String val) {
        if (val == null) return "";
        return val.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;");
    }

    public static String applyTransform(String input, TransformType type) throws Exception {
        String text = input == null ? "" : input;
        switch (type) {
            case SORT_ASC:
            case SORT_DESC: {
                List<String> lines = new ArrayList<>(Arrays.asList(text.split("\n", -1)));
                Collections.sort(lines, String.CASE_INSENSITIVE_ORDER);
                if (type == TransformType.SORT_DESC) Collections.reverse(lines);
                return joinLines(lines);
            }
            case DEDUPE_LINES: {
                Set<String> seen = new LinkedHashSet<>(Arrays.asList(text.split("\n", -1)));
                return joinLines(new ArrayList<>(seen));
            }
            case TRIM_TRAILING: {
                String[] lines = text.split("\n", -1);
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < lines.length; i++) {
                    sb.append(lines[i].replaceFirst("\\s+$", ""));
                    if (i < lines.length - 1) sb.append('\n');
                }
                return sb.toString();
            }
            case NUMBER_LINES: {
                String[] lines = text.split("\n", -1);
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < lines.length; i++) {
                    sb.append(i + 1).append(". ").append(lines[i]);
                    if (i < lines.length - 1) sb.append('\n');
                }
                return sb.toString();
            }
            case UPPERCASE:
                return text.toUpperCase(Locale.getDefault());
            case LOWERCASE:
                return text.toLowerCase(Locale.getDefault());
            case TITLE_CASE: {
                StringBuilder sb = new StringBuilder(text.length());
                boolean capNext = true;
                for (int i = 0; i < text.length(); i++) {
                    char c = text.charAt(i);
                    if (Character.isWhitespace(c)) {
                        capNext = true;
                        sb.append(c);
                    } else if (capNext) {
                        sb.append(Character.toTitleCase(c));
                        capNext = false;
                    } else {
                        sb.append(Character.toLowerCase(c));
                    }
                }
                return sb.toString();
            }
            case BASE64_ENCODE:
                return Base64.encodeToString(text.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
            case BASE64_DECODE:
                return new String(Base64.decode(text.trim(), Base64.DEFAULT), StandardCharsets.UTF_8);
            case URL_ENCODE:
                return URLEncoder.encode(text, "UTF-8");
            case URL_DECODE:
                return URLDecoder.decode(text, "UTF-8");
            default:
                return text;
        }
    }

    /** Lightweight native Markdown -> Spanned preview renderer for FOLDA editorial surface. */
    public static Spanned renderMarkdownPreview(
            String markdown, int headingColor, int mutedColor, int codeBgColor, int accentColor) {
        SpannableStringBuilder out = new SpannableStringBuilder();
        String src = markdown == null ? "" : markdown.replace("\r\n", "\n");
        String[] lines = src.split("\n", -1);
        boolean inCodeFence = false;

        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String trimmed = line.trim();
            if (trimmed.startsWith("```")) {
                inCodeFence = !inCodeFence;
                continue;
            }
            int lineStart = out.length();
            if (inCodeFence) {
                out.append("  ").append(line);
                out.setSpan(new TypefaceSpan("monospace"), lineStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new BackgroundColorSpan(codeBgColor), lineStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (trimmed.equals("---") || trimmed.equals("***")) {
                out.append("────────────────────────");
                out.setSpan(new ForegroundColorSpan(mutedColor), lineStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (trimmed.startsWith("### ")) {
                appendInlineMarkdown(out, trimmed.substring(4), codeBgColor, accentColor);
                out.setSpan(new RelativeSizeSpan(1.15f), lineStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new StyleSpan(Typeface.BOLD), lineStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new ForegroundColorSpan(headingColor), lineStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (trimmed.startsWith("## ")) {
                appendInlineMarkdown(out, trimmed.substring(3), codeBgColor, accentColor);
                out.setSpan(new RelativeSizeSpan(1.30f), lineStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new StyleSpan(Typeface.BOLD), lineStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new ForegroundColorSpan(headingColor), lineStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (trimmed.startsWith("# ")) {
                appendInlineMarkdown(out, trimmed.substring(2), codeBgColor, accentColor);
                out.setSpan(new RelativeSizeSpan(1.50f), lineStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new StyleSpan(Typeface.BOLD), lineStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new ForegroundColorSpan(headingColor), lineStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (trimmed.startsWith("> ")) {
                appendInlineMarkdown(out, trimmed.substring(2), codeBgColor, accentColor);
                out.setSpan(new LeadingMarginSpan.Standard(28), lineStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new ForegroundColorSpan(mutedColor), lineStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new StyleSpan(Typeface.ITALIC), lineStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (trimmed.startsWith("- ") || trimmed.startsWith("* ")) {
                out.append("  •  ");
                appendInlineMarkdown(out, trimmed.substring(2), codeBgColor, accentColor);
            } else {
                appendInlineMarkdown(out, line, codeBgColor, accentColor);
            }
            if (i < lines.length - 1) out.append('\n');
        }
        return out;
    }

    private static void appendInlineMarkdown(
            SpannableStringBuilder out, String text, int codeBgColor, int accentColor) {
        int idx = 0;
        int len = text.length();
        while (idx < len) {
            if (text.startsWith("**", idx)) {
                int end = text.indexOf("**", idx + 2);
                if (end > idx + 2) {
                    int s = out.length();
                    out.append(text, idx + 2, end);
                    out.setSpan(new StyleSpan(Typeface.BOLD), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    idx = end + 2;
                    continue;
                }
            }
            if (text.charAt(idx) == '`') {
                int end = text.indexOf('`', idx + 1);
                if (end > idx + 1) {
                    int s = out.length();
                    out.append(' ').append(text, idx + 1, end).append(' ');
                    out.setSpan(new TypefaceSpan("monospace"), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    out.setSpan(new BackgroundColorSpan(codeBgColor), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    idx = end + 1;
                    continue;
                }
            }
            if (text.charAt(idx) == '[') {
                int mid = text.indexOf("](", idx + 1);
                int close = mid > 0 ? text.indexOf(')', mid + 2) : -1;
                if (mid > idx + 1 && close > mid + 2) {
                    int s = out.length();
                    out.append(text, idx + 1, mid);
                    out.setSpan(new ForegroundColorSpan(accentColor), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    idx = close + 1;
                    continue;
                }
            }
            out.append(text.charAt(idx++));
        }
    }

    private static String joinLines(List<String> lines) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            sb.append(lines.get(i));
            if (i < lines.size() - 1) sb.append('\n');
        }
        return sb.toString();
    }
}
