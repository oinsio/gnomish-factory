package com.github.oinsio.gnomish.domain.engine.port

import com.github.oinsio.gnomish.domain.engine.ConsultOption
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.ConsultOutcome
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.DescribedExecutors
import com.github.oinsio.gnomish.domain.engine.EnginePorts
import com.github.oinsio.gnomish.domain.engine.EntryExplanation
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.PendingBounds
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.time.TimeEquipment
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.untrustedtext.Provenance
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * The decision-round port and its outcome (FR4, NFR-R2 of add-decision-arbiter; design D2, D4): the
 * outcome is one of three variants, each refusing a blank text it exists to carry; the port's Local
 * Default consults nobody and answers cannot-consult with no usage; every shorter {@link EnginePorts}
 * constructor defaults to it, and the canonical one keeps the port it is given.
 */
class DecisionRoundSpec extends Specification {

    static final Stop.DecisionNeeded REQUEST = new Stop.DecisionNeeded(
    UntrustedText.agent('Which base?'), ConsultOptions.ofGnome([
        UntrustedText.agent('main'),
        UntrustedText.agent('dev')
    ]))

    private static StageExecutor.Request round() {
        def stage = new StageDefinition('build', 'purpose', [], [],
        new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
        'instructions.md', [], new AutonomyLimits(3), AdvancementMode.AUTO)
        new StageExecutor.Request(new TaskContext('TASK-1', UntrustedText.tracker('t'), UntrustedText.tracker('b'), []),
        stage, new Workspace() {}, 0, [], new EntryExplanation.NoReason())
    }

    // FR4, NFR-R2, D2: with no arbiter bound, a consult is cannot-consult naming it, and no executor was asked
    def "FR4: the no-arbiter port answers cannot-consult with no usage"() {
        when:
        def outcome = DecisionRound.none().consult(round(), REQUEST)

        then:
        outcome instanceof ConsultOutcome.CannotConsult
        outcome.reason() == UntrustedText.factory(DecisionRound.NO_ARBITER)
        outcome.reason().provenance() == Provenance.FACTORY
        outcome.usage() == ExecutorUsage.none()
    }

    // FR5, D7: the no-arbiter port decides nothing, so recording a decision on it is a wiring fault
    def "FR5: the no-arbiter port refuses to record a decision"() {
        when:
        DecisionRound.none().record('TASK-1', new Decision('keep it', 'build', 'claude', null, DecisionScope.TASK), RuleFreeLaw.DEFINITION)

        then:
        def e = thrown(IllegalStateException)
        e.message.contains('no arbiter is bound')
    }

    // FR4, D4: each outcome variant refuses a blank text it exists to carry
    def "FR4: #variant refuses a blank #component"() {
        when:
        build.call()

        then:
        def e = thrown(IllegalArgumentException)
        e.message == "ConsultOutcome.${variant}.${component} must not be blank"

        where:
        variant | component | build
        'Decided' | 'chosen' | {
            new ConsultOutcome.Decided(new ConsultOption.Gnome(UntrustedText.agent(' ')), null, ExecutorUsage.none(), [])
        }
        'CannotDecide' | 'reason' | {
            new ConsultOutcome.CannotDecide(UntrustedText.agent(''), ExecutorUsage.none(), [])
        }
        'CannotConsult' | 'reason' | {
            new ConsultOutcome.CannotConsult(UntrustedText.agent(' '), ExecutorUsage.none(), [])
        }
    }

    // FR4, D4: a non-blank text is kept as given
    def "FR4: the variants keep the texts they are given"() {
        given:
        def chosen = UntrustedText.agent('main')
        def rationale = UntrustedText.subprocess('why')

        expect:
        new ConsultOutcome.Decided(new ConsultOption.Gnome(chosen), rationale, ExecutorUsage.none(), []).chosen().wording().is(chosen)
        new ConsultOutcome.CannotDecide(rationale, ExecutorUsage.none(), []).reason().is(rationale)
        new ConsultOutcome.CannotConsult(rationale, ExecutorUsage.none(), []).reason().is(rationale)
    }

    // FR4, D2: every construction that predates the arbiter gets the Local Default
    def "D2: the #arity-argument EnginePorts constructor defaults to no arbiter"() {
        when:
        def outcome = build.call().decisionRound().consult(round(), REQUEST)

        then:
        outcome instanceof ConsultOutcome.CannotConsult
        outcome.reason() == UntrustedText.factory(DecisionRound.NO_ARBITER)

        where:
        arity | build
        5 | {
            new EnginePorts(executor(), listener(), persistence(), time(), RoundIdentity.inPlace())
        }
        7 | {
            new EnginePorts(executor(), listener(), persistence(), time(), AttemptDelivery.assumedDelivered(), DescribedExecutors.none(), RoundIdentity.inPlace())
        }
        8 | {
            new EnginePorts(executor(), listener(), persistence(), time(), AttemptDelivery.assumedDelivered(), DescribedExecutors.none(), RoundIdentity.inPlace(), PendingBounds.DEFAULTS)
        }
        10 | {
            new EnginePorts(executor(), listener(), persistence(), time(), AttemptDelivery.assumedDelivered(), DescribedExecutors.none(), RoundIdentity.inPlace(), PendingBounds.DEFAULTS, VerifyChainEnd.unscoped(), RuntimeDiskProbe.noRuntime())
        }
    }

    // FR4, D2: the canonical constructor keeps the port the composition root names
    def "D2: the canonical EnginePorts constructor keeps the decision-round port it is given"() {
        given:
        def arbiter = Stub(DecisionRound)

        expect:
        new EnginePorts(executor(), listener(), persistence(), time(), AttemptDelivery.assumedDelivered(),
                DescribedExecutors.none(), RoundIdentity.inPlace(), PendingBounds.DEFAULTS, VerifyChainEnd.unscoped(),
                RuntimeDiskProbe.noRuntime(), arbiter).decisionRound().is(arbiter)
    }

    private StageExecutor executor() {
        Stub(StageExecutor)
    }

    private EngineEventListener listener() {
        Stub(EngineEventListener)
    }

    private AttemptPersistence persistence() {
        Stub(AttemptPersistence)
    }

    private static TimeEquipment time() {
        VirtualTimeEquipment.on(new VirtualClock())
    }
}
