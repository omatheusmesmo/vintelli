package dev.omatheusmesmo.vintelli.tui.editor;

import dev.omatheusmesmo.vintelli.api.capability.FoldingCapability.FoldRange;
import dev.tamboui.style.Style;
import dev.tamboui.widgets.syntax.SyntaxTheme;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Finds the foldable regions of a document, one per start row. Brace blocks, comments and imports come from the
 * text, read with the lexical scanner of the highlighter, so folding works without a language server; the ranges
 * of a server add the regions the text scan does not know.
 */
final class FoldScanner {

    private static final Pattern IMPORT = Pattern.compile("import\\s+(static\\s+)?[\\w.*]+\\s*;.*");
    private static final Set<String> BRACE_LANGUAGES = Set.of("java", "kt", "kts", "js", "jsx", "ts", "tsx", "c",
            "h", "cpp", "hpp", "cs", "go", "rs", "json", "css", "tcss", "scala", "groovy", "gradle", "swift", "php");
    private static final int SUMMARY_LIMIT = 60;

    private final EditorSyntaxHighlighter lexer = new EditorSyntaxHighlighter();
    private final SyntaxTheme theme = SyntaxTheme.builder().build();

    NavigableMap<Integer, FoldRegion> scan(String text, String language, List<FoldRange> server) {
        String[] lines = text.split("\n", -1);
        NavigableMap<Integer, FoldRegion> regions = new TreeMap<>();
        if (BRACE_LANGUAGES.contains(language)) {
            lexer.highlight(text, "java", Style.EMPTY, theme);
            braces(lines, regions);
            comments(lines, regions);
            imports(lines).ifPresent(region -> regions.put(region.start(), region));
        }
        server.forEach(range -> add(lines, regions, range));
        return regions;
    }

    private void braces(String[] lines, NavigableMap<Integer, FoldRegion> regions) {
        Deque<int[]> open = new ArrayDeque<>();
        NavigableMap<Integer, FoldRegion> blocks = new TreeMap<>();
        for (int row = 0; row < lines.length; row++) {
            String line = lines[row];
            for (int column = 0; column < line.length(); column++) {
                char symbol = line.charAt(column);
                if (symbol != '{' && symbol != '}' || !lexer.isCodeBracket(row, column)) {
                    continue;
                }
                if (symbol == '{') {
                    open.push(new int[] { row, column });
                } else if (!open.isEmpty()) {
                    int[] start = open.pop();
                    if (row > start[0]) {
                        int tail = line.substring(column + 1).isBlank() ? line.length() : column + 1;
                        blocks.merge(start[0],
                                new FoldRegion(FoldRegion.Kind.BLOCK, start[0], row, start[1], "{...}", tail),
                                (first, second) -> first.end() >= second.end() ? first : second);
                    }
                }
            }
        }
        for (FoldRegion block : blocks.values()) {
            if (!blocks.containsKey(block.end())) {
                regions.put(block.start(), block);
            } else if (block.end() - 1 > block.start()) {
                regions.put(block.start(), new FoldRegion(block.kind(), block.start(), block.end() - 1, block.head(),
                        block.placeholder(), lines[block.end() - 1].length()));
            }
        }
    }

    private void comments(String[] lines, NavigableMap<Integer, FoldRegion> regions) {
        int blockStart = -1;
        int runStart = -1;
        for (int row = 0; row <= lines.length; row++) {
            boolean inside = blockStart >= 0;
            boolean lineComment = !inside && row < lines.length && lines[row].strip().startsWith("//");
            if (lineComment && runStart < 0) {
                runStart = row;
            } else if (!lineComment && runStart >= 0) {
                if (row - runStart > 1) {
                    regions.put(runStart, new FoldRegion(FoldRegion.Kind.COMMENT, runStart, row - 1,
                            lines[runStart].indexOf("//"), "//...", lines[row - 1].length()));
                }
                runStart = -1;
            }
            if (row == lines.length) {
                break;
            }
            if (!inside && !lineComment && lexer.endsInComment(row)) {
                blockStart = row;
            } else if (inside && !lexer.endsInComment(row)) {
                int close = lines[row].indexOf("*/");
                if (close >= 0) {
                    int head = lines[blockStart].lastIndexOf("/*");
                    int tail = lines[row].substring(close + 2).isBlank() ? lines[row].length() : close + 2;
                    regions.put(blockStart, new FoldRegion(FoldRegion.Kind.COMMENT, blockStart, row, head,
                            placeholder(lines, blockStart, row, head), tail));
                }
                blockStart = -1;
            }
        }
    }

    private static String placeholder(String[] lines, int start, int end, int head) {
        if (!lines[start].startsWith("/**", head)) {
            return "/*...*/";
        }
        for (int row = start; row <= end; row++) {
            String text = row == start ? lines[row].substring(head + 3) : lines[row].strip();
            text = text.replace("*/", "").strip();
            while (text.startsWith("*")) {
                text = text.substring(1).strip();
            }
            if (!text.isEmpty() && !text.startsWith("@")) {
                int sentence = text.indexOf(". ");
                String summary = sentence >= 0 ? text.substring(0, sentence) : text;
                if (summary.endsWith(".")) {
                    summary = summary.substring(0, summary.length() - 1);
                }
                return "/** " + summary.substring(0, Math.min(summary.length(), SUMMARY_LIMIT)) + "... */";
            }
        }
        return "/**...*/";
    }

    /** The import block: the rows from the first to the last import statement above the first declaration. */
    private static Optional<FoldRegion> imports(String[] lines) {
        int first = -1;
        int last = -1;
        boolean inComment = false;
        for (int row = 0; row < lines.length; row++) {
            String line = lines[row].strip();
            if (IMPORT.matcher(line).matches()) {
                if (first < 0) {
                    first = row;
                }
                last = row;
            } else if (inComment || line.startsWith("/*")) {
                inComment = !line.contains("*/") || line.lastIndexOf("/*") > line.lastIndexOf("*/");
            } else if (!line.isEmpty() && !line.startsWith("//") && !(first < 0 && line.startsWith("package "))) {
                break;
            }
        }
        return first < 0 ? Optional.empty()
                : Optional.of(new FoldRegion(FoldRegion.Kind.IMPORTS, first, last, 0, "import ...",
                        lines[last].length()));
    }

    private static void add(String[] lines, NavigableMap<Integer, FoldRegion> regions, FoldRange range) {
        int start = range.startLine();
        int end = range.endLine();
        if (start < 0 || end <= start || end >= lines.length || regions.containsKey(start)
                || regions.subMap(start, true, end, true).values().stream()
                        .anyMatch(known -> Math.abs(known.end() - end) <= 1)) {
            return;
        }
        String first = lines[start];
        int indent = first.length() - first.stripLeading().length();
        FoldRegion region = switch (range.kind()) {
            case COMMENT -> new FoldRegion(FoldRegion.Kind.COMMENT, start, end, indent, "/*...*/", lines[end].length());
            case IMPORTS -> new FoldRegion(FoldRegion.Kind.IMPORTS, start, end, 0, "import ...", lines[end].length());
            case REGION -> new FoldRegion(FoldRegion.Kind.BLOCK, start, end, first.length(), " ...",
                    lines[end].length());
        };
        regions.put(start, region);
    }
}
