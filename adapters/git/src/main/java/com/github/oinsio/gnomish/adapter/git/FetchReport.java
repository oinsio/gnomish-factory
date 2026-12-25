package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.untrustedtext.UntrustedParser;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What a {@code git fetch --porcelain --verbose} printed on standard output: one line {@code <flag>
 * <old id> <new id> <local ref>} for each ref (design D2 of fix-torn-pair-read). The new id is the
 * value that this fetch wrote or found unchanged, whatever the ref holds by now.
 *
 * <p>The lines of a fetch that exited non-zero name values that never landed, because an atomic
 * fetch prints them before it gives up. The caller therefore reads the report of a fetch that
 * exited zero only.
 *
 * <p>Implements FR3, NFR-S1 of fix-torn-pair-read.
 */
@UntrustedParser
final class FetchReport {

    /**
     * A line whose ref holds the new id after the fetch. The flags are the ones that git's fetch
     * documentation gives to a success: a space for a fast-forward, {@code +} for a forced update,
     * {@code t} for a tag update, {@code *} for a new ref and {@code =} for an unchanged one. The
     * other two are left out: {@code !} is a ref that failed to update and {@code -} is a pruned one.
     */
    private static final Pattern LANDED = Pattern.compile("[ +t*=] (\\S+) (\\S+) \\S+");

    private FetchReport() {}

    /**
     * The id that the fetch reported for one local ref.
     *
     * @param localRef the full name of the local ref, as the refspec's destination spells it
     * @param report the standard output of a reporting fetch that exited zero
     * @return the new id, or empty when the report holds no line for the ref, more than one, or one
     *     that does not name a landed value
     */
    static Optional<String> landed(String localRef, UntrustedText report) {
        // @UntrustedParser warrant (design D11 of type-untrusted-text): an id leaves only after it
        //     passed the fixed shape of a full object id, and only for the ref the factory asked
        //     for. It travels as a revision argument and an equality subject.
        // A line is not stripped, because the flag of a fast-forward is a space.
        List<String> lines = report.forParsing()
                .lines()
                .filter(line -> line.endsWith(" " + localRef))
                .toList();
        if (lines.size() != 1) {
            return Optional.empty();
        }
        Matcher line = LANDED.matcher(lines.getFirst());
        return line.matches() && VerifiedTip.isObjectId(line.group(1)) && namesCommit(line.group(2))
                ? Optional.of(line.group(2))
                : Optional.empty();
    }

    /** Whether {@code id} is a full object id and not the all-zero one, by which git means "no value". */
    private static boolean namesCommit(String id) {
        return VerifiedTip.isObjectId(id) && !id.matches("0+");
    }
}
