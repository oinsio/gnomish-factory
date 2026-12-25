package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.port.git.BranchAdoption;
import com.github.oinsio.gnomish.app.port.git.BranchLocation;
import com.github.oinsio.gnomish.app.port.git.BranchLocationRefusedException;
import com.github.oinsio.gnomish.app.port.git.BranchLocationUnavailableException;
import com.github.oinsio.gnomish.app.port.git.BranchUndeliveredException;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.nio.file.Path;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The one way a task branch a clone holds only as a remote-tracking ref becomes local (design D9 of
 * fix-terminal-receipt-convergence): one {@code update-ref --stdin} transaction creating {@code
 * refs/heads/gnomish/<task>} at the observed tip under a compare-and-swap on absence. No {@code git
 * branch}, no checkout, no name for git to resolve, and the register is not moved — the
 * touchpoint fetch the locate ran already landed origin's register in the clone's. The same
 * transaction verifies that the clone's register is still the one the location carries, so no head
 * is created beside a register the adoption did not see (design D4 of fix-torn-pair-read).
 *
 * <p>Two adopters of one clone race only at that {@code create}, the first and only lock behind a
 * decision ({@code lock-scope.md}, "Writers from different processes"): the loser re-reads through
 * the same {@link TaskBranchLocator} parse (crash-consistency item 14) and answers {@link
 * BranchAdoption.AlreadyLocal}. A refusal that leaves no local branch is read as a register that
 * moved since the location was observed: the branch is located again and the newer observation is
 * adopted in its turn, {@link #MAX_PASSES} creates at most (design D4 of fix-torn-pair-read). Every
 * locate is answered the way the caller's location is, so an outage met here is reported as the
 * outage. A create still refused after the last pass, with origin answering, throws. Nothing undoes
 * an adoption (design D12): a cleanup whose push origin rejects leaves the adopted head as a
 * diverged local line, which stands: origin carries the cleanup, every reader judges the task
 * finished, and no recovery owner removes the line.
 *
 * <p>The head is created at the tip the last locate's touchpoint fetch observed ({@link
 * BranchLocation.OriginRead.Observed}). A tracking ref the fetch did not refresh is adopted by nobody:
 * it is refused as an unestablished location (design D24 of harden-verification-integrity), or as an
 * undelivered branch when origin carries it (design D13 of fix-torn-pair-read).
 *
 * <p>Implements FR7, FR9 of fix-terminal-receipt-convergence; FR20 of
 * harden-verification-integrity; FR5, FR15, NFR-R2, NFR-O1 of fix-torn-pair-read.
 */
public final class TaskBranchAdoption {

    private static final Logger log = LoggerFactory.getLogger(TaskBranchAdoption.class);

    /**
     * Three creates: the first, and two repeats. A repeat is refused only when another process moves
     * the register between a fetch and the create that follows it at once, so one repeat settles an
     * ordinary race and the second covers a race lost twice. Three refusals in a row are no race but
     * a clone that refuses the write, and each further repeat would cost one more fetch.
     */
    private static final int MAX_PASSES = 3;

    private final TaskBranchLocator locator;
    private final FactoryRegister register;

    /**
     * @param runner the git subprocess seam; never null
     * @param locator the locator a refused {@code create} locates the branch again through; never null
     */
    public TaskBranchAdoption(GitRunner runner, TaskBranchLocator locator) {
        this.locator = locator;
        this.register = new FactoryRegister(runner);
    }

    /**
     * Makes {@code taskId}'s branch local over the location a lookup just answered, or over a newer
     * one when the pair moved since.
     *
     * @param cloneDir the clone; never null
     * @param taskId the tracker's original taskId; never null
     * @param location what {@link TaskBranchLocator#locate} answered for {@code taskId}; never null
     * @return adopted at the tip last observed, which is newer than {@code location}'s when the
     *     register moved in between; already local; or nowhere
     * @throws BranchLocationUnavailableException when {@code location}, or a locate that followed a
     *     refused {@code create}, is unestablished
     * @throws BranchUndeliveredException when origin carries the branch and the fetch did not deliver it
     *     at either
     * @throws BranchLocationRefusedException when object validation refused the branch at either
     * @throws IllegalStateException when every {@code create} was refused, no local branch exists and
     *     origin still answers
     */
    public BranchAdoption adopt(Path cloneDir, String taskId, BranchLocation location) {
        BranchLocation current = location;
        for (int pass = 1; ; pass++) {
            switch (current) {
                case BranchLocation.Local ignored -> {
                    return new BranchAdoption.AlreadyLocal(taskId);
                }
                case BranchLocation.RemoteTracking(BranchLocation.OriginRead.Observed seen) -> {
                    // Over the pair the location carries, never over a re-read of either ref.
                    GitCommandResult created = register.createHead(cloneDir, taskId, seen);
                    if (created.succeeded()) {
                        return adopted(taskId, seen);
                    }
                    current = locateAgain(cloneDir, taskId, created, pass);
                }
                // A copy the touchpoint fetch did not refresh is not origin's branch (design D24 of
                // harden-verification-integrity): nothing is created, and the claim returns to the pool.
                case BranchLocation.RemoteTracking(BranchLocation.OriginRead.Unobserved(String _, UntrustedText why)) ->
                    throw new BranchLocationUnavailableException(taskId, why);
                // Neither is a copy the fetch did not deliver while origin carries the branch (design
                // D13 of fix-torn-pair-read), and that is no outage of origin.
                case BranchLocation.RemoteTracking(
                        BranchLocation.OriginRead.Undelivered(String _, UntrustedText why)) ->
                    throw new BranchUndeliveredException(taskId, why);
                case BranchLocation.NotFound ignored -> {
                    return new BranchAdoption.Nowhere();
                }
                case BranchLocation.Unavailable(UntrustedText reason) ->
                    throw new BranchLocationUnavailableException(taskId, reason);
                case BranchLocation.Undelivered(UntrustedText reason) ->
                    throw new BranchUndeliveredException(taskId, reason);
                case BranchLocation.Refused(UntrustedText report) ->
                    throw new BranchLocationRefusedException(taskId, report);
            }
        }
    }

    private static BranchAdoption adopted(String taskId, BranchLocation.OriginRead.Observed seen) {
        // An anchor, not chatter: this clone now continues work another instance pushed, and
        // nothing else in the log says the local line was adopted rather than continued (FR5
        // of harden-logging-observability). The tracking ref the fetch landed the tip in is named
        // for the operator only and never resolved.
        log.info(
                "adopted branch {} for task {} from {} at {}",
                TaskBranchRefs.head(taskId),
                taskId,
                TaskBranchRefs.tracking(taskId),
                seen.tip());
        return new BranchAdoption.Adopted(taskId);
    }

    /**
     * Where the branch is after the create of pass {@code pass} was refused. The effect decides,
     * never the exit code: a lost compare-and-swap leaves the winner's head, and a register that
     * moved leaves a newer observation. Only origin still answering after the last pass is a failure.
     */
    private BranchLocation locateAgain(Path cloneDir, String taskId, GitCommandResult refused, int pass) {
        String head = TaskBranchRefs.head(taskId);
        BranchLocation located = locator.locate(cloneDir, taskId);
        if (located instanceof BranchLocation.Local) {
            log.debug("another adopter created {} first; continuing on it", head);
        }
        if (located instanceof BranchLocation.RemoteTracking(BranchLocation.OriginRead.Observed _)) {
            // git's stderr leaves its carrier through the log exit, where it enters either sentence.
            String detail = refused.failureDetail("ref transaction").forLog();
            if (pass == MAX_PASSES) {
                throw new IllegalStateException(
                        "could not adopt branch " + head + " from " + TaskBranchRefs.tracking(taskId) + ": " + detail);
            }
            log.debug(
                    "located {} again after its create was refused ({}); adopting the newer observation, pass {} of {}",
                    head,
                    detail,
                    pass + 1,
                    MAX_PASSES);
        }
        return located;
    }
}
