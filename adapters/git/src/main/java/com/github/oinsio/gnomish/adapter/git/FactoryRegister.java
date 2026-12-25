package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.adapter.git.FactoryRegisterRead.RegisterReading;
import com.github.oinsio.gnomish.app.port.git.BranchLocation;
import com.github.oinsio.gnomish.app.port.git.DivergenceOutcome;
import com.github.oinsio.gnomish.domain.branch.TipRelation;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The factory register of a task in the factory clone (design D13 of tighten-spec-contract), and
 * the one owner of every move of the task branch and its register there: which ref names the
 * register, and the ref transactions that move the two. The register names the factory's latest
 * closing commit; every push of the task ({@link ClosingPush}), closing or mid-round, carries it to
 * origin in the same atomic push as the branch, and a touchpoint fetch brings origin's back. The ref
 * names — the register's, its fetch refspecs, the harvest quarantine — are spelled by {@link
 * FactoryRegisterRefs}, the task branch's by {@link TaskBranchRefs}; this class holds the
 * transactions over them.
 *
 * <p>Every write is one {@link RefTransaction} — {@code git update-ref --stdin}, the branch under a
 * compare-and-swap against the tip it was read at (amended 2026-10-13). A write that moves the
 * register takes the pair as one {@link RegisterReading} read it and names both expected values; a
 * closing commit also takes the {@link JudgedRange} made for that reading (design D23, D26 of
 * harden-verification-integrity). The branch moves without its register in two named places only,
 * {@link #advance} and {@link #createHead} ({@code BranchAloneWriteBoundarySpec}); the bare-object
 * half of this owner is {@link PairCommitWrite}:
 *
 * <ul>
 *   <li>{@link #close} — a closing commit: the branch and the register move to it together. A
 *       closing commit is made as an object first ({@code commit-tree}, the bare-object writer, or
 *       the in-box commit a harvest brought), so no kill can leave one above the register — the
 *       window "closing commit landed, register not yet moved" does not exist.
 *   <li>{@link #advance} — the admission of a gnome range mid-round ({@link HarvestAdmission}): the
 *       branch alone in the clone, the register verified unmoved, so it keeps naming the last
 *       closing commit; the mid-round push that follows still carries both refs (design D25 of
 *       harden-verification-integrity), the register unmoved.
 *   <li>{@link #adopt} — the replica reconciler's move of the local branch to origin's line
 *       (behind, a discarded divergence, or a foreign range origin no longer holds), over origin's
 *       pair as the touchpoint observed it ({@link OriginObservation}, design D24 of
 *       harden-verification-integrity): the register by the arms of {@link OriginRegisterArms}, in
 *       the same transaction.
 *   <li>{@link #follow} — the replica reconciler's catch-up of the register alone where the branch
 *       already holds origin's line (equal or ahead): the register moves forward to origin's under
 *       a compare-and-swap against the clone's own, the branch verified unmoved in the same
 *       transaction (amended 2026-10-13, cross-instance resume finding).
 *   <li>{@link #createHead} — the branch adoption's create on absence ({@link
 *       TaskBranchAdoption}; design D9 of fix-terminal-receipt-convergence), the register verified
 *       to be the one the adoption stands on; an adoption is never undone (design D12).
 * </ul>
 *
 * <p>The raw result goes back to the caller, which owns what a refused transaction means (a thrown
 * persist, a lifecycle refusal, a lost compare-and-swap to classify again).
 *
 * <p>Implements FR13, NFR-S2 of tighten-spec-contract; FR5, FR12 of fix-torn-pair-read.
 */
// Not a record: a behavior-bearing writer over the git seam, like its siblings in this package.
@SuppressWarnings("ClassCanBeRecord")
final class FactoryRegister {

    private final GitRunner runner;
    private final RefLookup refs;

    FactoryRegister(GitRunner runner) {
        this.runner = runner;
        this.refs = new RefLookup(runner);
    }

    /**
     * Lands a closing commit on the tip of {@code reading}: the branch and the register move to it
     * together, each under the value the reading gave — the register's "must not exist" for a
     * branch's first closing commit (design D23 rule 1 of harden-verification-integrity). The
     * register moves forward by construction: the commit's parent is the tip, and a reading that is
     * not at or above its register is refused before anything runs (rule 2).
     *
     * @param repo the clone, or a worktree of it; the ref store is shared
     * @param taskId the tracker's original taskId
     * @param commit the closing commit, already an object in the clone, its parent the reading's tip
     * @param reading the pair the commit was built on
     * @param judged the judgement of the range above the register, made for {@code reading}
     * @return the transaction's result; a non-zero exit moved neither ref
     * @throws IllegalStateException if {@code judged} was not made for {@code reading}, the pair takes
     *     no closing commit, or the range was refused; nothing ran then
     */
    GitCommandResult close(Path repo, String taskId, String commit, RegisterReading reading, JudgedRange judged) {
        Optional<String> register = judged.expectedRegister(reading);
        return runner.run(
                repo,
                new RefTransaction(List.of(
                        new RefTransaction.Update(TaskBranchRefs.head(taskId), commit, reading.tip()),
                        RefTransaction.move(
                                register, FactoryRegisterRefs.of(taskId).name(), commit))));
    }

    /**
     * Moves the task branch alone from the tip of {@code reading} to {@code commit} — an admitted
     * gnome range, which is no closing commit, so the register stays where it is; the transaction
     * verifies it unmoved, so an admission that lost its reading of the register moves nothing.
     *
     * @return the transaction's result; a non-zero exit left the branch where it was
     * @throws IllegalStateException if the reading is not at or above its register
     */
    GitCommandResult advance(Path repo, String taskId, String commit, RegisterReading reading) {
        String register = reading.registered()
                .filter(ignored -> reading.relation() instanceof TipRelation.AtRegister
                        || reading.relation() instanceof TipRelation.AboveRegister)
                .map(RegisteredCommit::id)
                .orElseThrow(() -> new IllegalStateException("a gnome range is admitted only above a register: "
                        + JudgedRange.describe(reading).forLog()));
        return runner.run(
                repo,
                new RefTransaction(List.of(
                        new RefTransaction.Update(TaskBranchRefs.head(taskId), commit, reading.tip()),
                        new RefTransaction.Update(FactoryRegisterRefs.of(taskId).name(), register, register))));
    }

    /**
     * Moves the task branch from the tip of {@code local} to origin's observed tip; the register by
     * the six arms of design D24 ({@link OriginRegisterArms#adopting}): forward to origin's under the
     * clone's own as the expected value, kept, or — a diverged line discarded under a tenure, with
     * no register at origin — deleted. Both refs under the values the reading gave.
     *
     * @param repo the clone, or a worktree of it
     * @param taskId the tracker's original taskId
     * @param local the clone's pair, one reading ({@link FactoryRegisterRead#at})
     * @param origin origin's pair as this touchpoint's own fetch observed it
     * @param relation {@code BEHIND}; {@code AHEAD}, a foreign range the caller's {@link
     *     ForeignRangeRetreat} gave up under a tenure; or {@code DIVERGED} under a tenure the caller
     *     verified
     * @return the transaction's result; a non-zero exit moved neither ref
     */
    GitCommandResult adopt(
            Path repo,
            String taskId,
            RegisterReading local,
            OriginObservation.Observed origin,
            DivergenceOutcome relation) {
        List<RefTransaction.Update> updates = new ArrayList<>();
        updates.add(new RefTransaction.Update(TaskBranchRefs.head(taskId), origin.tip(), local.tip()));
        OriginRegisterArms.adopting(
                        taskId,
                        local.registered().map(RegisteredCommit::id),
                        origin,
                        relation,
                        (ancestor, descendant) -> isAncestor(repo, ancestor, descendant))
                .ifPresent(updates::add);
        return runner.run(repo, new RefTransaction(updates));
    }

    /**
     * Deletes the clone's fetched copy of origin's register, under the value it was read at — the
     * touchpoint fetch's step when origin answered that it carries no register (design D24), so a
     * copy an earlier fetch left never outlives origin's own.
     *
     * @return the transaction's result, or a zero-exit result when the clone held no copy
     * @throws com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException if the clone could
     *     not say whether it holds a copy; nothing ran then
     */
    GitCommandResult dropFetchedCopy(Path repo, String taskId) {
        String copy = FactoryRegisterRefs.of(taskId).trackingName();
        Optional<String> held = refs.id(repo, copy);
        if (held.isEmpty()) {
            return GitCommandResult.of(0, "", "");
        }
        return runner.run(repo, new RefTransaction(List.of(RefTransaction.Update.deletion(copy, held.get()))));
    }

    /**
     * Moves the clone's register from {@code localRegister} to origin's {@code originRegister} while
     * {@code localRef} stays at {@code localTip}, in one transaction: the branch is verified unmoved,
     * the register compared-and-swapped. The caller has decided the move goes forward ({@code
     * localRegister} absent or an ancestor of origin's); this method writes, it does not decide.
     *
     * @param repo the clone, or a worktree of it
     * @param taskId the tracker's original taskId
     * @param localRef the local task branch's full ref name
     * @param localTip the local tip the decision was made on, verified unmoved
     * @param localRegister the clone's register the decision was made on, or {@code null} when the
     *     clone held none — then the register must still not exist
     * @param originRegister origin's register, the register's new value
     * @return the transaction's result; a non-zero exit moved nothing
     */
    GitCommandResult follow(
            Path repo,
            String taskId,
            String localRef,
            String localTip,
            @Nullable String localRegister,
            String originRegister) {
        return runner.run(
                repo,
                new RefTransaction(List.of(
                        new RefTransaction.Update(localRef, localTip, localTip),
                        RefTransaction.move(
                                Optional.ofNullable(localRegister),
                                FactoryRegisterRefs.of(taskId).name(),
                                originRegister))));
    }

    /**
     * Creates the head of {@code taskId}'s branch at the tip of {@code seen} if it does not exist — a
     * compare-and-swap on absence, git's {@code create} (design D9 of
     * fix-terminal-receipt-convergence). The register is not moved. The same transaction verifies
     * that it is still the one the location carries, or still absent when the location carries none
     * (design D4 of fix-torn-pair-read).
     *
     * @param repo the clone, or a worktree of it
     * @param taskId the tracker's original taskId
     * @param seen the pair the location is read at, taken whole and read again by nobody
     * @return the transaction's result; a non-zero exit created nothing
     */
    GitCommandResult createHead(Path repo, String taskId, BranchLocation.OriginRead.Observed seen) {
        String name = FactoryRegisterRefs.of(taskId).name();
        RefTransaction.Verification register = seen.register()
                .<RefTransaction.Verification>map(commit -> new RefTransaction.Verification.Names(name, commit))
                .orElseGet(() -> new RefTransaction.Verification.Absent(name, seen.tip()));
        return runner.run(
                repo,
                new RefTransaction(
                        List.of(RefTransaction.creation(TaskBranchRefs.head(taskId), seen.tip())), List.of(register)));
    }

    // GitReadGate.answered: an interrupted merge-base would otherwise answer "not an ancestor" for a
    // pair it never compared.
    private boolean isAncestor(Path repo, String ancestor, String descendant) {
        return GitReadGate.answered(
                                ancestor,
                                "merge-base",
                                runner.run(repo, "merge-base", "--is-ancestor", ancestor, descendant))
                        .exitCode()
                == 0;
    }
}
