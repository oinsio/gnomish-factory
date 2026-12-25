package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.adapter.git.FactoryRegisterRead.RegisterReading;
import com.github.oinsio.gnomish.gitobjects.CommitMetadata;
import com.github.oinsio.gnomish.gitobjects.CommitRequest;
import com.github.oinsio.gnomish.gitobjects.GitObjects;
import com.github.oinsio.gnomish.gitobjects.ObjectId;
import com.github.oinsio.gnomish.gitobjects.TreeEdit;
import java.util.List;
import java.util.Optional;

/**
 * The bare-object half of the pair's one owner (design D23 of harden-verification-integrity; its
 * subprocess half is {@link FactoryRegister}): the one place a {@link CommitRequest} is built, so
 * every closing commit written over objects moves the task branch and its register in one ref
 * transaction, each under the expected value one {@link RegisterReading} gave. The commit stands on
 * the reading's tip (design D22 rule 1), and the register moves over the range above it only with a
 * {@link JudgedRange} made for that reading (D26).
 *
 * <p>Its writers: the lifecycle commits ({@link TaskLifecycleCommitWriter}, with their callers in
 * {@link GitObjectsTaskRepository} and {@link GitObjectsTerminalCommits}), the commits on the
 * registered commit ({@link RegisteredCommitWrite}), and the salvage ({@link SalvageImport}).
 *
 * <p>Implements FR17, FR18, FR19 of harden-verification-integrity.
 *
 * @param gitObjects the bare-object facade over the clone's {@code .git}
 */
record PairCommitWrite(GitObjects gitObjects) {

    /**
     * What a closing commit carries besides its parent.
     *
     * @param edits the tree edits, over the parent's tree or {@code tree}
     * @param metadata the author, committer and message
     * @param tree a tree already in the store to start from, or empty for the parent's
     */
    record Draft(List<TreeEdit> edits, CommitMetadata metadata, Optional<ObjectId> tree) {

        Draft {
            edits = List.copyOf(edits);
        }

        static Draft of(List<TreeEdit> edits, CommitMetadata metadata) {
            return new Draft(edits, metadata, Optional.empty());
        }
    }

    /**
     * Lands {@code draft} on the tip of {@code reading}, the register moving with it.
     *
     * @return the commit this write created, which both refs named when its transaction ended
     * @throws IllegalStateException if {@code judged} was not made for {@code reading}, the pair takes
     *     no closing commit, or the range was refused; nothing moved then
     * @throws com.github.oinsio.gnomish.gitobjects.StaleTipException if either ref moved since the
     *     reading; nothing moved then
     */
    ObjectId land(String taskId, Draft draft, RegisterReading reading, JudgedRange judged) {
        return commit(taskId, draft, reading, judged.expectedRegister(reading));
    }

    /**
     * As {@link #land}, a refused range accepted: the task's {@code Aborted} outcome alone.
     *
     * @return the commit this write created, as {@link #land} returns it
     */
    ObjectId landAbort(String taskId, Draft draft, RegisterReading reading, JudgedRange judged) {
        return commit(taskId, draft, reading, judged.expectedRegisterOfAbort(reading));
    }

    /**
     * A branch's first closing commit, on {@code base}: the branch and its register both must not
     * exist yet, so there is no pair to read and no range to judge.
     *
     * @return the commit this write created, as {@link #land} returns it
     */
    ObjectId createFirst(String taskId, ObjectId base, Draft draft) {
        return gitObjects.commit(request(taskId, Optional.empty(), base, draft, Optional.empty()));
    }

    private ObjectId commit(String taskId, Draft draft, RegisterReading reading, Optional<String> register) {
        ObjectId tip = ObjectId.of(reading.tip());
        return gitObjects.commit(request(taskId, Optional.of(tip), tip, draft, register.map(ObjectId::of)));
    }

    private static CommitRequest request(
            String taskId, Optional<ObjectId> expectedTip, ObjectId parent, Draft draft, Optional<ObjectId> register) {
        return new CommitRequest(
                TaskBranchRefs.head(taskId),
                expectedTip,
                parent,
                draft.edits(),
                draft.metadata(),
                new CommitRequest.Alongside(FactoryRegisterRefs.of(taskId).name(), register),
                draft.tree());
    }
}
