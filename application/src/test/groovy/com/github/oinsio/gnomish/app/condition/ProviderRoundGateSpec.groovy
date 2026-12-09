package com.github.oinsio.gnomish.app.condition

import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.NOW
import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.TEXT
import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.accounts
import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.law
import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.record

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTracker
import com.github.oinsio.gnomish.app.port.run.ProviderHoldRefusal
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord
import com.github.oinsio.gnomish.app.port.tracker.ConditionRef
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.port.GatedRound
import com.github.oinsio.gnomish.domain.engine.port.RoundGate
import com.github.oinsio.gnomish.domain.pipeline.ExecutorDeclaration
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.Sandbox
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import spock.lang.Specification

/**
 * {@link ProviderRoundGate} over the in-memory tracker's real listing, on virtual time (FR8, FR13,
 * NFR-C1 of add-subscription-limit-gate, design D7, D8, D18): the refusing gate does not start a
 * round a condition in force covers — by executor, account and configured model, the model named by
 * the round's kind through {@code RoundModel} — and names that condition in its refusal; the gate of
 * an explicit take admits every round; both read once per round and hand the open conditions of the
 * round's key back in the admission. The closing half, when told, is {@link ProviderRoundGateClosingSpec}'s.
 */
class ProviderRoundGateSpec extends Specification {

    static final ConditionKey CLAUDE = new ConditionKey('claude', 'team-a')
    static final StageDefinition.Executor FABLE = new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'claude-fable-5', [:])

    final InMemoryTracker tracker = new InMemoryTracker()
    final VirtualClock clock = new VirtualClock(NOW)

    private ProviderConditions conditions() {
        new ProviderConditions(tracker, accounts(), DeclaredExecutors.of(law()), clock)
    }

    private ConditionRef recorded(ConditionRecord record) {
        tracker.recordCondition(null, record, TEXT)
    }

    private ProviderRoundGate refusing(List<ExecutorDeclaration> declarations = law().executors()) {
        ProviderRoundGate.refusing(conditions(), declarations)
    }

    // Scenario: pipeline/stage-engine / A round on a held model is not started
    def "FR8: a round of a held family is refused with the condition's facts, naming the condition task"() {
        given:
        def ref = recorded(record(scope: new ModelScope(['fable']), resetsAt: NOW.plusSeconds(600)))

        when:
        refusing().admit(new GatedRound.Stage('claude', FABLE))

        then:
        def refused = thrown(ProviderHoldRefusal)
        refused.byCondition()
        refused.hold().executor() == 'claude'
        refused.reason() == InfrastructureReason.QUOTA
        refused.resetsAt() == NOW.plusSeconds(600)
        refused.scope() == new ModelScope(['fable'])
        refused.message.contains(ref.id())
    }

    // Scenario: pipeline/stage-engine / A round on another model runs
    def "FR8: a round of another model is admitted, with the open condition of its key in the admission"() {
        given:
        recorded(record(scope: new ModelScope(['fable'])))

        when:
        def admission = refusing().admit(new GatedRound.Stage('claude',
                new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'claude-opus-5-5', [:]))) as ProviderAdmission

        then:
        admission.key() == CLAUDE
        admission.model() == 'claude-opus-5-5'
        admission.open()*.identity()*.key() == [CLAUDE]
    }

    // Scenario: pipeline/stage-engine / A round of another executor runs
    def "FR8: a round of another executor is admitted under a condition of claude"() {
        given:
        recorded(record())
        def acme = new StageDefinition.Executor(ExecutorType.PROGRAM, '', [:], Sandbox.none(), 'acme')

        when:
        def admission = refusing().admit(new GatedRound.Stage('acme', acme)) as ProviderAdmission

        then:
        admission.key().executor() == 'acme'
        admission.open().isEmpty()
    }

    // Scenario: pipeline/stage-engine / A round without a configured model runs under a family condition
    def "FR8: a round with no configured model is held by an all-model condition only (#scope)"() {
        given:
        recorded(record(scope: scope))
        def unconfigured = new GatedRound.Consult('claude',
                new StageDefinition.Executor(ExecutorType.PROGRAM, '', [:], Sandbox.none(), 'acme'))

        when:
        def refused = null
        try {
            refusing().admit(unconfigured)
        } catch (ProviderHoldRefusal refusal) {
            refused = refusal
        }

        then:
        (refused != null) == held

        where:
        scope || held
        new ModelScope(['fable']) || false
        ModelScope.ALL || true
    }

    // Scenario: pipeline/stage-engine / A judge check on a held model is not started
    def "FR8: a judge check of the held executor under an all-model condition is refused"() {
        given:
        recorded(record())
        def judge = new com.github.oinsio.gnomish.domain.pipeline.VerifyCheck.Judge('criteria.md',
                new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'judge-model', [:]),
                com.github.oinsio.gnomish.domain.pipeline.Severity.DEFAULT).asExecutorCheck()

        when:
        refusing().admit(new GatedRound.Check('claude', judge))

        then:
        thrown(ProviderHoldRefusal)
    }

    def "D18: a stage round is judged by the model its declaration layers under the block"() {
        given:
        recorded(record(executor: 'acme', account: 'default', scope: new ModelScope(['deep'])))
        def declared = [
            new ExecutorDeclaration('acme', ExecutorDeclaration.Type.PROGRAM, ['/opt/acme'], [model: 'acme-deep-2'], [], [])
        ]
        def acme = new StageDefinition.Executor(ExecutorType.PROGRAM, '', [:], Sandbox.none(), 'acme')

        when:
        refusing(declared).admit(new GatedRound.Stage('acme', acme))

        then:
        thrown(ProviderHoldRefusal)

        when: 'a check of the same executor sends no declaration, so it is judged by no model'
        def admission = refusing(declared).admit(new GatedRound.Check('acme', VerifyChecks.builtin('files', [:]))) as ProviderAdmission

        then:
        admission.model() == ''
    }

    def "FR6: a condition whose time has come, or of another account, holds nothing"() {
        given:
        recorded(record(resetsAt: NOW.minusSeconds(61)))
        recorded(record(account: 'team-b'))

        when:
        def admission = refusing().admit(new GatedRound.Stage('claude', FABLE)) as ProviderAdmission

        then:
        admission.open()*.identity()*.key() == [CLAUDE]
    }

    // Scenario: tracker/tracker-take / Explicit take runs under an open condition
    def "FR13: the gate of an explicit take admits a round every condition in force covers"() {
        given:
        recorded(record())

        when:
        def admission = ProviderRoundGate.admittingAll(conditions(), law().executors())
                .admit(new GatedRound.Stage('claude', FABLE)) as ProviderAdmission

        then:
        admission.open()*.identity()*.key() == [CLAUDE]
    }

    def "NFR-P1: each round reads the conditions once"() {
        given:
        def lists = 0
        def counting = new InMemoryTracker() {
                    @Override
                    List listConditions() {
                        lists++
                        super.listConditions()
                    }
                }
        def gate = ProviderRoundGate.refusing(new ProviderConditions(counting, accounts(), DeclaredExecutors.of(law()), clock),
                law().executors())

        when:
        gate.admit(new GatedRound.Stage('claude', FABLE))
        gate.admit(new GatedRound.Stage('claude', FABLE))

        then:
        lists == 2
    }

    def "NFR-S1: a listing that fails admits the round with none read, and says so once"() {
        given:
        def failing = new InMemoryTracker() {
                    @Override
                    List listConditions() {
                        throw new IllegalStateException('tracker down')
                    }
                }
        def gate = ProviderRoundGate.refusing(new ProviderConditions(failing, accounts(), DeclaredExecutors.of(law()), clock),
                law().executors())
        ProviderAdmission admission = null

        when:
        def events = LogCaptureSupport.capture(ProviderRoundGate, Level.DEBUG) {
            admission = gate.admit(new GatedRound.Stage('claude', FABLE)) as ProviderAdmission
        }

        then:
        admission.open().isEmpty()
        admission.model() == 'claude-fable-5'
        events.size() == 1
        events[0].level == Level.WARN
        events[0].formattedMessage.startsWith(OperatorEvent.PROVIDER_CONDITIONS_UNREAD_BEFORE_ROUND.head())
        events[0].throwableProxy.message == 'tracker down'
    }

    def "D18: the wiring builds each run's gate over the law it is handed, whose declared executors decide what concerns the run"() {
        given: 'a condition of acme, which the task law declares and a law of the agent alone does not'
        recorded(record(executor: 'acme', account: 'default'))
        def acme = new GatedRound.Stage('acme', new StageDefinition.Executor(ExecutorType.PROGRAM, '', [:], Sandbox.none(), 'acme'))
        def agentOnly = new com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition('1', law().defaultLimits(), law().stages())
        def wiring = ConditionWiring.refusing(tracker, accounts(), clock)

        when:
        wiring.gateFor(agentOnly).admit(acme)

        then:
        noExceptionThrown()

        when:
        wiring.gateFor(law()).admit(acme)

        then:
        thrown(ProviderHoldRefusal)
    }

    def "D18: the wiring of run builds the engine's own no-op"() {
        expect:
        ConditionWiring.NONE.gateFor(law()).is(RoundGate.none())
        ConditionWiring.refusing(tracker, accounts(), clock).gateFor(law()) instanceof ProviderRoundGate
    }
}
