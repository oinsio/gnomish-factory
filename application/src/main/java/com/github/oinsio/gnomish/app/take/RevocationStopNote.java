package com.github.oinsio.gnomish.app.take;

import com.github.oinsio.gnomish.app.port.git.RevocationLeftovers;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;

/**
 * The one "work stopped" note a revoked claim posts, on both media (FR15 of add-tracker-port): the
 * heading over the revocation reason, taken through the comment plane's fenced shape, then what
 * happened to the interrupted round's leftovers. The reason names what the tracker held — the new
 * claim's holder, a closure reason — so it leaves through the comment plane at the write, with the
 * factory's own sentences outside the fence (design D7 of type-untrusted-text); the fenced shape,
 * not the inline one, because the note is a heading over one capture (design D6, revised
 * 2026-09-19).
 *
 * <p>The last sentence names the decision {@code NoSalvageOverVerification} took ({@link
 * RevocationLeftovers}): a salvage commit; over a registered snapshot or pending commit, that
 * nothing was committed (design D22 of migrate-verify-to-executor-contract), and not that the leftovers
 * are gone, because the host's discard is best effort and the box keeps them; no salvage, the round
 * box having been stopped after its closing harvest (design D13 as amended of
 * harden-verification-integrity); or a salvage the gnome range rule refused, quoting the violation's sentence through the comment plane's inline exit, since it is one field of
 * a line the factory wrote (design D28 rule 4 of harden-verification-integrity, the revocation-stop
 * exception). One owner of the text, so the two media cannot report the same stop differently.
 *
 * <p>Implements FR15 of add-tracker-port; FR19 of migrate-verify-to-executor-contract; FR23 of
 * harden-verification-integrity.
 */
public final class RevocationStopNote {

    private RevocationStopNote() {}

    /**
     * The note a revoked claim posts.
     *
     * @param reason the tracker-sourced revocation reason; never blank
     * @param leftovers what the stop did with the interrupted round's leftovers; never null
     * @return the note to post; never blank
     */
    public static String of(String reason, RevocationLeftovers leftovers) {
        String outcome =
                switch (leftovers) {
                    case RevocationLeftovers.Salvaged ignored ->
                        "\nUncommitted work was salvage-committed and the branch left in place for whoever resumes"
                                + " this task.";
                    case RevocationLeftovers.KeptOverVerification ignored ->
                        "\nA verification was interrupted above the registered snapshot: its leftovers were kept out"
                                + " of every commit, no salvage commit landed, and the branch was left in place for"
                                + " whoever resumes this task to verify the round again.";
                    case RevocationLeftovers.StoppedAfterHarvest ignored ->
                        "\nThe round's work was already harvested onto the branch and its box stopped, so nothing was"
                                + " salvaged: the branch was left in place and the box kept for whoever resumes this task.";
                    case RevocationLeftovers.Refused refused ->
                        "\nThe salvage of the uncommitted work was refused — "
                                + refused.violation().forCommentInline()
                                + ". Nothing landed: the branch and its factory register were left in place and the box"
                                + " was kept, so whoever resumes this task meets the same content and parks it for a"
                                + " human.";
                };
        return "Work stopped:\n" + UntrustedText.tracker(reason).forComment() + outcome;
    }
}
