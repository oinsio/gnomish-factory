package com.github.oinsio.gnomish.adapter.git.state

import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.Engine
import com.github.oinsio.gnomish.domain.engine.EnginePorts
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.Verdict
import com.github.oinsio.gnomish.domain.engine.fake.CheckRouting
import com.github.oinsio.gnomish.domain.engine.fake.FakeWorkspace
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryAttemptPersistence
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedCheckRounds
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedExecutor
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualSleeper
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.port.RoundIdentity
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.testfixtures.JudgeChecks
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.time.Instant
import spock.lang.Specification

/**
 * Metric M4 of add-signal-transitions as a golden comparison: the reference run of add-stage-engine
 * (the story of {@code ReferenceRunSpec} in {@code :domain} — a decision escalation, a
 * decision-carrying resume, all four check types, a quality retry, a pending poll and a manual
 * gate, then the gate's approval) runs on a pipeline that declares no transition rule, and every
 * state it writes is mapped to its {@code state.json} text. The texts are compared byte for byte
 * with {@code state-golden/reference-run.state.jsonl}, which was written by the mapper as
 * model-task-run-aggregate left it, before task 4.1 of add-signal-transitions mapped the
 * transitions, the entry reason and the pending signal: a state with none of them writes exactly
 * the bytes it wrote before (NFR-R3).
 *
 * <p>One state per line, in the order the run writes them: the rounds of run 1, the decision
 * state, the pending writes and the rounds of run 2, and the approval.
 */
class StateReferenceRunGoldenSpec extends Specification {

    private static final String GOLDEN = '/state-golden/reference-run.state.jsonl'
    private static final def WORKSPACE = new FakeWorkspace()
    private static final def SECOND = Duration.ofSeconds(1)
    private static final def TIMEOUT = Duration.ofSeconds(60)

    private static StageDefinition stage(String name, AdvancementMode advancement, List<VerifyCheck> verify) {
        new StageDefinition(name, 'purpose', [], [],
        new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
        'instructions.md', verify, new AutonomyLimits(3), advancement)
    }

    /** The reference pipeline: design → build → ci → review (manual), no transition rule. */
    private static PipelineDefinition pipeline() {
        new PipelineDefinition('1', new AutonomyLimits(3), [
            stage('design', AdvancementMode.AUTO, [
                JudgeChecks.agent('criteria.md', 'judge-model')
            ]),
            stage('build', AdvancementMode.AUTO, [
                VerifyChecks.command('./gradlew test'),
                VerifyChecks.builtin('files_exist', [:])
            ]),
            stage('ci', AdvancementMode.AUTO, [
                VerifyChecks.external('ci/gate', 'ci-platform', SECOND, TIMEOUT, VerifyCheck.TimeoutClass.QUALITY)
            ]),
            stage('review', AdvancementMode.MANUAL, [
                JudgeChecks.agent('criteria.md', 'judge-model')
            ])
        ])
    }

    private static ExecutionResult completed(String stageName) {
        ExecutionResult.completed(ExecutorUsage.none(), new ToolTrace(new AttemptKey('TASK-1', stageName, 0), []), [])
    }

    private static EnginePorts ports(ScriptedExecutor executor, ScriptedCheckRounds builtin, ScriptedCheckRounds command,
            ScriptedCheckRounds external, ScriptedCheckRounds judge, InMemoryAttemptPersistence persistence) {
        def clock = new VirtualClock()
        new EnginePorts(CheckRouting.of(executor, builtin, command, external, judge),
                new RecordingEventListener(), persistence, VirtualTimeEquipment.on(clock, new VirtualSleeper(clock)),
                RoundIdentity.inPlace())
    }

    /** Every state the reference run writes, in order. */
    private static List<TaskState> referenceRunStates() {
        def pipeline = pipeline()
        def context0 = new TaskContext('TASK-1', UntrustedText.tracker('add a feature'), UntrustedText.tracker('body'), [])
        def exec1 = new ScriptedExecutor([
            ExecutionResult.decisionNeeded(UntrustedText.agent('which db?'), [
                UntrustedText.agent('postgres'),
                UntrustedText.agent('mysql')
            ],
            ExecutorUsage.none(), new ToolTrace(new AttemptKey('TASK-1', 'design', 0), []), [])
        ])
        def persistence1 = new InMemoryAttemptPersistence()
        def outcome1 = new Engine().run(pipeline, context0, StartStates.at('design'), WORKSPACE,
                ports(exec1, new ScriptedCheckRounds(), new ScriptedCheckRounds(), new ScriptedCheckRounds(),
                new ScriptedCheckRounds(), persistence1))
        assert outcome1 instanceof TaskOutcome.Escalated

        def decision = new Decision('use postgres', 'design', 'alice', Instant.parse('2026-07-16T00:00:00Z'), DecisionScope.TASK)
        def context1 = new TaskContext('TASK-1', UntrustedText.tracker('add a feature'), UntrustedText.tracker('body'), [decision])
        def decided = outcome1.finalState().decided()
        def exec2 = new ScriptedExecutor([
            completed('design'),
            completed('build'),
            completed('build'),
            completed('ci'),
            completed('review')
        ])
        def persistence2 = new InMemoryAttemptPersistence()
        def outcome2 = new Engine().run(pipeline, context1, decided, WORKSPACE, ports(exec2,
                new ScriptedCheckRounds([new Verdict.Pass(null, [])]),
                new ScriptedCheckRounds([
                    new Verdict.Fail([
                        new Finding('tests red', null, null)
                    ]),
                    new Verdict.Pass(null, [])
                ]),
                new ScriptedCheckRounds([
                    ScriptedCheckRounds.pending(),
                    new Verdict.Pass(null, [])
                ]),
                new ScriptedCheckRounds([
                    new Verdict.Pass(null, []),
                    new Verdict.Pass(null, [])
                ]),
                persistence2))
        assert outcome2 instanceof TaskOutcome.Paused

        persistence1.entries*.state + persistence1.pending*.state + [decided] +
        persistence2.pending*.state + persistence2.entries*.state +
        [
            outcome2.finalState().approved(pipeline)
        ]
    }

    private static String written(List<TaskState> states) {
        states.collect {
            TaskStateJson.mapper().writeValueAsString(StateJsonMapper.toDto(it))
        }.join('\n') + '\n'
    }

    private static String golden() {
        def stream = StateReferenceRunGoldenSpec.getResourceAsStream(GOLDEN)
        assert stream != null: "the golden file ${GOLDEN} is on the test classpath"
        new String(stream.readAllBytes(), StandardCharsets.UTF_8)
    }

    // M4, NFR-R3: no transition rule, so no state carries a transition, a reason or a pending signal
    // Scenario: git/git-task-persistence / A run with no rule writes no transitions field
    def "the reference run on a pipeline with no rule writes the state files of model-task-run-aggregate byte for byte"() {
        when:
        def states = referenceRunStates()
        def text = written(states)

        then: 'the run wrote the states of both runs, the decision and the approval'
        states.size() == 9

        and: 'byte for byte the golden texts'
        text == golden()

        and: 'no commit carries a transitions, reason or pendingSignal field'
        !text.contains('"transitions"')
        !text.contains('"reason":{')
        !text.contains('"pendingSignal"')
    }
}
