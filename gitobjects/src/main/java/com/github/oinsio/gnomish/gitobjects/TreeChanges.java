package com.github.oinsio.gnomish.gitobjects;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses the output of {@code git diff-tree -r -z --no-renames --raw --numstat} into {@link
 * TreeChange} values for {@link GitObjects#listChanges}. Git prints every raw record first — a
 * header {@code :<mode> <mode> <object> <object> <status>} and the path, each {@code NUL}-terminated
 * — and then one numstat record per path, {@code <added> TAB <removed> TAB <path>}, in the same
 * order, a binary change counting {@code -} for both. The {@code -z} form keeps a path's raw bytes,
 * so a name holding a tab, a quote or a newline needs no un-escaping.
 *
 * <p>A record that does not match its shape, a status other than add, modify, type change or delete,
 * or a numstat list that does not name the raw list's paths in order is refused rather than guessed
 * at: the listing decides which protected paths an attempt touched, and a half-read list is a wrong
 * answer, not a short one.
 *
 * <p>Implements FR3, FR4 of harden-verification-integrity.
 */
final class TreeChanges {

    private static final Pattern NUL = Pattern.compile("\0");

    private static final Pattern RAW = Pattern.compile(":\\d{6} \\d{6} [0-9a-f]+ [0-9a-f]+ ([A-Z])");

    /** {@code DOTALL} so a path holding a newline still matches — {@code -z} permits one. */
    private static final Pattern NUMSTAT = Pattern.compile("(\\d+|-)\t(\\d+|-)\t(.+)", Pattern.DOTALL);

    private TreeChanges() {}

    /** The changes {@code stdout} lists, in git's order; empty output is no change. */
    static List<TreeChange> parse(String stdout) {
        if (stdout.isEmpty()) {
            return List.of();
        }
        List<String> records = NUL.splitAsStream(stdout).toList();
        List<String> paths = new ArrayList<>();
        List<TreeChange.Kind> kinds = new ArrayList<>();
        int i = 0;
        while (i < records.size() && records.get(i).startsWith(":")) {
            if (i + 1 == records.size()) {
                throw new GitObjectsException("diff-tree raw record without a path: " + records.get(i));
            }
            kinds.add(kind(records.get(i)));
            paths.add(records.get(i + 1));
            i += 2;
        }
        List<TreeChange> changes = new ArrayList<>();
        for (; i < records.size(); i++) {
            Matcher numstat = NUMSTAT.matcher(records.get(i));
            int at = changes.size();
            if (!numstat.matches() || at == paths.size() || !numstat.group(3).equals(paths.get(at))) {
                throw new GitObjectsException("unparsable diff-tree numstat record: " + records.get(i));
            }
            changes.add(new TreeChange(paths.get(at), kinds.get(at), lines(numstat.group(1)), lines(numstat.group(2))));
        }
        if (changes.size() != paths.size()) {
            throw new GitObjectsException("diff-tree listed " + paths.size() + " paths and counted " + changes.size());
        }
        return List.copyOf(changes);
    }

    private static TreeChange.Kind kind(String header) {
        Matcher raw = RAW.matcher(header);
        if (!raw.matches()) {
            throw new GitObjectsException("unparsable diff-tree raw record: " + header);
        }
        return switch (raw.group(1)) {
            case "A" -> TreeChange.Kind.ADDED;
            case "M", "T" -> TreeChange.Kind.MODIFIED;
            case "D" -> TreeChange.Kind.DELETED;
            default -> throw new GitObjectsException("unexpected diff-tree status: " + header);
        };
    }

    /** A binary change's {@code -} counts no line (design D2.4 as amended 2026-12-04). */
    private static long lines(String count) {
        return "-".equals(count) ? 0 : Long.parseLong(count);
    }
}
