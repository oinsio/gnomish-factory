package com.github.oinsio.gnomish.app.killpoint

import static com.github.oinsio.gnomish.app.GateReplies.law
import static com.github.oinsio.gnomish.app.GateReplies.pendingRuleGone

import com.github.oinsio.gnomish.adapter.tracker.inmemory.CorrespondenceEntry
import com.github.oinsio.gnomish.app.BranchHistory
import com.github.oinsio.gnomish.app.GateSignals
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import java.nio.file.Path
import java.time.Instant

/**
 * A gate of {@code GateReplies.law()} parked for its human and returned through the tracker, as the flow
 * specs of a reply at a gate share it (tasks 7.5 and 7.5a of add-signal-transitions): the world of one
 * medium, the branch as origin holds it, and the human's replies and return.
 */
trait GateReturns implements TakeKillPointWorlds {

    TakeKillPointWorld world
    BranchHistory history
    String parked

    /** The world of one medium, whose claimed task has run nothing yet. */
    void freshWorld(Path root, String medium) {
        world = medium == 'host' ? takeHostWorld(root.resolve('w'), law()) : takeContainerWorld(root.resolve('w'), law())
        history = new BranchHistory(world.repoDir.resolveSibling('origin.git'), world.taskId)
    }

    /** The world of one medium whose round of {@code build} left {@code gated}, killed before any park. */
    void worldAt(Path root, String medium, TaskState gated) {
        freshWorld(root, medium)
        world.roundCommit(gated)
    }

    /** A checkpoint of {@code build} delivered to the tracker, waiting for its human. */
    void checkpoint(Path root, String medium, TaskState gated) {
        worldAt(root, medium, gated)
        parkedAtCheckpoint()
    }

    /** The checkpoint park of the world {@link #worldAt} built, delivered to the tracker. */
    void parkedAtCheckpoint() {
        world.store.apply(world.taskId, new RunCommand.End(new RecordedOutcome.Paused('build'), TrackerWrite.OWED))
        world.tracker.park(world.ref, ParkReason.CHECKPOINT, 'stopped for a human')
        world.store.confirmTerminalWrite(world.taskId)
        parked = history.tip()
    }

    /** The checkpoint whose pending rule the operator then removed, returned once with no reply when {@code asMismatch}. */
    void goneGate(Path root, String medium, boolean asMismatch) {
        checkpoint(root, medium, GateSignals.passed())
        world.secondUnderLaw.call(pendingRuleGone())
        if (asMismatch) {
            returnedWith()
            assert parkReason() == ParkReason.INFRA
            parked = history.tip()
        }
    }

    /** The human posts {@code replies} in order, moves the task back to ready, and another instance takes it. */
    void returnedWith(String... replies) {
        replies.eachWithIndex { String text, int i ->
            world.trackerHarness.reply(world.ref, text, Instant.parse('2026-12-28T00:00:00Z').plusSeconds(i))
        }
        world.trackerHarness.returnToReady(world.ref)
        world.takeAsSecondInstance()
    }

    List<String> parkReports() {
        world.trackerHarness.thread(world.ref).findAll {
            it.kind() == CorrespondenceEntry.Kind.PARK
        }*.text()
    }

    ParkReason parkReason() {
        (world.tracker.fetchTask(world.ref).state() as TrackerTaskState.AwaitingHuman).reason()
    }

    List<String> pendingReplies() {
        world.tracker.collectDecisions(world.ref)*.body()
    }
}
