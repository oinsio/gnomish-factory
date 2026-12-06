package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.domain.branch.EnvelopePaths;
import com.github.oinsio.gnomish.gitobjects.GitObjects;
import com.github.oinsio.gnomish.gitobjects.ObjectId;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.Arrays;

/**
 * The harvest-boundary integrity check for a sandboxed round's own <b>pending commit</b> (design D21
 * of migrate-verify-to-executor-contract), the one factory commit still made inside a box: a pending
 * round's box keeps running, so its {@code HEAD} must follow the commit ({@link InBoxPendingCommit}).
 * The admission ({@link HarvestAdmission}, FR23) is factory-side too, and judges the range above the
 * register by its subjects, parents and state-directory paths; this one judges the content of the
 * commit the factory itself asked the box for, before the admission may move the branch to it.
 *
 * <ul>
 *   <li><b>parent-check</b> — the round's last registered commit must be the harvested commit's
 *       <em>only</em> parent; a commit inserted inside the box (a daemon, a gnome that kept running)
 *       aborts the round, and so does a second parent, which an in-box {@code MERGE_HEAD} could
 *       otherwise attach to carry unreviewed history onto the branch;
 *   <li><b>read-back</b> — the harvested {@code state.json} must be byte-identical to what the
 *       factory wrote into the box.
 * </ul>
 *
 * <p>The round's state commit and a check's pending commit are no longer judged here: they are built
 * from objects in the factory clone, never in a box (design D19 of harden-verification-integrity).
 *
 * <p>Both reads are bare-object reads against the factory clone ({@link GitObjects}): no checkout
 * and no hooks, so nothing authored inside the environment is executed in order to judge it. Every
 * mismatch throws {@link RoundBoundaryViolationException}, which the engine turns into {@code
 * Aborted} while the branch keeps the evidence.
 *
 * <p>Implements FR22 of add-sandbox-core; FR20 of migrate-verify-to-executor-contract.
 */
final class HarvestedStateCommitCheck {

    private final GitObjects gitObjects;

    /**
     * @param gitObjects the bare-object facade opened against the factory clone the harvest
     *     landed in; never null
     */
    HarvestedStateCommitCheck(GitObjects gitObjects) {
        this.gitObjects = gitObjects;
    }

    /**
     * The parent-check and the {@code state.json} read-back of a harvested pending commit.
     *
     * @param taskId the task being checked, for the violation message
     * @param tip the harvested pending commit
     * @param expectedParent the round's last registered commit, the only permitted parent
     * @param stateBytes the {@code state.json} bytes the factory wrote into the box
     * @throws RoundBoundaryViolationException if the parent is wrong, unreadable or not the only
     *     one, or if the harvested {@code state.json} differs from what the factory wrote
     */
    void verifyPending(String taskId, String tip, String expectedParent, byte[] stateBytes) {
        verifyParent(taskId, tip, expectedParent);
        readBack(taskId, gitObjects.resolveRef(tip).orElseThrow(), EnvelopePaths.STATE_JSON_PATH, stateBytes);
    }

    private void verifyParent(String taskId, String tip, String expectedParent) {
        String parent = gitObjects
                .resolveRef(tip + "^")
                .map(ObjectId::hex)
                .orElseThrow(() -> new RoundBoundaryViolationException(
                        taskId, UntrustedText.factory("harvested commit " + tip + " has no readable parent")));
        if (!parent.equals(expectedParent)) {
            throw new RoundBoundaryViolationException(
                    taskId,
                    UntrustedText.factory("harvested commit's parent " + parent
                            + " is not the round's last registered commit " + expectedParent
                            + " (a commit was inserted inside the environment)"));
        }
        // "The parent", singular (FR22): git commits whatever MERGE_HEAD names as a second parent,
        // so a first parent that matches is not yet proof that nothing else was attached in-box.
        if (gitObjects.resolveRef(tip + "^2").isPresent()) {
            throw new RoundBoundaryViolationException(
                    taskId,
                    UntrustedText.factory("harvested commit " + tip + " has a second parent besides the"
                            + " round's last registered commit (history was merged in inside the environment)"));
        }
    }

    private void readBack(String taskId, ObjectId tip, String path, byte[] written) {
        byte[] harvested;
        try {
            // Cap = written length + 1: byte-identical content fits exactly, and any longer in-box
            // replacement trips GitObjects' cap, which throws rather than truncating — so it aborts
            // through the catch below instead of the comparison silently passing on a prefix.
            harvested = gitObjects.readBlob(tip, path, written.length + 1L);
        } catch (RuntimeException e) {
            // The throwable is interpolated raw, so the sentence keeps the family of what it
            // quotes rather than claiming to be factory prose (design D3 of type-untrusted-text).
            throw new RoundBoundaryViolationException(
                    taskId, UntrustedText.subprocess("read-back of " + path + " failed: " + e));
        }
        if (!Arrays.equals(harvested, written)) {
            throw new RoundBoundaryViolationException(
                    taskId,
                    UntrustedText.factory(
                            path + " harvested from the environment differs from what the factory wrote (in-box"
                                    + " tampering)"));
        }
    }
}
