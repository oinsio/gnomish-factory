package com.github.oinsio.gnomish.app.killpoint

import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.adapter.git.HostRoundPersistence
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper
import com.github.oinsio.gnomish.app.DecisionLog
import com.github.oinsio.gnomish.app.port.LifecycleEvents
import com.github.oinsio.gnomish.app.take.AdvisoryNote
import com.github.oinsio.gnomish.app.workspace.DirectoryWorkspace
import com.github.oinsio.gnomish.domain.engine.*
import com.github.oinsio.gnomish.domain.engine.ConsultOption
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.CheckRouting
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedCheckRounds
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.port.AttemptDelivery
import com.github.oinsio.gnomish.domain.engine.port.DecisionRound
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskProbe
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.engine.port.VerifyChainEnd
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.untrustedtext.UntrustedText

/**
 * The pickup of the {@link ArbiterKillPoints} rows, host medium, and what it saw and did: the
 * engine's resume from the tip as the take continuation hands it the recorded state and the
 * branch's decisions (NFR-R1 of add-decision-arbiter, design D12 as amended 2026-12-07). The real
 * {@link Engine} runs over the host's real round persistence; the gnome is scripted to ask until a
 * decision is in its context; the arbiter's consult decides, and its decision append is the task's
 * real one, as {@code ConsultRound#record} appends it through the run's {@link DecisionLog}, announced by
 * {@link #note}; {@link #redrive} runs before the engine, as the take's loaded-branch routes do. A tip that already records an outcome is the
 * park's or the finish's owner's ({@link GateKillPoints}), so the pickup leaves it alone.
 *
 * <p>Reset with each world, so no kill window inherits another's tally.
 */
final class ArbiterResumePickup {

    /** The shape the pickup found, or {@code null} before it ran on an unsettled tip. */
    String frozen

    /** Consults the pickup issued. */
    int consults

    /** Gnome rounds the pickup ran. */
    int gnomeRounds

    /** The states of the runs the pickup's decision commits applied. */
    final List<TaskState> resets = []

    /** The engine's outcome of the pickup. */
    TaskOutcome outcome

    /**
     * How a recorded decision is announced: nothing by default; the advisory note's row (task 6.1 of
     * add-decision-arbiter) hands the real note over the world's tracker.
     */
    AdvisoryNote note = AdvisoryNote.NONE

    /**
     * What the take does before the engine resumes, given the world: nothing by default; the advisory
     * note's row hands the note's re-drive (D12 step 5).
     */
    Closure redrive

    /** The worktree HEAD right after each decision append of this world: the decision commits. */
    final List<String> decisionCommits = []

    /**
     * For each decision the pickup applied, whether the run the write answered with is the run its
     * decision commit records: the state and the context at the tip right after the commit (D17).
     */
    final List<Boolean> appliedAsRecorded = []

    /** The decisions in the context of each gnome round the pickup ran, in order. */
    final List<List<Decision>> roundDecisions = []

    /** Forgets the previous world's pickup. */
    void reset() {
        frozen = null
        consults = 0
        gnomeRounds = 0
        resets.clear()
        outcome = null
        decisionCommits.clear()
        appliedAsRecorded.clear()
        roundDecisions.clear()
    }

    /**
     * Applies an arbiter's decision through the world's store and notes the commit it made on the
     * worktree: the lifecycle port of the run's medium, as the run's decision log applies it.
     */
    RunChange append(TakeKillPointWorld world, Decision decision, PipelineDefinition definition = RuleFreeLaw.DEFINITION) {
        def change = world.store.apply(world.taskId, new RunCommand.ArbiterDecided(decision, definition))
        decisionCommits << world.gitOutput(world.worktree, 'rev-parse', 'HEAD').trim()
        change
    }

    /**
     * The engine's resume from the tip: the recorded state and the branch's decisions, the real
     * engine over the host's round persistence, and the outcome recorded as the take records it.
     */
    void run(TakeKillPointWorld world) {
        if (world.tipTask().outcome() != null) {
            return
        }
        frozen = world.shape()
        redrive?.call(world)
        def persistence = HostRoundPersistence.over(new GitProcessRunner(), world.worktree, world.taskId, world.epochs)
        def gnome = { StageExecutor.Request request ->
            gnomeRounds++
            roundDecisions << request.context().decisions()
            def trace = new ToolTrace(new AttemptKey(world.taskId, ArbiterKillPoints.STAGE, request.attempt()), [])
            request.context().decisions().isEmpty()
                    ? ExecutionResult.decisionNeeded(ArbiterKillPoints.REQUEST.question(), ArbiterKillPoints.REQUEST.options().gnome(), ExecutorUsage.none(), trace, [])
                    : ExecutionResult.completed(ExecutorUsage.none(), trace, [])
        } as StageExecutor
        def arbiter = new DecisionRound() {
                    @Override
                    ConsultOutcome consult(StageExecutor.Request round, Stop.DecisionNeeded request) {
                        consults++
                        new ConsultOutcome.Decided(new ConsultOption.Gnome(UntrustedText.agent('keep it')), UntrustedText.agent('rule 1'), ExecutorUsage.none(), [])
                    }

                    @Override
                    TaskRun record(String taskId, Decision decision, PipelineDefinition definition) {
                        // The run's decision log over the store: the decision commit, then its
                        // announcement (D9, D12), the run continuing from what the commit records (D17).
                        def events = { String id, RunCommand command ->
                            def decided = command as RunCommand.ArbiterDecided
                            append(world, decided.decision(), decided.definition())
                        } as LifecycleEvents
                        def applied = new DecisionLog(events, note).record(taskId, decision, definition)
                        resets << applied.state()
                        appliedAsRecorded << (applied.state() == world.tipState()
                                && applied.context() == TaskJsonMapper.fromDto(world.tipTask()).context())
                        // The next round opens on the decision commit, as the run's round source opens it.
                        persistence.openRound()
                        applied
                    }
                }
        def clock = new VirtualClock(ArbiterKillPoints.AT)
        def ports = new EnginePorts(CheckRouting.of(gnome, new ScriptedCheckRounds(), new ScriptedCheckRounds(), new ScriptedCheckRounds()),
                new RecordingEventListener(), persistence, VirtualTimeEquipment.on(clock), AttemptDelivery.assumedDelivered(),
                DescribedExecutors.none(), persistence.rounds, PendingBounds.DEFAULTS, VerifyChainEnd.unscoped(),
                RuntimeDiskProbe.noRuntime(), arbiter)
        def context = TaskJsonMapper.fromDto(world.tipTask()).context()
        outcome = new Engine().run(world.definition, context, world.tipState(), new DirectoryWorkspace(world.worktree), ports)
        world.store.apply(world.taskId, new RunCommand.End(RecordedOutcome.of(outcome), TrackerWrite.OWED))
    }
}
