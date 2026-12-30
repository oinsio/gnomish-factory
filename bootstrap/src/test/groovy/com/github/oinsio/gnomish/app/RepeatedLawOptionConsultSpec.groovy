package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.runner.FakeDialect
import com.github.oinsio.gnomish.domain.engine.ConsultOption
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.EntryReason
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule
import com.github.oinsio.gnomish.untrustedtext.UntrustedText

/**
 * A gnome that offers what the pipeline's law offers too (FR9 of add-signal-transitions; design D8 as
 * amended during task 7.2, D16), through the real engine, the real {@link ConsultRound} and the real
 * mapping of its answer: whatever the gnome repeats, a choice of the rule's option gives the rule's
 * signal, and the task never parks over a choice the law resolves.
 */
class RepeatedLawOptionConsultSpec extends PlantedInstructionConsultSpecBase {

    static final String OPTION = 'The plan is wrong: return it for revision'
    static final Signal PLAN_INVALID = new Signal('plan-invalid')
    static final ConsultOption.Law LAW_OPTION = new ConsultOption.Law(UntrustedText.manifest(OPTION), PLAN_INVALID)

    static final StageDefinition RULED_STAGE = new StageDefinition('plan', 'purpose', [], [],
    new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'm', [:]), 'instructions.md', [JUDGE], new AutonomyLimits(1),
    AdvancementMode.AUTO, false, DECISIONS, [
        new TransitionRule(PLAN_INVALID, 'plan', [SignalSource.ARBITER] as Set, OptionalInt.empty(), Optional.of(OPTION))
    ], Optional.empty())

    final FakeDialect dialect = new FakeDialect()

    /** One run whose gnome offers {@code options} and whose arbiter chooses the rule's option. */
    private TaskOutcome asking(List<String> options) {
        chosen = '{"kind":"select","chosen":"' + OPTION + '","rationale":"rule 1"}'
        def request = new Stop.DecisionNeeded(REQUEST.question(), ConsultOptions.ofGnome(options.collect {
            UntrustedText.agent(it)
        }))
        run(request, RULED_STAGE, consults(onHost(dialect), dialect, LAW), planted())
    }

    /** The texts each consult listed. */
    private List<List<String>> listed() {
        dialect.rendered*.roleInputs()*.options()
    }

    private static void gaveTheSignal(TaskOutcome outcome, ConsultOptions offered) {
        assert outcome instanceof TaskOutcome.Completed
        def decisions = outcome.finalContext().decisions()
        assert decisions*.signal() == [Optional.of(PLAN_INVALID)]
        assert decisions[0].answers().options() == offered
        assert outcome.finalState().transitions().sinceHumanAct()*.reason() == [
            Optional.of(new EntryReason(new RuleRef('plan', PLAN_INVALID), SignalSource.ARBITER))
        ]
    }

    // Scenario: pipeline/decision-arbiter / A gnome's option that repeats the law's option gives the signal
    def "FR9: of three options one repeats the law's; the consult lists the text once, and the choice of it gives the signal"() {
        when:
        def outcome = asking([
            'keep it',
            OPTION,
            'remove it'
        ])

        then:
        listed() == [
            [
                'keep it',
                'remove it',
                OPTION
            ]
        ]
        gaveTheSignal(outcome, new ConsultOptions([
            UntrustedText.agent('keep it'),
            UntrustedText.agent('remove it')
        ], [LAW_OPTION]))
    }

    // Scenario: pipeline/decision-arbiter / A request whose every option repeats the law's option still gives the signal
    def "FR9: both options repeat the law's one option; the choice of it gives the signal and the task does not park"() {
        when:
        def outcome = asking([OPTION, OPTION])

        then:
        listed().size() == 1
        listed()[0].unique(false) == [OPTION]
        gaveTheSignal(outcome, new ConsultOptions([UntrustedText.agent(OPTION)] * 2, [LAW_OPTION]))
    }
}
