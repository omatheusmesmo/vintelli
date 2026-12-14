package dev.omatheusmesmo.vintelli.tui.editor;

import java.nio.file.Path;

/**
 * A line marked to come back to: the file, the zero-based line, an optional mnemonic (one digit or capital letter)
 * and a short description. An invalid mnemonic is dropped and a long description is cut, so every bookmark is valid.
 */
public record Bookmark(Path file, int line, String mnemonic, String description) {

    public static final String MNEMONICS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";
    private static final int MAX_DESCRIPTION = 200;

    public Bookmark {
        mnemonic = mnemonic != null && mnemonic.length() == 1 && MNEMONICS.indexOf(mnemonic.charAt(0)) >= 0
                ? mnemonic : "";
        description = description == null ? "" : description.replaceAll("[\\r\\n]+", " ").strip();
        if (description.length() > MAX_DESCRIPTION) {
            description = description.substring(0, MAX_DESCRIPTION);
        }
    }

    public boolean hasMnemonic() {
        return !mnemonic.isEmpty();
    }
}
