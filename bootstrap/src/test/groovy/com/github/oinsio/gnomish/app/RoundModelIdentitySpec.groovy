package com.github.oinsio.gnomish.app

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.adapter.git.LocalBoxEnvironment
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTracker
import com.github.oinsio.gnomish.app.condition.ConditionWiring
import com.github.oinsio.gnomish.app.condition.ProviderAdmission
import com.github.oinsio.gnomish.app.port.run.SandboxRunSupport
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.port.GatedRound
import com.github.oinsio.gnomish.domain.engine.port.RoundEnd
import com.github.oinsio.gnomish.domain.engine.port.RoundGate
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.DecisionsSection
import com.github.oinsio.gnomish.domain.pipeline.ExecutorDeclaration
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Sandbox
import com.github.oinsio.gnomish.domain.pipeline.Severity
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.Threshold
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.testfixtures.JudgeChecks
import com.github.oinsio.gnomish.testfixtures.standin.StandIn
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

/**
 * The identity spec of the single-owner row "The configured model of a round" (design D18 of
 * add-subscription-limit-gate): through the real engine, the real round wrapper and the real
 * {@code claude} entry, the model the round port was asked about — the admission the production gate
 * ({@link ConditionWiring}) built for the round — equals the model the executor was sent, read back
 * from the fake agent's {@code --model} argument, for a stage round, a {@code judge} check and a
 * consult. A check and a consult of a {@code program} executor whose declaration names a model — run
 * in a daemon-free box, since a program check runs only in a fresh box — are asked about the block's
 * model, and the request the program (the {@code verdict-request-kept}
 * preset, which keeps the request it read) received carries that same {@code model} key — never the
 * declaration's, which only a stage round layers under its block. The program stage round's rows are
 * the adapter's {@code ProgramRequestModelIdentitySpec}.
 */
class RoundModelIdentitySpec extends ProviderHoldResumeSpecBase {

    static final String STAGE_MODEL = 'claude-fake-main-1'
    static final String DECLARED = 'acme-declared-1'

    Path launches
    String stageScenario = 'plain-round'

    /** The model of every admission the production gate made, in the order the rounds were asked. */
    List<String> asked = []

    /** The program executors the law declares, each naming {@link #DECLARED}. */
    List<ExecutorDeclaration> declarations = []

    @Override
    protected FactoryProperties agentProperties() {
        if (launches == null) {
            launches = Files.createDirectories(tempDir.resolve('agent')).resolve(stageScenario + '.log')
        }
        FakeAgentSupport.propertiesCapturingArgv(stageScenario, launches)
    }

    @Override
    protected PipelineDefinition pipeline() {
        def checks = judge == null ? [
            VerifyChecks.builtin('files', [files: ['seed.txt']])
        ] : [judge]
        def stage = new StageDefinition('build', 'purpose', [], [], new StageDefinition.Executor(ExecutorType.AGENT_CLI, STAGE_MODEL, [:]),
        'instructions.md', checks, new AutonomyLimits(3), AdvancementMode.AUTO, false, decisions)
        new PipelineDefinition('1', new AutonomyLimits(3), [stage], null, declarations)
    }

    @Override
    protected RoundGate roundGate(PipelineDefinition definition) {
        def real = ConditionWiring.admittingAll(new InMemoryTracker(), ProviderAccounts.graded([:], definition),
        new VirtualClock()).gateFor(definition)
        [admit: { GatedRound round ->
                def admission = real.admit(round)
                asked << (admission as ProviderAdmission).model()
                admission
            }, told: { RoundGate.Admission admission, RoundEnd end ->
                real.told(admission, end)
            }] as RoundGate
    }

    /** A box run describes its programs in the task's first box: here a daemon-free box at the branch tip. */
    @Override
    protected DescribeMedium describeMedium(ManualRunAssembly assembly, Path lawRoot) {
        assembly.sandbox == null ? super.describeMedium(assembly, lawRoot)
                : new DescribeMedium.Box([firstBox: { law ->
                        def box = new LocalBoxEnvironment(clone, Files.createTempDirectory(tempDir, 'describe'))
                        box.materialize(BRANCH, tip())
                        box
                    }] as SandboxRunSupport, 'build')
    }

    /** Declares the program {@code name}, whose declaration names {@link #DECLARED}; returns its link. */
    private Path program(String name) {
        def link = StandIn.recording(Files.createDirectories(tempDir.resolve(name)), 'verdict-request-kept')
        declarations << new ExecutorDeclaration(name, ExecutorDeclaration.Type.PROGRAM, [link.toString()], [model: DECLARED], [], [])
        link
    }

    /** The {@code model} of the settings of the request the program behind {@code link} received; blank when none. */
    private static String requestModel(Path link) {
        def request = new ObjectMapper().readValue(StandIn.beside(link, 'request').toFile().text, Map)
        request.settings?.model ?: ''
    }

    /** The {@code --model} value of every launch of the fake agent, in launch order. */
    private List<String> sent() {
        FakeAgentSupport.capturedInvocations(launches).collect {
            it[it.indexOf('--model') + 1]
        }
    }

    def "D18: a claude stage round and its judge check are asked about exactly the models they are sent"() {
        given:
        judge = JudgeChecks.agent('criteria.md', FakeAgentSupport.JUDGE_MODEL)

        when:
        instance('host', new RecordingEventListener(), null, 'box-a')

        then:
        asked == [
            STAGE_MODEL,
            FakeAgentSupport.JUDGE_MODEL
        ]
        sent() == asked
    }

    def "D18: a claude stage round and the consult of its claude arbiter are asked about exactly the models they are sent"() {
        given: 'a stage round that asks a decision, and an arbiter on its own model'
        stageScenario = 'decision-needed'
        decisions = new DecisionsSection(new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'arbiter-model', [:]), 'rules.md', 3,
        DecisionScope.TASK)

        when:
        instance('host', new RecordingEventListener(), null, 'box-a')

        then:
        asked.take(2) == [STAGE_MODEL, 'arbiter-model']
        sent().take(2) == asked.take(2)
    }

    def "D18: a check of a program whose declaration names a model is asked about the model its request carries (#name)"() {
        given:
        def link = program('acme-judge')
        judge = new VerifyCheck.Executor(VerifyCheck.Token.EXECUTOR, 'acme-judge', 'judge', block, Duration.ofSeconds(30),
                Duration.ofMinutes(10), VerifyCheck.TimeoutClass.QUALITY, [], Threshold.ERROR, [], Severity.DEFAULT)

        when:
        instance('container', new RecordingEventListener(), null, 'box-a')

        then: 'the check is asked about its block\'s model, the one its request carries, never the declaration\'s'
        asked == [STAGE_MODEL, expected]
        requestModel(link) == expected

        where:
        name | block || expected
        'the block names one' | [model: 'acme-check-2'] || 'acme-check-2'
        'the block names none' | [:] || ''
    }

    def "D18: the consult of a program arbiter whose declaration names a model is asked about the model its request carries (#name)"() {
        given: 'a stage round that asks a decision, and a program arbiter'
        stageScenario = 'decision-needed'
        def link = program('acme-arbiter')
        decisions = new DecisionsSection(new StageDefinition.Executor(ExecutorType.PROGRAM, blockModel, [:], Sandbox.none(), 'acme-arbiter'),
        'rules.md', 3, DecisionScope.TASK)

        when:
        instance('container', new RecordingEventListener(), null, 'box-a')

        then: 'the consult is asked about its block\'s model, the one its request carries, never the declaration\'s'
        asked.take(2) == [STAGE_MODEL, blockModel]
        requestModel(link) == blockModel

        where:
        name | blockModel
        'the block names one' | 'acme-consult-2'
        'the block names none' | ''
    }
}
