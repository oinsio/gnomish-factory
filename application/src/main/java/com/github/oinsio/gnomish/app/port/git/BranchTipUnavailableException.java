package com.github.oinsio.gnomish.app.port.git;

import java.io.Serial;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Thrown when a read of the task branch's tip did not run to its own exit — cut off on a deadline
 * or interrupted by a shutdown — so it established nothing about what the tip carries.
 *
 * <p>The sibling of {@link BranchLocationUnavailableException} one step further in: that one is
 * raised when origin never said whether the branch exists, this one when a read of a ref, or of the
 * content of a branch that was located, gave no usable answer. Both exist for the same reason — an
 * invocation that never answered must not be read as a positive fact. A file read that answers
 * "absent" on an interrupt classifies a live branch as {@code Bare}, which routes the take to a
 * fresh claim and forks a second branch for a task that already has one; an epoch read that answers "unstamped" silently
 * disables the staleness fence; a history search that answers "no cleanup commit" un-delivers a
 * finished branch.
 *
 * <p>The same refusal covers a read that <em>did</em> run and still established nothing: a
 * resolution that exited non-zero, or exited cleanly with no full object id on stdout, yields
 * the empty string or a malformed one — which travels on as a commit unless it is refused here
 * (FR13 of harden-logging-observability; F105 of tighten-spec-contract). A blank tip recorded into an attempt record outlives the process;
 * a blank tip compared against the last observed one reports movement that never happened.
 *
 * <p>Most of these reads are of the clone's own refs, a base branch and a tag included. The same
 * refusal also covers an answer of {@code origin} to {@code git ls-remote} and an answer of a salvage
 * import, when either is not a full object id. The message therefore names what was read and the
 * command, and gives the ref no role and no place: the command says where the read was made (design
 * D13 of fix-torn-pair-read). A caller that knows whose ref it read says so in its own words.
 *
 * <p>No reader takes the refusal for an outage of origin, so it opens no outage condition of the
 * daemon (design D11 of fix-torn-pair-read).
 *
 * <p>Not a defect and not a usage error: the take aborts through its crash-abort protocol, which
 * releases the claim so the task returns to the pool.
 *
 * <p>Implements FR1, FR6, FR13 of harden-task-branch-contract; FR13 of
 * harden-logging-observability; FR2, FR4, FR13, FR14 of fix-torn-pair-read.
 */
public final class BranchTipUnavailableException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    /** The named outcome of a read that was cut off, or null for one that ran to its own exit. */
    private final @Nullable String cutOff;

    private final String reason;

    /**
     * @param revision the ref or revision the read was made at; never blank
     * @param command the git subcommand that did not run to its own exit; never blank
     * @param termination how the invocation ended instead of exiting, by its named outcome
     */
    public BranchTipUnavailableException(String revision, String command, String termination) {
        super(couldNotRead(revision, cutShort(command, termination))
                + "; aborting instead of reading its outcome as a fact about the tip");
        this.cutOff = termination;
        this.reason = cutShort(command, termination);
    }

    /**
     * @param revision the ref or revision the read was made at; never blank
     * @param command the git subcommand that ran but established no tip; never blank
     * @param exitCode the command's exit code; {@code 0} when it exited cleanly with no full object id
     * @param detail the command's captured stderr, as the evidence for the failure; may be blank
     */
    public BranchTipUnavailableException(String revision, String command, int exitCode, String detail) {
        super(couldNotRead(revision, refused(command, exitCode)) + "; refusing to record or compare it as a tip: "
                + detail);
        this.cutOff = null;
        this.reason = detail.isBlank() ? refused(command, exitCode) : refused(command, exitCode) + ": " + detail;
    }

    private static String couldNotRead(String revision, String reason) {
        return "could not read " + revision + ": " + reason;
    }

    private static String cutShort(String command, String termination) {
        return "git " + command + " did not run to its own exit (" + termination + ")";
    }

    private static String refused(String command, int exitCode) {
        return "git " + command + " exited " + exitCode + " without printing a full object id";
    }

    /**
     * How the read ended when it was cut off: a caller that stops on an interrupt and retries a refusal
     * must tell the two apart without reading the message.
     *
     * @return the termination given at the throw site, or empty when the command ran to its own exit
     */
    public Optional<String> cutOff() {
        return Optional.ofNullable(cutOff);
    }

    /**
     * Why the read failed, for a reader that names the branch and the failure itself, as a row of the
     * task list does (design D12 of fix-torn-pair-read): the git command, how it ended, and its words.
     * {@link #getMessage()} says the same after naming what could not be read, and adds what the caller
     * refused to do with the answer.
     *
     * @return the reason; never blank
     */
    public String reason() {
        return reason;
    }
}
