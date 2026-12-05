package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.port.git.ClosedRound;
import com.github.oinsio.gnomish.domain.branch.EnvelopePaths;
import com.github.oinsio.gnomish.domain.branch.TipRelation;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.nio.file.Path;
import java.util.Optional;

/**
 * The read half of the factory register (design D13 of tighten-spec-contract), and the one
 * producer of {@link RegisteredCommit}: which commit the clone's {@code refs/gnomish-factory/<task>}
 * names, and where a branch tip stands relative to it. The register's name comes from {@link
 * FactoryRegisterRefs#of}, the spelling the writers use too, so the reader and the writer cannot disagree
 * on where it lives; the touchpoint fetch ({@link TouchpointFetch}) brought origin's into the clone
 * before any of these reads.
 *
 * <p>Every read passes {@link GitReadGate#answered} or {@link VerifiedTip}: an invocation cut off
 * before its own exit is unavailability, never "no register" — reading it as absence would turn a
 * live task {@code Unregistered} on a shutdown.
 *
 * <p>Implements FR13, NFR-S2 of tighten-spec-contract.
 */
// Not a record: a behavior-bearing reader over the git seam, like its siblings in this package.
@SuppressWarnings("ClassCanBeRecord")
public final class FactoryRegisterRead {

    private final GitRunner runner;

    /** @param runner the git subprocess seam; never null */
    public FactoryRegisterRead(GitRunner runner) {
        this.runner = runner;
    }

    /**
     * The commit the clone's register of {@code taskId} names.
     *
     * @param repo the clone, or a worktree of it; the ref store is shared
     * @param taskId the tracker's original taskId, or the core string of its branch name — the two
     *     sanitize to the same register
     * @return the registered commit, or empty when the clone holds no register for the task
     * @throws com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException if the read did
     *     not run to its own exit, or exited zero without printing one full object id
     */
    public Optional<RegisteredCommit> registered(Path repo, String taskId) {
        String name = FactoryRegisterRefs.of(taskId).name();
        // A zero exit that printed no full object id is refused, never "no register" (FR17 of
        // fix-terminal-receipt-convergence): that answer would classify the branch NoRegister.
        return VerifiedTip.answered(
                        name,
                        "rev-parse",
                        GitReadGate.answered(
                                name,
                                "rev-parse",
                                runner.run(repo, "rev-parse", "--verify", "--quiet", name + "^{commit}")))
                .map(RegisteredCommit::new);
    }

    /**
     * The register of {@code taskId} read against the branch tip at {@code tipRef} — the one fact
     * the tip contributes to classification ({@link TipRelation}).
     *
     * @param repo the clone the tip and the register live in
     * @param taskId the tracker's original taskId, or its branch's core string
     * @param tipRef the located branch ref, e.g. {@code refs/heads/gnomish/PROJ-1}
     * @return the registered commit, when there is one, and the tip's relation to it
     */
    RegisterReading at(Path repo, String taskId, String tipRef) {
        String tip = VerifiedTip.required(
                tipRef, "rev-parse", runner.run(repo, "rev-parse", "--verify", "--quiet", tipRef + "^{commit}"));
        Optional<RegisteredCommit> registered = registered(repo, taskId);
        if (registered.isEmpty()) {
            String name = FactoryRegisterRefs.of(taskId).name();
            return new RegisterReading(
                    tip, registered, new TipRelation.NoRegister(name, tip, carriesEnvelope(repo, tip)));
        }
        String id = registered.get().id();
        if (id.equals(tip)) {
            return new RegisterReading(tip, registered, new TipRelation.AtRegister());
        }
        GitCommandResult ancestry =
                GitReadGate.answered(id, "merge-base", runner.run(repo, "merge-base", "--is-ancestor", id, tip));
        // Exit 0 is git's "ancestor"; 1 is "not one", and anything else — an object this clone
        // cannot walk — is no better: either way the tip is not above the register, so the branch
        // is quarantined rather than read.
        TipRelation relation =
                ancestry.exitCode() == 0 ? new TipRelation.AboveRegister(id, tip) : new TipRelation.Diverged(id, tip);
        return new RegisterReading(tip, registered, relation);
    }

    /**
     * The commit a delivered register's cleanup commit was written on: its first parent, the {@code
     * Completed} commit. The completion sequence registers that commit before it writes the cleanup
     * ({@code LifecyclePush} after the outcome, again after the cleanup), so it is a commit the
     * register once named — never one the gnome chose.
     *
     * @param repo the clone
     * @param cleanup the registered cleanup commit
     * @return the {@code Completed} commit, or empty when the cleanup commit has no parent
     * @throws com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException if the read did
     *     not run to its own exit, or exited zero without printing one full object id
     */
    Optional<RegisteredCommit> completedBefore(Path repo, RegisteredCommit cleanup) {
        String parent = cleanup.id() + "~1";
        return VerifiedTip.answered(
                        parent,
                        "rev-parse",
                        GitReadGate.answered(
                                parent,
                                "rev-parse",
                                runner.run(repo, "rev-parse", "--verify", "--quiet", parent + "^{commit}")))
                .map(RegisteredCommit::new);
    }

    /**
     * The commit whose tree carries the task's envelope as the register recorded it (design D5 of
     * fix-envelope-medium, design D13 of tighten-spec-contract): the registered commit itself when it
     * carries {@code task.json}, and otherwise, when the registered commit is the cleanup commit,
     * the {@code Completed} commit it was written on. The same commit the branch classifier calls a
     * delivery, so the delivered-state reader and the usage walk cannot disagree about which one it
     * is.
     *
     * @param repo the clone
     * @param registered the commit the task's register names
     * @return the commit to read the envelope at
     * @throws BranchStateFileMissingException when neither holds: a registered commit with no
     *     envelope that is not the cleanup commit carries no envelope to read
     */
    RegisteredCommit envelopeRevision(Path repo, RegisteredCommit registered) {
        GitShowTip reader = new GitShowTip(runner, repo, registered);
        if (reader.readAtRegister(EnvelopePaths.TASK_JSON_PATH).isPresent()) {
            return registered;
        }
        Optional<RegisteredCommit> completed =
                reader.isCleanupCommit() ? completedBefore(repo, registered) : Optional.empty();
        return completed.orElseThrow(() -> new BranchStateFileMissingException(
                registered.id(),
                EnvelopePaths.TASK_JSON_PATH,
                UntrustedText.factory("the registered commit carries no envelope and is not the cleanup commit")));
    }

    /**
     * The registered commit a round recorded as its attempt: the cell's snapshot, which the cell
     * holds only after the snapshot's ref transaction moved the register onto it, or restores from
     * the register a resume read — the round's own value through the live path, never derived again
     * by a read ({@code crash-consistency.md} item 14). The attempt range reads the task base at it
     * (design D2 as amended 2026-12-04 of harden-verification-integrity).
     */
    static RegisteredCommit snapshotOf(ClosedRound round) {
        return Optional.of(round.attemptCommit()).map(RegisteredCommit::new).orElseThrow();
    }

    /** Whether the tip's tree carries the envelope directory, for presence only. */
    private boolean carriesEnvelope(Path repo, String tip) {
        String entry = tip + ":" + EnvelopePaths.DIR_NAME;
        return GitReadGate.answered(tip, "cat-file", runner.run(repo, "cat-file", "-e", entry))
                        .exitCode()
                == 0;
    }

    /**
     * One reading of the pair: the tip it read, the register against it, and their relation — what
     * every write of the pair takes as its expected values (design D22 rule 3, D23 of
     * harden-verification-integrity).
     *
     * @param tip the branch tip the reading was made at
     * @param registered the registered commit, or empty when the clone holds no register
     * @param relation the tip's relation to it
     */
    record RegisterReading(String tip, Optional<RegisteredCommit> registered, TipRelation relation) {

        /**
         * The pair as a round recorded it, the branch on its register: the reading a write on the
         * registered commit takes ({@link RegisteredCommitWrite}). It is the round's own value
         * through the live path, never derived again by a read ({@code crash-consistency.md} item
         * 14); the write's transaction holds both refs to it, so a pair that moved since lands
         * nothing.
         */
        static RegisterReading recorded(String registered) {
            return new RegisterReading(
                    registered, Optional.of(registered).map(RegisteredCommit::new), new TipRelation.AtRegister());
        }
    }
}
