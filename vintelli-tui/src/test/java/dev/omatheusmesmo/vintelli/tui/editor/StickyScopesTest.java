package dev.omatheusmesmo.vintelli.tui.editor;

import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability.DocumentSymbol;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.IntFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;

class StickyScopesTest {

    private static final List<String> LINES = List.of(
            "public class Outer {",
            "    private int count;",
            "",
            "    public void tick(int step) {",
            "        count += step;",
            "    }",
            "}");

    private static final DocumentSymbol TICK = symbol("tick(int)", 3, 5, List.of());
    private static final DocumentSymbol OUTER = symbol("Outer", 0, 6, List.of(TICK));

    @Test
    void theInnermostHeadersAreKeptWhenTheLimitIsSmaller() {
        assertEquals(List.of("tick(int)"), names(StickyScopes.pinned(List.of(OUTER), 4, 1, LINES::get)));
        assertEquals(List.of("Outer", "tick(int)"), names(StickyScopes.pinned(List.of(OUTER), 4, 2, LINES::get)));
        assertEquals(List.of(), names(StickyScopes.pinned(List.of(OUTER), 4, 0, LINES::get)));
    }

    @Test
    void aHeaderOnTheTopRowIsNotPinnedBecauseItIsVisible() {
        assertEquals(List.of("Outer"), names(StickyScopes.pinned(List.of(OUTER), 3, 3, LINES::get)));
    }

    @Test
    void aHeaderWhoseLineNoLongerNamesTheSymbolIsDropped() {
        IntFunction<String> edited = row -> row == 3 ? "    public void sum(int step) {" : LINES.get(row);

        assertEquals(List.of("Outer"), names(StickyScopes.pinned(List.of(OUTER), 4, 3, edited)));
    }

    @Test
    void aSymbolWithoutAnIdentifierIsNeverPinned() {
        DocumentSymbol initializer = symbol("<init>", 3, 5, List.of());
        DocumentSymbol outer = symbol("Outer", 0, 6, List.of(initializer));

        assertEquals(List.of("Outer"), names(StickyScopes.pinned(List.of(outer), 4, 3, LINES::get)));
    }

    private static DocumentSymbol symbol(String name, int line, int endLine, List<DocumentSymbol> children) {
        return new DocumentSymbol(name, 6, line, 0, endLine, 1, line, 4, line, 4 + name.length(), children);
    }

    private static List<String> names(List<DocumentSymbol> symbols) {
        return symbols.stream().map(DocumentSymbol::name).toList();
    }
}
