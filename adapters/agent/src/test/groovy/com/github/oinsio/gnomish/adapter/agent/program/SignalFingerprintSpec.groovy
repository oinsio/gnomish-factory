package com.github.oinsio.gnomish.adapter.agent.program

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.Engine
import com.github.oinsio.gnomish.domain.engine.EnginePorts
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.FindingFingerprint
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TransitionCounts
import com.github.oinsio.gnomish.domain.engine.VerdictAnswer
import com.github.oinsio.gnomish.domain.engine.fake.CheckRouting
import com.github.oinsio.gnomish.domain.engine.fake.FakeWorkspace
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryAttemptPersistence
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedCheckRounds
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedExecutor
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.port.RoundIdentity
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule
import com.github.oinsio.gnomish.executorcontract.ExecutorResult
import com.github.oinsio.gnomish.executorcontract.Role
import com.github.oinsio.gnomish.executorcontract.Status
import com.github.oinsio.gnomish.executorcontract.Usage
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * FR13 of add-signal-transitions (design D10 as amended during task 8.1): the findings of a signal,
 * from the answer document an executor writes to the results the engine holds. The rule and the place
 * are read from the document by the contract's one reader, and the engine gets their fingerprint.
 */
class SignalFingerprintSpec extends Specification {

    static final ObjectMapper JSON = new ObjectMapper()

    // Scenario: pipeline/stage-transitions / The same defect reported twice has one fingerprint
    def "FR13: two firings that word one defect differently and find it on another line carry one fingerprint"() {
        when:
        def firings = [
            result('load may answer null', 'src/Foo.java', 12),
            result('the null of load is not handled', './src/Foo.java', 40)
        ].collect {
            findings(signal(it))[0]
        }

        then: 'the findings differ, and the defect is recognised'
        firings*.finding()*.message().toSet().size() == 2
        firings*.finding()*.location() == [
            'src/Foo.java:12',
            './src/Foo.java:40'
        ]
        firings*.fingerprint().toSet() == [
            FindingFingerprint.of(Optional.of('missing-null-check'), Optional.of('src/Foo.java'), Optional.of('Foo.load'))
        ] as Set
        firings[0].fingerprint().isPresent()
    }

    // Scenario: pipeline/stage-transitions / Two symbols that share a short name have two fingerprints
    def "FR13: the methods load of two classes in one file have two fingerprints"() {
        when:
        def results = findings(signal(['Foo.load', 'Bar.load'].collect {
            '{"ruleId":"r","message":{"text":"m"},"locations":[{"physicalLocation":{"artifactLocation":{"uri":"src/Foo.java"}},' +
            '"logicalLocations":[{"name":"load","fullyQualifiedName":"' + it + '"}]}]}'
        }.join(',')))

        then:
        results*.fingerprint()*.isPresent() == [true, true]
        results[0].fingerprint() != results[1].fingerprint()
    }

    // Scenario: pipeline/stage-transitions / A rule named only in the rule object gets a fingerprint
    def "FR13: a rule named in the rule object gives the fingerprint of the same rule named in ruleId"() {
        given:
        def rest = ',"message":{"text":"m"},"locations":[{"physicalLocation":{"artifactLocation":{"uri":"src/Foo.java"}},' +
                '"logicalLocations":[{"fullyQualifiedName":"Foo.load"}]}]}'

        when:
        def results = findings(signal('{"rule":{"id":"missing-null-check"}' + rest + ',{"ruleId":"missing-null-check"' + rest))

        then:
        results[0].fingerprint().isPresent()
        results[0].fingerprint() == results[1].fingerprint()
    }

    // Scenario: pipeline/stage-transitions / Texts that differ only in where one ends have two fingerprints
    def "FR13: the rule a with the artifact bc and the rule ab with the artifact c have two fingerprints"() {
        when:
        def results = findings(signal([['a', 'bc'], ['ab', 'c']].collect { rule, artifact ->
            '{"ruleId":"' + rule + '","message":{"text":"m"},' +
            '"locations":[{"physicalLocation":{"artifactLocation":{"uri":"' + artifact + '"}}}]}'
        }.join(',')))

        then:
        results*.fingerprint()*.isPresent() == [true, true]
        results[0].fingerprint() != results[1].fingerprint()
    }

    // The reading's half of "A result with no rule identifier has no fingerprint". The scenario also says
    //     the result is recorded and briefed, so its link stands in EntryReasonBriefingSpec.
    def "FR13: a result with #what reaches the engine as a finding with no fingerprint"() {
        when:
        def results = findings(signal('{' + rule + '"level":"error","message":{"text":"no test"},' +
                '"locations":[{"physicalLocation":{"artifactLocation":{"uri":"src/Foo.java"}}}]}'))

        then:
        results*.finding()*.message() == ['no test']
        results*.fingerprint() == [Optional.empty()]

        where:
        what | rule
        'no rule' | ''
        'a blank rule' | '"ruleId":" ",'
    }

    // Scenario: pipeline/stage-transitions / Findings that are not valid SARIF refuse the answer
    def "FR13: a signal whose findings are #what is refused as malformed, and the task stays where it is"() {
        given:
        def executor = new ScriptedExecutor()
        executor.scripted << mapped(JSON.readTree('{"kind":"signal","name":"needs-revision","findings":' + written + '}'))
        def stage = new StageDefinition('review', 'purpose', [], [], new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
        'instructions.md', [], new AutonomyLimits(3), AdvancementMode.AUTO, false, null, [
            new TransitionRule(new Signal('needs-revision'), 'review', [SignalSource.STAGE] as Set, OptionalInt.empty(), Optional.empty())
        ], Optional.empty())

        when:
        def outcome = new Engine().run(new PipelineDefinition('1', new AutonomyLimits(3), [stage]),
        new TaskContext('TASK-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), []),
        StartStates.at('review'), new FakeWorkspace(),
        new EnginePorts(CheckRouting.of(executor, new ScriptedCheckRounds()), new RecordingEventListener(),
        new InMemoryAttemptPersistence(), VirtualTimeEquipment.create(), RoundIdentity.inPlace()))

        then: 'the refusal is told'
        outcome instanceof TaskOutcome.Escalated
        outcome.report().toString().contains('a malformed answer: ' + refusal)

        and: 'no transition is taken'
        outcome.finalState().position() == new Position.AtStage('review')
        outcome.finalState().visit() == StartStates.at('review').visit()
        outcome.finalState().transitions() == TransitionCounts.none()

        where:
        what | written || refusal
        'a list of texts' | '["no test"]' || "the signal answer's findings are not a SARIF log"
        'of another SARIF version' | '{"version":"2.0.0","runs":[]}' || "the SARIF log is version '2.0.0'"
    }

    /** The results of a signal's answer document as the engine holds them after a transform round. */
    static List<VerdictAnswer.Result> findings(JsonNode answer) {
        (mapped(answer).answer() as ExecutionResult.SignalReply).findings()
    }

    private static ExecutionResult mapped(JsonNode answer) {
        ProgramResultMapping.toEngine('acme', Role.TRANSFORM, new AttemptKey('TASK-1', 'review', 0),
                new ExecutorResult(Status.COMPLETED, null, null, null, answer, Usage.absent(), []), [], [])
    }

    private static JsonNode signal(String results) {
        JSON.readTree('{"kind":"signal","name":"needs-revision","findings":{"version":"2.1.0","runs":[' +
                '{"tool":{"driver":{"name":"review"}},"results":[' + results + ']}]}}')
    }

    private static String result(String message, String uri, int line) {
        '{"ruleId":"missing-null-check","level":"error","message":{"text":"' + message + '"},"locations":[{' +
                '"physicalLocation":{"artifactLocation":{"uri":"' + uri + '"},"region":{"startLine":' + line + '}},' +
                '"logicalLocations":[{"fullyQualifiedName":"Foo.load"}]}]}'
    }
}
