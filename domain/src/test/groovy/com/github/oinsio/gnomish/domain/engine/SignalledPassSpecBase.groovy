package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.CheckRouting
import com.github.oinsio.gnomish.domain.engine.fake.FakeWorkspace
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryAttemptPersistence
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedCheckRounds
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedExecutor
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.port.RoundIdentity
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageExit
import com.github.oinsio.gnomish.domain.pipeline.TransitionLimits
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * A run of the engine over scripted rounds that pass and may give a signal, for the specs of the
 * signalled pass (FR5, FR6 of add-signal-transitions): the laws, the script and what the run did.
 */
abstract class SignalledPassSpecBase extends Specification {


    static final AutonomyLimits LIMITS = new AutonomyLimits(3)
    static final TaskContext CONTEXT = new TaskContext('TASK-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), [])
    static final Signal NEEDS_REVISION = new Signal('needs-revision')

    def executor = new ScriptedExecutor()
    def checks = new ScriptedCheckRounds()
    def persistence = new InMemoryAttemptPersistence()
    def listener = new RecordingEventListener()
    def ports = new EnginePorts(CheckRouting.of(executor, checks, checks, checks), listener, persistence,
    VirtualTimeEquipment.create(), RoundIdentity.inPlace())

    static StageDefinition stage(String name, Map<String, String> goTo = [:], AdvancementMode mode = AdvancementMode.AUTO, StageExit exit = null) {
        def rules = goTo.collect { signal, target ->
            new TransitionRule(new Signal(signal), target, [SignalSource.STAGE] as Set, OptionalInt.empty(), Optional.empty())
        }
        new StageDefinition(name, 'purpose', [], [], new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
        'instructions.md', [
            VerifyChecks.builtin('files_exist', [:])
        ], LIMITS, mode, false, null, rules, Optional.ofNullable(exit))
    }

    static PipelineDefinition law(List<StageDefinition> mainLine, List<StageDefinition> side = [], TransitionLimits limits = TransitionLimits.DEFAULTS) {
        new PipelineDefinition('1', LIMITS, mainLine, null, [], [], side, limits)
    }

    static final PipelineDefinition LAW = law([
        stage('implement'),
        stage('review', ['needs-revision': 'implement'])
    ])

    void passes(String... signals) {
        signals.each { signal ->
            executor.scripted << new ExecutionResult(new ExecutionResult.Completed(),
            signal == null ? null : new ExecutionResult.SignalReply(UntrustedText.subprocess(signal), []),
            ExecutorUsage.none(), new ToolTrace(new AttemptKey('TASK-1', 'any', 0), []), [])
            checks.scripted << new Verdict.Pass(null, [])
        }
    }

    TaskOutcome run(PipelineDefinition definition, TaskState from = TaskState.atStart(definition)) {
        new Engine().run(definition, CONTEXT, from, new FakeWorkspace(), ports)
    }

    List<String> stagesRun() {
        executor.requests*.stage()*.name()
    }

    List<EngineEvent.TransitionTaken> taken() {
        listener.events.findAll { it instanceof EngineEvent.TransitionTaken }
    }

    List<EngineEvent.TransitionRefused> refused() {
        listener.events.findAll { it instanceof EngineEvent.TransitionRefused }
    }
}
