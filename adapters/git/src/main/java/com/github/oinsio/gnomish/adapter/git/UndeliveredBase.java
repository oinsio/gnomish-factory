package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.port.git.BaseRefusal;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;

/**
 * The report on a base whose fetch failed while origin answers, for {@link RefreshedTip} and {@link
 * CommitBaseFetch}. Two causes look the same from here: origin refused to serve the base, or the clone
 * could not store what origin sent, as when any ref of the clone names an object the clone does not
 * hold. The report therefore gives git's own words first, names both causes and claims neither, and
 * then says what to check on each side (design D13 of fix-torn-pair-read; {@code
 * docs/adr/0006-base-refresh-fetch.md}).
 *
 * <p>Implements FR15 of fix-torn-pair-read.
 */
final class UndeliveredBase {

    private UndeliveredBase() {}

    /**
     * The report of a branch or a tag that origin holds. What failed is the access to it or the clone,
     * so the remedy is the repair alone.
     *
     * @param gitsWords what the fetch did, with git's stderr quoted; never null
     * @param failed the factory's own clause that names the base and says that the fetch did not deliver it
     * @param checkOnOrigin what the operator checks on origin, as the end of a sentence without its full stop
     * @return the refusal, factory prose, whose remedy is what to check on each side
     */
    static BaseRefusal ofRef(UntrustedText gitsWords, String failed, String checkOnOrigin) {
        return BaseRefusal.repairable(reason(gitsWords, failed), checks(checkOnOrigin));
    }

    /**
     * The report of a commit asked for by name. Origin may not hold it, or may not serve any commit so,
     * and then the way on is another base.
     *
     * @param gitsWords as for {@link #ofRef}
     * @param failed as for {@link #ofRef}
     * @param checkOnOrigin as for {@link #ofRef}
     * @return the refusal, factory prose, whose remedy is what to check on each side
     */
    static BaseRefusal ofCommit(UntrustedText gitsWords, String failed, String checkOnOrigin) {
        return BaseRefusal.replaceable(reason(gitsWords, failed), checks(checkOnOrigin));
    }

    private static String reason(UntrustedText gitsWords, String failed) {
        return "Git reported: " + gitsWords.forLog() + ". " + failed
                + ": either origin refused to serve it, or this clone could not store what origin sent.";
    }

    private static String checks(String checkOnOrigin) {
        return "On origin, check " + checkOnOrigin + "."
                + " In this clone, check the ref or the object git names, and that the repository can be written.";
    }
}
