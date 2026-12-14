package dev.omatheusmesmo.vintelli.tui.editor;

import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability.DocumentSymbol;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;

/**
 * The scope headers pinned above the viewport: the symbols whose range covers the first visible document row and
 * whose name line lies above it. A header on the top row itself is already visible and is not pinned. The result is
 * outermost first and keeps only the innermost {@code limit} headers, because the member the caret is in matters more
 * than the type around it. A header is pinned only while its line still names the symbol, so symbols computed for an
 * older text do not pin the wrong line.
 */
final class StickyScopes {

    private StickyScopes() {
    }

    static List<DocumentSymbol> pinned(List<DocumentSymbol> symbols, int topRow, int limit,
            IntFunction<String> lineAt) {
        if (limit <= 0) {
            return List.of();
        }
        List<DocumentSymbol> chain = new ArrayList<>();
        containing(symbols, topRow, chain);
        List<DocumentSymbol> headers = chain.stream()
                .filter(symbol -> symbol.selectionStartLine() < topRow)
                .filter(symbol -> namedOn(symbol, lineAt))
                .toList();
        return List.copyOf(headers.subList(Math.max(0, headers.size() - limit), headers.size()));
    }

    private static boolean namedOn(DocumentSymbol symbol, IntFunction<String> lineAt) {
        String identifier = identifier(symbol.name());
        return !identifier.isEmpty() && lineAt.apply(symbol.selectionStartLine()).contains(identifier);
    }

    private static void containing(List<DocumentSymbol> symbols, int row, List<DocumentSymbol> result) {
        for (DocumentSymbol symbol : symbols) {
            if (row >= symbol.startLine() && row <= symbol.endLine()) {
                result.add(symbol);
                containing(symbol.children(), row, result);
                return;
            }
        }
    }

    private static String identifier(String name) {
        return name.split("[(<]", 2)[0].strip();
    }
}
