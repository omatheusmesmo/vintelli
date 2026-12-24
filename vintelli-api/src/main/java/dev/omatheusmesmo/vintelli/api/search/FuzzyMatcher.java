package dev.omatheusmesmo.vintelli.api.search;

import java.util.Locale;

/**
 * The fuzzy matching of Go to File and of the File Structure popup: the query has to be a subsequence of the
 * candidate, ignoring case. Exact names, name prefixes, word boundaries and adjacent letters score higher; the name
 * is the part of the candidate after the last {@code /}.
 */
public final class FuzzyMatcher {

    private FuzzyMatcher() {
    }

    /** @return the score of the candidate, higher for a better match, or -1 when it does not match */
    public static int score(String candidate, String query) {
        if (query.isEmpty()) {
            return 0;
        }
        String text = candidate.toLowerCase(Locale.ROOT);
        String wanted = query.toLowerCase(Locale.ROOT);
        String name = text.substring(text.lastIndexOf('/') + 1);
        int score = name.equals(wanted) ? 10000 : name.startsWith(wanted) ? 5000 : name.contains(wanted) ? 2000 : 0;
        int offset = 0;
        int previous = -2;
        for (int index = 0; index < wanted.length(); index++) {
            int found = text.indexOf(wanted.charAt(index), offset);
            if (found < 0) {
                return -1;
            }
            score += 10;
            if (found == previous + 1) {
                score += 20;
            }
            if (found == 0 || "/._-".indexOf(text.charAt(found - 1)) >= 0
                    || Character.isUpperCase(candidate.charAt(found))) {
                score += 30;
            }
            previous = found;
            offset = found + 1;
        }
        return Math.max(0, score - text.length());
    }
}
