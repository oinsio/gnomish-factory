package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.PendingSignal
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskRun
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant

/**
 * Shared inputs of the two mechanics checkpoint specs (FR3, FR7 of make-checkpoint-gate-durable):
 * a pinned pipeline whose first stage is {@code manual}, and a state held at that stage's gate with
 * the passing round still in its history.
 */
final class CheckpointMechanicsFixtures {

    private CheckpointMechanicsFixtures() {}

    /** {@code build} (manual) then {@code test} (auto): the gate after {@code build} opens onto {@code test}, unless a rule says otherwise. */
    static PipelineDefinition gatedPipeline(TransitionRule... rulesOfBuild) {
        new PipelineDefinition('1', new AutonomyLimits(3), [
            stage('build', AdvancementMode.MANUAL, rulesOfBuild.toList()),
            stage('test', AdvancementMode.AUTO)
        ])
    }

    /** A state held at the gate of {@code stage}, its passing round recorded. */
    static TaskState gatedAt(String stage) {
        def passed = AttemptRecords.of(0, AttemptRecord.Result.PASSED, Instant.EPOCH, [], ExecutorUsage.none(),
        [], Stop.none())
        StartStates.inFirstVisit(new Position.AwaitingApproval(stage), 1, [passed], UsageSnapshot.EMPTY, ExecutorVersions.none())
    }

    /** {@link #gatedAt} whose passing round gave a signal the gate holds; {@link #gatedPipeline} has no rule for it. */
    static TaskState gatedWithSignal(String stage) {
        def gated = gatedAt(stage)
        new TaskState(gated.position(), gated.visit(), gated.attemptsUsed(), gated.attempts(), gated.totals(),
                gated.executorVersions(), gated.pendingPolls(), gated.consultsUsed(), gated.transitions(),
                Optional.of(new PendingSignal(new Signal('needs-revision'), SignalSource.STAGE, [])), Optional.empty())
    }

    /** The run a tip records at {@code state}: the checkpoint of {@code build} parked, its tracker write owed. */
    static TaskRun runAt(TaskState state) {
        new TaskRun(context(), state, new RecordedOutcome.Paused('build'), null, true)
    }

    static TaskContext context() {
        new TaskContext('PROJ-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), [])
    }

    private static StageDefinition stage(String name, AdvancementMode mode, List<TransitionRule> rules = []) {
        new StageDefinition(name, 'purpose', [], [], new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
        'instructions.md', [], new AutonomyLimits(1), mode, false, null, rules, Optional.empty())
    }
}
