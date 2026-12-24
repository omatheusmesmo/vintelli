package dev.omatheusmesmo.vintelli.tui.editor;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.UnaryOperator;

import dev.omatheusmesmo.vintelli.api.ShellEditorPalette;
import dev.tamboui.style.AnsiColor;
import dev.tamboui.style.Color;
import dev.tamboui.style.ColorConverter;
import dev.tamboui.style.Style;
import dev.tamboui.text.Line;
import dev.tamboui.text.Span;
import dev.tamboui.widgets.syntax.SyntaxHighlighter;
import dev.tamboui.widgets.syntax.SyntaxTheme;
import dev.tamboui.widgets.syntax.TokenType;

/**
 * Incrementally cached Java syntax highlighter for the built-in editor. It
 * implements TamboUI's {@link SyntaxHighlighter} hook and provides:
 *
 * <ul>
 *   <li>a per-line token cache that reuses unchanged rows and realigns the
 *   common prefix and suffix when rows are inserted or removed;</li>
 *   <li>per-line end-of-line lexical state, so block comments, doc comments
 *   and text blocks survive across lines and edits re-tokenize forward from
 *   the edited line until the end state matches the cached one;</li>
 *   <li>diagnostic background tint with a severity-colored underline, and
 *   keyboard selection tint, driven from state kept outside
 *   {@code TextAreaState}.</li>
 *   <li>a matched brace tint on the bracket next to the caret and its partner,
 *   paired by {@link BraceMatcher} over the code brackets this scanner
 *   records.</li>
 * </ul>
 *
 * <p>The {@link Diagnostic} map is keyed by logical document row. The editor
 * document owns diagnostic row remapping when edits insert or remove lines.
 *
 * <p>The tokenizer is a hand-rolled scanner with no regex and no reflection.
 * It covers the Java constructs the editor needs (comments, doc comments with
 * their Javadoc and HTML tags, text blocks, strings, chars, numbers, keywords,
 * constants, capitalized types, call detection before a left parenthesis,
 * annotations, operators, punctuation). Generics stay un-styled like in the
 * built-in grammar.
 *
 * <p>A doc comment is a block comment that opens with two stars. Its prose
 * stays a comment, while its Javadoc tags (an at sign or a brace that opens a
 * word) and its HTML tags (an angle bracket) are highlighted. The detection is
 * positional and keeps no state beyond the opener, so a tag is never read for
 * its meaning.
 *
 * <p>This state is scoped to one editor document. Call {@link #reset()} when
 * the document is replaced; each tab retains its own highlighter instance.
 */
final class EditorSyntaxHighlighter implements SyntaxHighlighter {

    private static final Set<String> KEYWORDS = Set.of(
        "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class",
        "continue", "default", "do", "double", "else", "enum", "extends", "final", "finally",
        "float", "for", "if", "implements", "import", "instanceof", "int", "interface", "long",
        "native", "new", "package", "permits", "private", "protected", "public", "record",
        "return", "sealed", "short", "static", "strictfp", "super", "switch", "synchronized",
        "this", "throw", "throws", "transient", "try", "var", "void", "volatile", "while",
        "yield");

    private static final Set<String> CONSTANTS = Set.of("true", "false", "null");

    private static final String OPERATOR_CHARS = "+-*/%=<>!&|^~?:";

    private static final String PUNCTUATION_CHARS = "(){}[];,.";

    private static final String BRACKET_CHARS = "()[]{}";

    private enum LexState {
        NORMAL,
        BLOCK_COMMENT,
        DOC_COMMENT,
        TEXT_BLOCK
    }

    /**
     * A diagnostic attached to one logical document row.
     */
    public record Diagnostic(int row, Severity severity) {
    }

    /**
     * The columns of one logical row that carry a deprecated symbol, with the
     * end column exclusive. A row of a multi-line range gets one entry for each
     * row it covers.
     */
    record DeprecatedRange(int row, int startColumn, int endColumn) {
    }

    /**
     * Diagnostic severity with the background tint the editor paints and the
     * underline color drawn on the same row. The underline uses a brighter or
     * contrasting shade than the tint so it stays visible against it.
     */
    public enum Severity {
        ERROR(Color.ansi(AnsiColor.RED), Color.ansi(AnsiColor.BRIGHT_RED)),
        WARNING(Color.ansi(AnsiColor.YELLOW), Color.ansi(AnsiColor.BRIGHT_YELLOW)),
        INFO(Color.ansi(AnsiColor.BLUE), Color.ansi(AnsiColor.CYAN));

        private final Color background;
        private final Color underline;

        Severity(Color background, Color underline) {
            this.background = background;
            this.underline = underline;
        }
    }

    private record Tokenization(List<Span> spans, LexState endState, BitSet codeBrackets) {
    }

    private static final class CachedLine {
        private final String text;
        private final LexState startState;
        private final LexState endState;
        private final List<Span> tokens;
        private final BitSet codeBrackets;
        private final Line plainLine;
        private Line tintedLine;
        private int tintStamp = -1;

        private CachedLine(String text, LexState startState, LexState endState, Tokenization tokenization) {
            this.text = text;
            this.startState = startState;
            this.endState = endState;
            this.tokens = tokenization.spans();
            this.codeBrackets = tokenization.codeBrackets();
            this.plainLine = Line.from(tokenization.spans());
            this.tintedLine = this.plainLine;
        }
    }

    private Style previousBase;
    private SyntaxTheme previousTheme;
    private ShellEditorPalette editorPalette;
    private SyntaxTheme editorTheme;
    private String previousCode;
    private List<Line> previousLines;

    private final List<CachedLine> cache = new ArrayList<>();

    private final Map<Integer, Diagnostic> diagnostics = new HashMap<>();

    private final Map<Integer, List<DeprecatedRange>> deprecatedRanges = new HashMap<>();

    private Style deprecatedStyle = Style.EMPTY.crossedOut();

    private SelectionCursor selection = SelectionCursor.collapsed(0, 0);

    private int tintGeneration;

    private int lastTokenizedLines;

    private int linesBuilt;

    private Style matchedBraceStyle = Style.EMPTY;

    private int caretRow = -1;

    private int caretColumn = -1;

    private BraceMatcher.BracePair braces;

    private String bracesCode;

    private int bracesRow = -1;

    private int bracesColumn = -1;

    void editorPalette(ShellEditorPalette palette) {
        if (!Objects.equals(editorPalette, palette)) {
            editorPalette = palette;
            deprecatedStyle = palette == null ? Style.EMPTY.crossedOut()
                    : foreground(palette.comment()).crossedOut();
            editorTheme = palette == null ? null : SyntaxTheme.builder()
                    .token(TokenType.PLAIN, foreground(palette.text()))
                    .token(TokenType.COMMENT, foreground(palette.comment()))
                    .token(TokenType.KEYWORD, foreground(palette.keyword()))
                    .token(TokenType.TYPE, foreground(palette.text()))
                    .token(TokenType.STRING, foreground(palette.string()))
                    .token(TokenType.NUMBER, foreground(palette.number()))
                    .token(TokenType.CONSTANT, foreground(palette.constant()))
                    .token(TokenType.FUNCTION, foreground(palette.text()))
                    .token(TokenType.ANNOTATION, foreground(palette.keyword()))
                    .token(TokenType.TAG, foreground(palette.keyword()))
                    .token(TokenType.OPERATOR, foreground(palette.text()))
                    .token(TokenType.PUNCTUATION, foreground(palette.text()))
                    .build();
        }
    }

    private static Style foreground(String color) {
        return Style.EMPTY.fg(ColorConverter.INSTANCE.convert(color).orElseThrow(
                () -> new IllegalStateException("editor palette value '" + color + "' is not a color")));
    }

    @Override
    public List<Line> highlight(String code, String language, Style base, SyntaxTheme theme) {
        if (!"java".equalsIgnoreCase(language)) {
            return plainLines(code);
        }
        linesBuilt = 0;
        SyntaxTheme activeTheme = editorTheme == null ? theme : editorTheme;
        if (!base.equals(previousBase) || activeTheme != previousTheme) {
            cache.clear();
            previousCode = null;
            previousBase = base;
            previousTheme = activeTheme;
        }
        if (code.equals(previousCode)) {
            lastTokenizedLines = 0;
            if (caretRow != bracesRow || caretColumn != bracesColumn) {
                updateBraces(code, cachedTexts());
            }
            return previousLines;
        }
        String normalized = code.endsWith("\n") ? code.substring(0, code.length() - 1) : code;
        String[] lines = normalized.isEmpty() ? new String[] {""} : normalized.split("\n", -1);
        realign(cache, lines);
        LexState state = LexState.NORMAL;
        int tokenized = 0;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            CachedLine cached = cache.get(i);
            if (cached != null && cached.startState == state && cached.text.equals(line)) {
                state = cached.endState;
            } else {
                Tokenization tokenization = tokenize(line, state, base, activeTheme);
                cached = new CachedLine(line, state, tokenization.endState(), tokenization);
                cache.set(i, cached);
                state = tokenization.endState();
                tokenized++;
            }
        }
        lastTokenizedLines = tokenized;
        previousCode = code;
        previousLines = new RowLines(List.copyOf(cache));
        updateBraces(code, cachedTexts());
        return previousLines;
    }

    private List<String> cachedTexts() {
        return new AbstractList<String>() {
            @Override
            public String get(int row) {
                return cache.get(row).text;
            }

            @Override
            public int size() {
                return cache.size();
            }
        };
    }

    /**
     * The highlighted rows of one pass. A row's {@link Line} is built when it is read, so the widget that paints
     * a viewport of about thirty rows builds thirty lines however long the document is.
     */
    private final class RowLines extends AbstractList<Line> {
        private final List<CachedLine> rows;

        private RowLines(List<CachedLine> rows) {
            this.rows = rows;
        }

        @Override
        public Line get(int row) {
            return lineFor(row, rows.get(row));
        }

        @Override
        public int size() {
            return rows.size();
        }
    }

    Line lineAt(int row) {
        return previousLines != null && row >= 0 && row < previousLines.size() ? previousLines.get(row) : null;
    }

    private static List<Line> plainLines(String code) {
        String normalized = code.endsWith("\n") ? code.substring(0, code.length() - 1) : code;
        String[] lines = normalized.isEmpty() ? new String[] { "" } : normalized.split("\n", -1);
        return Arrays.stream(lines).map(Line::from).toList();
    }

    /**
     * Maps the cached rows whose text still appears in the document onto their
     * new positions, leaving {@code null} only for the changed middle block so
     * the tokenization loop rebuilds just that block. It runs only when the
     * row count changed: a same-size pass keeps the cache in place because the
     * loop already compares every row text, so re-tokenization there stays
     * limited to the edited rows plus any rows whose start state changes.
     * Rows in the common prefix keep their indices; rows in the common suffix
     * keep their offset from the end. Suffix rows whose start state no longer
     * matches are re-tokenized by the loop until the end state converges.
     */
    private static void realign(List<CachedLine> cache, String[] lines) {
        int previousSize = cache.size();
        int newSize = lines.length;
        if (previousSize == newSize) {
            return;
        }
        int common = Math.min(previousSize, newSize);
        int prefix = 0;
        while (prefix < common && cache.get(prefix) != null && cache.get(prefix).text.equals(lines[prefix])) {
            prefix++;
        }
        int suffix = 0;
        int limit = common - prefix;
        while (suffix < limit && cache.get(previousSize - 1 - suffix) != null
            && cache.get(previousSize - 1 - suffix).text.equals(lines[newSize - 1 - suffix])) {
            suffix++;
        }
        List<CachedLine> shifted = new ArrayList<>(newSize);
        for (int i = 0; i < newSize; i++) {
            shifted.add(null);
        }
        for (int i = 0; i < prefix; i++) {
            shifted.set(i, cache.get(i));
        }
        for (int i = 0; i < suffix; i++) {
            shifted.set(newSize - 1 - i, cache.get(previousSize - 1 - i));
        }
        cache.clear();
        cache.addAll(shifted);
    }

    private Line lineFor(int row, CachedLine cached) {
        linesBuilt++;
        boolean selectionRow = selection != null && !selection.isEmpty()
            && row >= selection.startRow() && row <= selection.endRow();
        boolean hasDiagnostic = diagnostics.containsKey(row);
        boolean hasDeprecated = deprecatedRanges.containsKey(row);
        boolean hasBrace = braces != null && (row == braces.row() || row == braces.matchRow());
        if (selectionRow || hasDiagnostic || hasDeprecated || hasBrace) {
            if (cached.tintStamp != tintGeneration) {
                cached.tintedLine = tint(row, cached.tokens);
                cached.tintStamp = tintGeneration;
            }
            return cached.tintedLine;
        }
        return cached.plainLine;
    }

    private Line tint(int row, List<Span> tokens) {
        List<Span> styled = tokens;
        if (selection != null && !selection.isEmpty()
            && row >= selection.startRow() && row <= selection.endRow()) {
            int from = row == selection.startRow() ? selection.startCol() : 0;
            int to = row == selection.endRow() ? selection.endCol() : Integer.MAX_VALUE;
            if (to > from) {
                styled = styleRange(styled, from, to, Style::reversed);
            }
        }
        Diagnostic diagnostic = diagnostics.get(row);
        if (diagnostic != null) {
            styled = tintBackground(
                    styled,
                    diagnostic.severity().background,
                    diagnostic.severity().underline);
        }
        for (DeprecatedRange range : deprecatedRanges.getOrDefault(row, List.of())) {
            if (range.endColumn() > range.startColumn()) {
                styled = styleRange(styled, range.startColumn(), range.endColumn(), style -> style.patch(deprecatedStyle));
            }
        }
        if (braces != null) {
            for (int column : braces.columnsOn(row)) {
                styled = styleRange(styled, column, column + 1, style -> style.patch(matchedBraceStyle));
            }
        }
        return Line.from(styled);
    }

    static List<Span> styleRange(List<Span> spans, int rangeStart, int rangeEnd, UnaryOperator<Style> change) {
        List<Span> out = new ArrayList<>();
        int cursor = 0;
        for (Span span : spans) {
            String content = span.content();
            int spanEnd = cursor + content.length();
            Style style = span.style();
            if (spanEnd <= rangeStart || cursor >= rangeEnd) {
                out.add(span);
                cursor = spanEnd;
                continue;
            }
            int selectedFrom = Math.max(cursor, rangeStart);
            int selectedTo = Math.min(spanEnd, rangeEnd);
            if (selectedFrom > cursor) {
                out.add(Span.styled(content.substring(0, selectedFrom - cursor), style));
            }
            out.add(Span.styled(content.substring(selectedFrom - cursor, selectedTo - cursor), change.apply(style)));
            if (selectedTo < spanEnd) {
                out.add(Span.styled(content.substring(selectedTo - cursor), style));
            }
            cursor = spanEnd;
        }
        return out;
    }

    private static List<Span> tintBackground(List<Span> spans, Color background, Color underline) {
        List<Span> out = new ArrayList<>(spans.size());
        for (Span span : spans) {
            Style style = span.style()
                    .bg(background)
                    .underlined()
                    .underlineColor(underline);
            out.add(Span.styled(span.content(), style));
        }
        return out;
    }

    private Tokenization tokenize(String line, LexState startState, Style base, SyntaxTheme theme) {
        List<Span> spans = new ArrayList<>();
        BitSet codeBrackets = new BitSet();
        LexState state = startState;
        int i = 0;
        while (i < line.length()) {
            if (state == LexState.BLOCK_COMMENT || state == LexState.DOC_COMMENT) {
                boolean docComment = state == LexState.DOC_COMMENT;
                int close = line.indexOf("*/", i);
                int end = close < 0 ? line.length() : close + 2;
                if (docComment) {
                    emitDocComment(spans, line, i, end, base, theme);
                } else {
                    emitToken(spans, line.substring(i, end), TokenType.COMMENT, base, theme);
                }
                i = end;
                if (close >= 0) {
                    state = LexState.NORMAL;
                }
                continue;
            }
            if (state == LexState.TEXT_BLOCK) {
                int close = line.indexOf("\"\"\"", i);
                if (close < 0) {
                    emitToken(spans, line.substring(i), TokenType.STRING, base, theme);
                    i = line.length();
                } else {
                    emitToken(spans, line.substring(i, close + 3), TokenType.STRING, base, theme);
                    i = close + 3;
                    state = LexState.NORMAL;
                }
                continue;
            }
            char c = line.charAt(i);
            if (c == '/' && i + 1 < line.length() && line.charAt(i + 1) == '/') {
                emitToken(spans, line.substring(i), TokenType.COMMENT, base, theme);
                i = line.length();
                continue;
            }
            if (c == '/' && i + 1 < line.length() && line.charAt(i + 1) == '*') {
                boolean docComment = isDocCommentStart(line, i);
                int close = line.indexOf("*/", i + 2);
                int end = close < 0 ? line.length() : close + 2;
                if (docComment) {
                    emitToken(spans, line.substring(i, i + 3), TokenType.COMMENT, base, theme);
                    emitDocComment(spans, line, i + 3, end, base, theme);
                } else {
                    emitToken(spans, line.substring(i, end), TokenType.COMMENT, base, theme);
                }
                i = end;
                if (close < 0) {
                    state = docComment ? LexState.DOC_COMMENT : LexState.BLOCK_COMMENT;
                }
                continue;
            }
            if (c == '"' && line.startsWith("\"\"\"", i)) {
                int close = line.indexOf("\"\"\"", i + 3);
                if (close < 0) {
                    emitToken(spans, line.substring(i), TokenType.STRING, base, theme);
                    i = line.length();
                    state = LexState.TEXT_BLOCK;
                } else {
                    emitToken(spans, line.substring(i, close + 3), TokenType.STRING, base, theme);
                    i = close + 3;
                }
                continue;
            }
            if (c == '"') {
                int end = scanQuoted(line, i + 1, '"');
                emitToken(spans, line.substring(i, end), TokenType.STRING, base, theme);
                i = end;
                continue;
            }
            if (c == '\'') {
                int end = scanQuoted(line, i + 1, '\'');
                emitToken(spans, line.substring(i, end), TokenType.STRING, base, theme);
                i = end;
                continue;
            }
            if (Character.isDigit(c)) {
                int j = i + 1;
                while (j < line.length() && (Character.isLetterOrDigit(line.charAt(j))
                    || line.charAt(j) == '.' || line.charAt(j) == '_')) {
                    j++;
                }
                emitToken(spans, line.substring(i, j), TokenType.NUMBER, base, theme);
                i = j;
                continue;
            }
            if (c == '@') {
                int j = i + 1;
                while (j < line.length() && Character.isLetterOrDigit(line.charAt(j))) {
                    j++;
                }
                emitToken(spans, line.substring(i, Math.min(j, line.length())), TokenType.ANNOTATION, base, theme);
                i = Math.min(j, line.length());
                continue;
            }
            if (Character.isLetter(c) || c == '_' || c == '$') {
                int j = i + 1;
                while (j < line.length() && (Character.isLetterOrDigit(line.charAt(j))
                    || line.charAt(j) == '_' || line.charAt(j) == '$')) {
                    j++;
                }
                String word = line.substring(i, j);
                emitToken(spans, word, wordTokenType(word, line, j), base, theme);
                i = j;
                continue;
            }
            if (c == ' ' || c == '\t' || c == '\f' || c == '\r') {
                int j = i + 1;
                while (j < line.length() && (line.charAt(j) == ' ' || line.charAt(j) == '\t')) {
                    j++;
                }
                emitToken(spans, line.substring(i, j), TokenType.PLAIN, base, theme);
                i = j;
                continue;
            }
            if (OPERATOR_CHARS.indexOf(c) >= 0) {
                int j = i + 1;
                while (j < line.length() && OPERATOR_CHARS.indexOf(line.charAt(j)) >= 0) {
                    j++;
                }
                emitToken(spans, line.substring(i, j), TokenType.OPERATOR, base, theme);
                i = j;
                continue;
            }
            if (PUNCTUATION_CHARS.indexOf(c) >= 0) {
                if (BRACKET_CHARS.indexOf(c) >= 0) {
                    codeBrackets.set(i);
                }
                emitToken(spans, line.substring(i, i + 1), TokenType.PUNCTUATION, base, theme);
                i++;
                continue;
            }
            emitToken(spans, line.substring(i, i + 1), TokenType.PLAIN, base, theme);
            i++;
        }
        return new Tokenization(spans, state, codeBrackets);
    }

    private static int scanQuoted(String line, int from, char quote) {
        int j = from;
        while (j < line.length()) {
            char c = line.charAt(j);
            if (c == '\\' && j + 1 < line.length()) {
                j += 2;
                continue;
            }
            j++;
            if (c == quote) {
                break;
            }
        }
        return Math.min(j, line.length());
    }

    private static TokenType wordTokenType(String word, String line, int end) {
        if (KEYWORDS.contains(word)) {
            return TokenType.KEYWORD;
        }
        if (CONSTANTS.contains(word)) {
            return TokenType.CONSTANT;
        }
        if (isCall(line, end)) {
            return TokenType.FUNCTION;
        }
        if (Character.isUpperCase(word.charAt(0))) {
            return TokenType.TYPE;
        }
        return TokenType.PLAIN;
    }

    /**
     * Whether the block comment opening at {@code from} is a Javadoc one. The
     * opener is a slash followed by two stars; when the closing sequence
     * follows the two stars at once the comment is empty and stays a regular
     * block comment.
     *
     * @param line the line holding the opener
     * @param from the index of the opening slash
     * @return true when the comment is a Javadoc one
     */
    private static boolean isDocCommentStart(String line, int from) {
        return from + 2 < line.length()
            && line.charAt(from + 2) == '*'
            && !(from + 3 < line.length() && line.charAt(from + 3) == '/');
    }

    /**
     * Emits the body of a Javadoc comment from {@code from} up to the
     * exclusive {@code to}, marking block tags, inline tags and HTML tags as
     * annotations and their own token type and leaving everything else a
     * comment. A block tag is an at sign that opens the region or follows
     * whitespace and is followed by a word, so an email address or a lone at
     * sign never starts a tag. An inline tag is a brace, an at sign and a
     * word; it runs up to the closing brace when one follows on the same line,
     * otherwise only the name is marked, so an unfinished inline tag never
     * breaks the scan. An HTML tag is an angle bracket followed by an element
     * name or its closing slash and a closing angle bracket in the same body,
     * so a comparison sign stays flow text.
     *
     * @param out the span sink
     * @param line the line holding the comment body
     * @param from the first index of the body
     * @param to the exclusive end of the body
     * @param base the base style handed to the theme
     * @param theme the active theme
     */
    private static void emitDocComment(List<Span> out, String line, int from, int to,
            Style base, SyntaxTheme theme) {
        int flowFrom = from;
        int i = from;
        while (i < to) {
            char c = line.charAt(i);
            if (c == '{' && isInlineTagStart(line, i, to)) {
                emitToken(out, line.substring(flowFrom, i), TokenType.COMMENT, base, theme);
                int j = i + 2;
                while (j < to && Character.isLetterOrDigit(line.charAt(j))) {
                    j++;
                }
                int close = line.indexOf('}', j);
                int end = close >= 0 && close < to ? close + 1 : j;
                emitToken(out, line.substring(i, end), TokenType.ANNOTATION, base, theme);
                flowFrom = end;
                i = end;
                continue;
            }
            if (c == '<' && isHtmlTagStart(line, i, to)) {
                emitToken(out, line.substring(flowFrom, i), TokenType.COMMENT, base, theme);
                int end = line.indexOf('>', i + 1) + 1;
                emitToken(out, line.substring(i, end), TokenType.TAG, base, theme);
                flowFrom = end;
                i = end;
                continue;
            }
            if (c == '@' && isBlockTagStart(line, i, from, to)) {
                emitToken(out, line.substring(flowFrom, i), TokenType.COMMENT, base, theme);
                int j = i + 2;
                while (j < to && Character.isLetterOrDigit(line.charAt(j))) {
                    j++;
                }
                emitToken(out, line.substring(i, j), TokenType.ANNOTATION, base, theme);
                flowFrom = j;
                i = j;
                continue;
            }
            i++;
        }
        emitToken(out, line.substring(flowFrom, to), TokenType.COMMENT, base, theme);
    }

    /**
     * Whether the brace at {@code at} opens a Javadoc inline tag: it is
     * followed by an at sign and a letter, so a lone brace or one followed by
     * anything else stays flow text and a brace without a name cannot break
     * the word scan.
     *
     * @param line the line holding the comment body
     * @param at the index of the brace
     * @param to the exclusive end of the body
     * @return true when the brace opens an inline tag
     */
    private static boolean isInlineTagStart(String line, int at, int to) {
        return at + 2 < to
            && line.charAt(at + 1) == '@'
            && Character.isLetter(line.charAt(at + 2));
    }

    /**
     * Whether the angle bracket at {@code at} opens an HTML tag: a letter or a
     * slash followed by a letter comes next and a closing angle bracket
     * follows within the scanned body, so a comparison sign stays flow text
     * and an unfinished tag cannot break the line scan.
     *
     * @param line the line holding the comment body
     * @param at the index of the opening angle bracket
     * @param to the exclusive end of the body
     * @return true when the angle bracket opens an HTML tag
     */
    private static boolean isHtmlTagStart(String line, int at, int to) {
        if (at + 1 >= to) {
            return false;
        }
        char next = line.charAt(at + 1);
        boolean opensElement = Character.isLetter(next)
            || (next == '/' && at + 2 < to && Character.isLetter(line.charAt(at + 2)));
        if (!opensElement) {
            return false;
        }
        int close = line.indexOf('>', at + 1);
        return close >= 0 && close < to;
    }

    /**
     * Whether the at sign at {@code at} opens a Javadoc block tag: it starts
     * the scanned body or follows a blank, and a letter follows it so that a
     * bare at sign or an email address stays flow text.
     *
     * @param line the line holding the comment body
     * @param at the index of the at sign
     * @param from the first index of the body
     * @param to the exclusive end of the body
     * @return true when the at sign opens a tag
     */
    private static boolean isBlockTagStart(String line, int at, int from, int to) {
        if (at + 1 >= to || !Character.isLetter(line.charAt(at + 1))) {
            return false;
        }
        return at == from || line.charAt(at - 1) == ' ' || line.charAt(at - 1) == '\t';
    }

    private static boolean isCall(String line, int from) {
        int j = from;
        while (j < line.length() && (line.charAt(j) == ' ' || line.charAt(j) == '\t')) {
            j++;
        }
        return j < line.length() && line.charAt(j) == '(';
    }

    private static void emitToken(List<Span> out, String content, TokenType type, Style base, SyntaxTheme theme) {
        if (content.isEmpty()) {
            return;
        }
        Style style = theme.style(type, base);
        if (!out.isEmpty()) {
            Span previous = out.get(out.size() - 1);
            if (previous.style().equals(style)) {
                out.set(out.size() - 1, Span.styled(previous.content() + content, style));
                return;
            }
        }
        out.add(Span.styled(content, style));
    }

    /**
     * Replaces the diagnostics painted over the document.
     *
     * <p>The rows are not re-keyed when lines are inserted or removed; keeping
     * them aligned with the logical document rows is the caller's job (see the
     * class Javadoc for the editor adapter of #31).
     *
     * @param diagnostics one diagnostic per logical row; rows without a
     *        diagnostic keep their plain token styles
     */
    public void setDiagnostics(List<Diagnostic> diagnostics) {
        this.diagnostics.clear();
        for (Diagnostic diagnostic : diagnostics) {
            this.diagnostics.put(diagnostic.row(), diagnostic);
        }
        tintGeneration++;
    }

    /**
     * Replaces the deprecated symbol ranges struck through over the document,
     * in the muted color of the editor palette. The ranges compose with the
     * selection and the diagnostic tint of their row.
     *
     * @param ranges the deprecated columns, grouped by logical row
     */
    void setDeprecated(List<DeprecatedRange> ranges) {
        deprecatedRanges.clear();
        for (DeprecatedRange range : ranges) {
            deprecatedRanges.computeIfAbsent(range.row(), ignored -> new ArrayList<>()).add(range);
        }
        tintGeneration++;
    }

    /**
     * Replaces the keyboard selection range. The selection anchor is kept in
     * this object instead of {@code TextAreaState}, which has no selection
     * concept; the editor owns the anchor and extends it from the cursor while
     * a selection modifier is held.
     *
     * @param selection the new selection, or a collapsed cursor to clear it
     */
    public void setSelection(SelectionCursor selection) {
        this.selection = selection;
        tintGeneration++;
    }

    /**
     * Sets the color and emphasis of the matched brace cells, which come from the editor theme.
     *
     * @param style the matched brace style, applied on top of the token style
     */
    void setMatchedBraceStyle(Style style) {
        if (!Objects.equals(matchedBraceStyle, style)) {
            matchedBraceStyle = style;
            tintGeneration++;
        }
    }

    /**
     * Sets the caret the matched brace tint follows. The row and column are in the
     * coordinates of the text handed to {@link #highlight}, so a folded view passes its own caret.
     *
     * @param row the caret row, or a negative value when there is no caret
     * @param column the caret character column
     */
    void setCaret(int row, int column) {
        if (caretRow != row || caretColumn != column) {
            caretRow = row;
            caretColumn = column;
            tintGeneration++;
        }
    }

    private void updateBraces(String code, List<String> lines) {
        if (Objects.equals(code, bracesCode) && caretRow == bracesRow && caretColumn == bracesColumn) {
            return;
        }
        bracesCode = code;
        bracesRow = caretRow;
        bracesColumn = caretColumn;
        BraceMatcher.BracePair found = BraceMatcher.find(lines, this::isCodeBracket, caretRow, caretColumn)
                .orElse(null);
        if (!Objects.equals(found, braces)) {
            braces = found;
            tintGeneration++;
        }
    }

    /** Whether a block or Javadoc comment is still open at the end of a row of the last pass. */
    boolean endsInComment(int row) {
        if (row < 0 || row >= cache.size() || cache.get(row) == null) {
            return false;
        }
        LexState end = cache.get(row).endState;
        return end == LexState.BLOCK_COMMENT || end == LexState.DOC_COMMENT;
    }

    boolean isCodeBracket(int row, int column) {
        if (row < 0 || row >= cache.size() || column < 0) {
            return false;
        }
        CachedLine cached = cache.get(row);
        return cached != null && cached.codeBrackets.get(column);
    }

    /**
     * Number of lines re-tokenized by the last {@link #highlight} call; the
     * keystroke path should return a small count against a warm cache.
     *
     * @return the dirty line count of the last pass
     */
    public int lastTokenizedLines() {
        return lastTokenizedLines;
    }

    /**
     * Number of rows built since the last {@link #highlight} call; a viewport read builds only the rows it paints.
     *
     * @return the rows built since the last highlight call
     */
    int linesBuilt() {
        return linesBuilt;
    }

    /**
     * Drops all cached lines, for example after opening a different document.
     */
    public void reset() {
        previousCode = null;
        previousBase = null;
        previousTheme = null;
        cache.clear();
        diagnostics.clear();
        deprecatedRanges.clear();
        selection = SelectionCursor.collapsed(0, 0);
        caretRow = -1;
        caretColumn = -1;
        braces = null;
        bracesCode = null;
        tintGeneration++;
    }
}
