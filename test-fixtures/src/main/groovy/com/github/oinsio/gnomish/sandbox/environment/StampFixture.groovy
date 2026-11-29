package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.port.tracker.InstanceId
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch

/**
 * A run's {@link RunOwnership} for specs that build a box or a creation command directly (design
 * D14 as amended of harden-verification-integrity): one fixed instance id and, for a {@code
 * tracked} run, a tenure book that holds one fixed epoch for every task — the state a claimed task
 * is in. A spec whose subject is the refusal of a claimless tracked creation builds its own
 * ownership over the empty source.
 *
 * <p>The stamps themselves come from the production {@link RunOwnership#stampFor}, never from a
 * constructor of the fixture's own (`testing.md`, "Fixtures assemble through production owners").
 */
final class StampFixture {

    /** The instance every fixture ownership stamps. */
    static final InstanceId INSTANCE = new InstanceId('proj-test-instance', 'stamp1')

    /** The epoch the fixture's tenure book holds for every task. */
    static final ClaimEpoch EPOCH = new ClaimEpoch(7L)

    /** A tenure book that holds {@link #EPOCH} for every task. */
    static final ClaimEpochSource HELD = { String taskId ->
        Optional.of(EPOCH)
    } as ClaimEpochSource

    private StampFixture() {
    }

    /** A {@code tracked} run of {@code taskId} under {@code projectId}, its book holding {@link #EPOCH}. */
    static RunOwnership tracked(String projectId = 'proj-1', String taskId = 'k1') {
        RunOwnership.of(OwnershipMode.TRACKED, projectId, INSTANCE, taskId, HELD)
    }

    /**
     * A {@code manual} run under {@code projectId}. A manual run reads no tenure book
     * ({@code RunOwnershipSpec} pins it), so the book handed here is never asked.
     */
    static RunOwnership manual(String projectId = 'proj-1') {
        RunOwnership.of(OwnershipMode.MANUAL, projectId, INSTANCE, 'run', HELD)
    }

    /** A run of {@code mode} under {@code projectId}, as {@link #tracked} or {@link #manual}. */
    static RunOwnership of(OwnershipMode mode, String projectId = 'proj-1') {
        mode == OwnershipMode.TRACKED ? tracked(projectId) : manual(projectId)
    }

    /** The stamp {@code ownership} gives an object of {@code role} created for {@code box}. */
    static BoxStamp stamp(BoxName box, ObjectRole role, RunOwnership ownership = tracked()) {
        ownership.stampFor(box, role)
    }

    /** The stamp of one of {@code box}'s own objects — its container, volume or network. */
    static BoxStamp box(BoxName box, RunOwnership ownership = tracked()) {
        ownership.stampFor(box, box.role())
    }

    /** The stamp of {@code box}'s egress guard. */
    static BoxStamp guard(BoxName box, RunOwnership ownership = tracked()) {
        ownership.stampFor(box, ObjectRole.GUARD)
    }

    /** The stamp of {@code box}'s seed helper. */
    static BoxStamp seedHelper(BoxName box, RunOwnership ownership = tracked()) {
        ownership.stampFor(box, ObjectRole.SEED_HELPER)
    }

    /** The stamp of the git-floor probe asked for {@code box}. */
    static BoxStamp probe(BoxName box, RunOwnership ownership = tracked()) {
        ownership.stampFor(box, ObjectRole.PROBE)
    }
}
