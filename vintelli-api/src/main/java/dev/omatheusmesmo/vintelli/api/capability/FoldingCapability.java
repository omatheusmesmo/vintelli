package dev.omatheusmesmo.vintelli.api.capability;

import java.nio.file.Path;
import java.util.List;

/**
 * Offers the foldable regions of a file: what the language server answers for {@code textDocument/foldingRange}. The
 * provider takes {@code content} as the current text of the file, so the regions match unsaved edits. The editor
 * finds brace blocks, comments and imports itself, so it keeps folding without a provider.
 */
public interface FoldingCapability extends ProviderDescriptor {

    /**
     * @param file file the regions belong to
     * @param content the current text of the file, including unsaved edits
     * @return the foldable regions, or a failed result when the language services cannot answer
     */
    CapabilityResult<List<FoldRange>> foldingRanges(Path file, String content);

    /**
     * A foldable region.
     *
     * @param startLine zero based first line, which stays visible
     * @param endLine zero based last line of the region, inclusive
     * @param kind what the region holds
     */
    record FoldRange(int startLine, int endLine, Kind kind) {
    }

    /** What a foldable region holds. */
    enum Kind {
        COMMENT, IMPORTS, REGION
    }
}
