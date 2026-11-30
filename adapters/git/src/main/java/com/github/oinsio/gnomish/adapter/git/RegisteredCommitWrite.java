package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource;
import com.github.oinsio.gnomish.gitobjects.CommitMetadata;
import com.github.oinsio.gnomish.gitobjects.CommitRequest;
import com.github.oinsio.gnomish.gitobjects.GitObjects;
import com.github.oinsio.gnomish.gitobjects.ObjectId;
import com.github.oinsio.gnomish.gitobjects.TreeEdit;
import java.time.InstantSource;
import java.util.List;
import java.util.Optional;

/**
 * A factory commit of a round's record built from objects on the round's last registered commit
 * (design D21 of migrate-verify-to-executor-contract; design D19 of harden-verification-integrity):
 * the tree is the registered commit's with the factory's own blobs replaced, the only parent is that
 * commit, and the branch and the factory register move to it in one ref transaction under a
 * compare-and-swap on it. Nothing in a working copy or a box is read: whatever a process there staged
 * or committed cannot enter the commit, and a branch that moved since the round's last registered
 * commit refuses the write rather than being overwritten.
 *
 * <p>Its writers: a pending commit of either medium's check entry and of the host's round entry
 * ({@link HostPendingCommit}), a sandboxed round's state commit ({@link
 * EnvironmentAttemptPersistence}), and the salvage commit of a box, built on the tree the factory
 * merged from the box's content ({@link SalvageImport}, {@link #landTree}; design D21 of
 * harden-verification-integrity). No lock is taken before the decision ({@code lock-scope.md},
 * "Writers from different processes"): the objects are written with none, and the ref transaction is
 * the first and only lock two writers share.
 *
 * <p>Implements FR20 of migrate-verify-to-executor-contract; FR8, FR17 of
 * harden-verification-integrity.
 *
 * @param gitObjects the bare-object facade over the clone's {@code .git}
 * @param epochs the tenure the commit is stamped with
 * @param clock the time the commit carries
 */
record RegisteredCommitWrite(GitObjects gitObjects, ClaimEpochSource epochs, InstantSource clock) {

    /**
     * Lands the commit on {@code registered}.
     *
     * @param taskId the task whose branch and register move
     * @param subject the commit's subject, stamped with the tenure's claim epoch
     * @param registered the round's last registered commit: the parent and the compare-and-swap's
     *     expectation
     * @param edits the factory's own blobs, replacing the registered commit's at their paths
     * @return the commit that landed
     * @throws RuntimeException if git could not build the commit or move the refs (the branch moved
     *     since {@code registered}, among others); nothing moved then
     */
    String land(String taskId, String subject, String registered, List<TreeEdit> edits) {
        return gitObjects
                .commit(request(taskId, stamped(taskId, subject), registered, edits))
                .hex();
    }

    /**
     * Lands a commit whose tree is {@code tree}, a tree already in the clone's object store, on
     * {@code registered} — the salvage commit of a box (design D21 of harden-verification-integrity).
     * The message carries {@code trailer} in the same trailer block as the claim epoch.
     *
     * @param taskId the task whose branch and register move
     * @param subject the commit's subject
     * @param trailer one {@code Key: value} trailer line the commit carries besides the epoch's
     * @param registered the register: the only parent and the compare-and-swap's expectation
     * @param tree the commit's whole tree
     * @throws RuntimeException if git could not build the commit or move the refs (the branch moved
     *     since {@code registered}, among others); nothing moved then
     */
    void landTree(String taskId, String subject, String trailer, String registered, String tree) {
        // Void: the import reads what landed from the branch, never from a returned id.
        String stamped = stamped(taskId, subject);
        String message = stamped + (stamped.contains("\n\n") ? "\n" : "\n\n") + trailer;
        gitObjects.commit(request(taskId, message, registered, List.of()).onTree(ObjectId.of(tree)));
    }

    private String stamped(String taskId, String subject) {
        return ClaimEpochTrailer.stamp(subject, epochs.epochFor(taskId).orElse(null));
    }

    private CommitRequest request(String taskId, String message, String registered, List<TreeEdit> edits) {
        ObjectId parent = ObjectId.of(registered);
        var metadata = new CommitMetadata(
                TaskLifecycleCommitWriter.FACTORY_IDENTITY,
                clock.instant(),
                TaskLifecycleCommitWriter.FACTORY_IDENTITY,
                clock.instant(),
                message);
        return new CommitRequest(TaskBranchRefs.head(taskId), Optional.of(parent), parent, edits, metadata)
                .alongside(FactoryRegisterRefs.of(taskId).name());
    }
}
