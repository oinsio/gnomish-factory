package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.gittransfer.GitTransfer;
import com.github.oinsio.gnomish.gittransfer.Refspec;
import com.github.oinsio.gnomish.gittransfer.TransferSource;
import java.nio.file.Path;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The touchpoint fetch of a task (design D13 of tighten-spec-contract): the task branch and the
 * task's factory register from {@code origin} in one transfer of the owner ({@link
 * GitTransfer#reportingFetch}), so both reflect one advertisement of origin and a closing push another
 * instance made lands here whole. Shared by the two touchpoints that fetch a task branch — the
 * locate of a take, resume or status read ({@link TaskBranchLocator}) and the replica reconcile
 * ({@link ReplicaPairReconciler}); each names where the register lands ({@link Landing}).
 *
 * <p>It is the one producer of {@link OriginObservation} (design D24 of
 * harden-verification-integrity): it answers what this fetch saw, never what the clone's tracking
 * names happen to hold. The values are the ones the fetch itself reported ({@link FetchReport},
 * design D2 of fix-torn-pair-read), because the names may already hold the result of a later fetch
 * when the answer is built. The branch's tracking name and the register's tracking copy are resolved
 * here, as the fetch's destinations; a decision that writes the pair takes the observation. Both
 * refspecs are forced, so origin's branch lands whether or not it fast-forwards (D24 as amended
 * 2026-12-03); the fetch still fails, moving neither ref, when the clone cannot write the tracking
 * ref (another writer's value under the fetch's read, or a ref standing under the branch's name).
 *
 * <p>One fallback, and only one: when origin carries no register for the task, git refuses the
 * whole fetch ("couldn't find remote ref" naming exactly the register, read under the runner's
 * pinned {@code C} locale), so the branch is fetched alone. That is a branch no factory closing
 * push ever reached, or whose register origin lost, and the clone's fetched copy of a register is
 * deleted in the same step, so a copy an earlier fetch left never outlives origin's own register.
 * Any other failure is {@link OriginObservation.Unobserved}, after exactly one fetch.
 *
 * <p>A fetch that exits zero without reporting each ref it was asked for is unobserved too. A missing
 * register line in particular does not say that origin carries no register, because only git's
 * refusal above says that.
 *
 * <p>The touchpoint fetch is the first write every task touchpoint makes to the clone — before
 * any run path's own ref-backend check, and on the {@code status}/{@code usage} reads that never
 * make one — so the clone's ref backend is required here, before the fetch ({@link
 * FactoryCloneRefFormat}): a clone the factory refuses receives no ref (design D13 of
 * tighten-spec-contract, as amended 2026-10-13).
 *
 * <p>Implements FR13, NFR-S2 of tighten-spec-contract; FR20 of harden-verification-integrity;
 * FR3 of fix-torn-pair-read.
 */
final class TouchpointFetch {

    private static final Logger log = LoggerFactory.getLogger(TouchpointFetch.class);

    /** git's refusal of a fetch whose source ref origin does not advertise. */
    private static final String MISSING_REMOTE_REF = "couldn't find remote ref ";

    /** Where the fetch lands origin's register. */
    enum Landing {
        /** Straight into the clone's register: a clone with no local branch has no floor to protect. */
        IN_PLACE,
        /** Into its tracking copy, so a clone register ahead of origin's is never rolled back. */
        TRACKING
    }

    private final GitRunner runner;
    private final FactoryCloneRefFormat refFormat;
    private final FactoryRegister register;

    TouchpointFetch(GitRunner runner) {
        this.runner = runner;
        this.refFormat = new FactoryCloneRefFormat(runner);
        this.register = new FactoryRegister(runner);
    }

    /**
     * Fetches {@code branchName} and the register of {@code taskId} from {@code origin} in one
     * transfer, or the branch alone when origin carries no register, and answers what it saw.
     *
     * @param repo the clone, or a worktree of it
     * @param taskId the tracker's original taskId, naming the register and the tracking ref
     * @param branchName the task branch's short name on origin, e.g. {@code gnomish/PROJ-1}
     * @param landing where origin's register lands
     * @return the observation: origin's tip and register as this fetch reported them, or unobserved
     * @throws com.github.oinsio.gnomish.app.port.git.CloneRefFormatRefusedException when the clone
     *     is not on the factory's ref backend; nothing was fetched
     */
    OriginObservation fetch(Path repo, String taskId, String branchName, Landing landing) {
        refFormat.require(repo);
        String tracking = TaskBranchRefs.tracking(taskId);
        // Forced (design D24 as amended 2026-12-03): the tracking name is a copy of origin with no
        // local floor under it, so origin's tip lands whether or not it fast-forwards — a rewritten
        // origin is observed, never answered as unobserved.
        Refspec branch = new Refspec("+" + branchName + ":" + tracking);
        boolean inPlace = landing == Landing.IN_PLACE;
        Refspec registerSpec =
                inPlace ? FactoryRegisterRefs.fetchedInPlace(taskId) : FactoryRegisterRefs.fetchedTracking(taskId);
        GitCommandResult both =
                runner.run(repo, GitTransfer.reportingFetch(TransferSource.ORIGIN, branch, registerSpec));
        if (both.succeeded()) {
            String landed = inPlace
                    ? FactoryRegisterRefs.of(taskId).name()
                    : FactoryRegisterRefs.of(taskId).trackingName();
            Optional<String> tip = FetchReport.landed(tracking, both.stdout());
            Optional<String> registered = FetchReport.landed(landed, both.stdout());
            return tip.isPresent() && registered.isPresent()
                    ? new OriginObservation.Observed(tip.get(), registered)
                    : new OriginObservation.Unobserved(both);
        }
        if (!both.stderr()
                .contains(MISSING_REMOTE_REF + FactoryRegisterRefs.of(taskId).name())) {
            return new OriginObservation.Unobserved(both);
        }
        // throwable-not-subject: git reported a status; nothing was thrown.
        log.debug("origin carries no factory register for taskId={}, fetching the branch alone", taskId);
        GitCommandResult alone = runner.run(repo, GitTransfer.reportingFetch(TransferSource.ORIGIN, branch));
        if (!alone.succeeded()) {
            return new OriginObservation.Unobserved(alone);
        }
        GitCommandResult dropped = register.dropFetchedCopy(repo, taskId);
        if (!dropped.succeeded()) {
            // throwable-not-subject: git reported a status; nothing was thrown. A copy that moved
            // under the deletion was written by a later fetch, which is not stale.
            log.debug(
                    "the fetched register copy of taskId={} was not removed: {}",
                    taskId,
                    dropped.failureDetail("ref transaction").forLog());
        }
        return FetchReport.landed(tracking, alone.stdout())
                .<OriginObservation>map(tip -> new OriginObservation.Observed(tip, Optional.empty()))
                .orElseGet(() -> new OriginObservation.Unobserved(alone));
    }
}
