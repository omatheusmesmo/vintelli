package dev.omatheusmesmo.vintelli.lsp;

/**
 * One level of the chain a language server returns for {@code textDocument/selectionRange}: the range in zero based
 * lines and UTF 16 columns, with the end exclusive.
 */
public record SelectionRangeEntry(int startLine, int startColumn, int endLine, int endColumn) {
}
