package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * {@link EscalationKind} is the one owner of each escalation kind's word (design D7 of
 * fix-untruthful-operator-reports, as amended). The words are spelled here by hand: the state file
 * is a persisted format, so this table is the record of it, and a rename fails here before it
 * reaches a branch a later reader must still read.
 *
 * <p>FR8 of fix-untruthful-operator-reports.
 */
class EscalationKindSpec extends Specification {

    static final Map<Class, EscalationReport> SAMPLES = [
        (EscalationReport.AttemptsExhausted): new EscalationReport.AttemptsExhausted(3),
        (EscalationReport.DecisionNeeded) : new EscalationReport.DecisionNeeded(UntrustedText.agent('Q?'), []),
        (EscalationReport.CannotVerify) : new EscalationReport.CannotVerify(
        new CheckRef(0, UntrustedText.manifest('external:ci')),
        UntrustedText.subprocess('down'), UntrustedText.subprocess('')),
        (EscalationReport.PipelineMismatch) : new EscalationReport.PipelineMismatch(
        new MismatchCause.StaleStage(UntrustedText.branchDocument('legacy'))),
        (EscalationReport.CannotExecute) : new EscalationReport.CannotExecute(UntrustedText.subprocess('boom'), []),
        (EscalationReport.BudgetExhausted) : new EscalationReport.BudgetExhausted(UntrustedText.agent('tokens 1000')),
    ]

    // FR8: a seventh kind without a sample fails here
    def "the samples cover every permitted kind of EscalationReport"() {
        expect:
        SAMPLES.keySet() == EscalationReport.permittedSubclasses as Set
    }

    // FR8: the record of the persisted format — each word spelled by hand, the constant and word() agree
    def "#kind.simpleName is written as #expected"() {
        expect:
        EscalationKind.word(SAMPLES[kind]) == expected
        constant == expected

        where:
        kind | constant || expected
        EscalationReport.AttemptsExhausted | EscalationKind.ATTEMPTS_EXHAUSTED || 'attemptsExhausted'
        EscalationReport.DecisionNeeded | EscalationKind.DECISION_NEEDED || 'decisionNeeded'
        EscalationReport.CannotVerify | EscalationKind.CANNOT_VERIFY || 'cannotVerify'
        EscalationReport.PipelineMismatch | EscalationKind.PIPELINE_MISMATCH || 'pipelineMismatch'
        EscalationReport.CannotExecute | EscalationKind.CANNOT_EXECUTE || 'cannotExecute'
        EscalationReport.BudgetExhausted | EscalationKind.BUDGET_EXHAUSTED || 'budgetExhausted'
    }

    // FR8: two kinds never share a word, so a reader can tell them apart
    def "the six words are distinct"() {
        expect:
        SAMPLES.values().collect { EscalationKind.word(it) } as Set == [
            'attemptsExhausted',
            'decisionNeeded',
            'cannotVerify',
            'pipelineMismatch',
            'cannotExecute',
            'budgetExhausted'
        ] as Set
    }

    // FR8: a mismatch is one kind whatever its cause
    def "a pipeline mismatch has one word for every cause"() {
        given:
        def changed = new EscalationReport.PipelineMismatch(new MismatchCause.ExecutorVersion(
                        UntrustedText.manifest('acme'), UntrustedText.branchDocument('1.4.0'), UntrustedText.subprocess('2.0.0')))

        expect:
        EscalationKind.word(changed) == 'pipelineMismatch'
    }
}
