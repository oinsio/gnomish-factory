package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * EscalationReport: the data-only reason a task was escalated — one of five kinds:
 * {@code AttemptsExhausted}, {@code DecisionNeeded}, {@code CannotVerify},
 * {@code PipelineMismatch}, {@code CannotExecute}. Each carries only the data not
 * already in the final {@code TaskState} (current stage and attempt history live
 * there), so a report is renderable from the outcome and its final state alone
 * (UX1, design D1). Implements FR10 of add-stage-engine.
 *
 * <p>This spec covers per-variant construction and validation / defensive-copy
 * rules; the sealed-hierarchy behaviour lives in {@code EscalationReportSealedSpec}.
 */
class EscalationReportSpec extends Specification {

    private static CheckRef sampleCheck() {
        new CheckRef(0, UntrustedText.manifest('command:./gradlew build'))
    }

    // FR10: AttemptsExhausted exposes the resolved attempt limit as constructed
    def "AttemptsExhausted exposes its limit as constructed"() {
        when: 'an AttemptsExhausted report is created'
        def report = new EscalationReport.AttemptsExhausted(3)

        then: 'the limit is exposed exactly as constructed'
        report.limit() == 3
    }

    // FR10: a validated limit round-trips a specific non-trivial literal (≠1, ≠0)
    // (pins requireAtLeastOne's return against a return-value mutation)
    def "AttemptsExhausted limit round-trips the constructed literal"() {
        expect: 'the accessor returns the exact non-trivial limit it was built with'
        new EscalationReport.AttemptsExhausted(5).limit() == 5
    }

    // FR10: DecisionNeeded exposes the question and free-text options as constructed
    def "DecisionNeeded exposes question and options as constructed"() {
        when: 'a DecisionNeeded report is created'
        def report = new EscalationReport.DecisionNeeded(
                UntrustedText.agent('Which database?'),
                ConsultOptions.ofGnome([
                    UntrustedText.agent('postgres'),
                    UntrustedText.agent('sqlite')
                ]))

        then: 'each component is exposed exactly as constructed'
        report.question().forLog() == 'Which database?'
        report.options().gnome()*.forLog() == ['postgres', 'sqlite']
    }

    // FR10: CannotVerify exposes the check, reason and details as constructed
    def "CannotVerify exposes check, reason and details as constructed"() {
        given: 'the check that could not be verified'
        def check = sampleCheck()

        when: 'a CannotVerify report is created'
        def report = new EscalationReport.CannotVerify(
                check, UntrustedText.tracker('CI unavailable'), UntrustedText.tracker('HTTP 503 ...'))

        then: 'each component is exposed exactly as constructed'
        report.check() == check
        report.reason().forLog() == 'CI unavailable'
        report.details().forLog() == 'HTTP 503 ...'
    }

    // FR10: PipelineMismatch exposes the stale stage name as constructed
    def "PipelineMismatch exposes its staleStage as constructed"() {
        when: 'a PipelineMismatch report is created'
        def report = new EscalationReport.PipelineMismatch(new MismatchCause.StaleStage(UntrustedText.branchDocument('legacy-build')))

        then: 'the stale stage name is exposed exactly as constructed'
        report.cause().stage().forLog() == 'legacy-build'
    }

    // FR10: CannotExecute exposes the preserved cause as constructed
    def "CannotExecute exposes its cause as constructed"() {
        when: 'a CannotExecute report is created'
        def report = new EscalationReport.CannotExecute(UntrustedText.subprocess('network error: java.net.ConnectException ...'), [])

        then: 'the cause is exposed exactly as constructed'
        report.cause() == UntrustedText.subprocess('network error: java.net.ConnectException ...')
    }

    // FR1 of fix-denial-attribution-durability: the report carries the denials drained from
    //     the round that could not execute — the round left no attempt record to hold them.
    def "CannotExecute exposes the denials of the round that could not execute"() {
        given: 'a denial the guard recorded before the round died'
        def denial = Denial.unidentified(new Finding('egress denied: POST paste.example/api', 'paste.example', null))

        when: 'a CannotExecute report is created carrying it'
        def report = new EscalationReport.CannotExecute(UntrustedText.subprocess('boom'), [denial])

        then: 'the denial is exposed exactly as constructed'
        report.denials() == [denial]
    }

    // FR1 of fix-denial-attribution-durability: an executor with no execution environment
    //     reports no denials, and the empty list is the normal case.
    def "CannotExecute accepts an empty denials list"() {
        when: 'a CannotExecute report is created with no denials'
        def report = new EscalationReport.CannotExecute(UntrustedText.subprocess('boom'), [])

        then: 'the denials list is empty'
        report.denials().isEmpty()
    }

    // FR1: denials are copied on construction — later source mutation cannot leak in
    def "CannotExecute denials are defensively copied from the source"() {
        given: 'a mutable source list holding one denial'
        def denial = Denial.unidentified(new Finding('egress denied: POST paste.example/api', null, null))
        def source = [denial]

        when: 'a CannotExecute is created and the source is then mutated'
        def report = new EscalationReport.CannotExecute(UntrustedText.subprocess('boom'), source)
        source.add(Denial.unidentified(new Finding('sneaked in', null, null)))

        then: 'the report keeps its original single denial'
        report.denials() == [denial]
    }

    // FR1: the exposed denials list is unmodifiable — it is carried verbatim
    def "CannotExecute denials are unmodifiable"() {
        given: 'a CannotExecute report carrying one denial'
        def report = new EscalationReport.CannotExecute(UntrustedText.subprocess('boom'), [
            Denial.unidentified(new Finding('egress denied', null, null))
        ])

        when: 'a caller tries to add a denial'
        report.denials().add(Denial.unidentified(new Finding('another', null, null)))

        then: 'the modification is rejected'
        thrown(UnsupportedOperationException)
    }

    // FR10: an attempt limit below one makes no sense — zero and negative are rejected
    def "AttemptsExhausted rejects a limit below one with the component named"() {
        when: 'an AttemptsExhausted is created with a limit below one'
        new EscalationReport.AttemptsExhausted(limit)

        then: 'construction fails and the message names the component'
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('AttemptsExhausted.limit')

        where:
        limit << [0, -1, -7]
    }

    // FR10: a decision that asks nothing cannot be answered — a blank question is rejected
    def "DecisionNeeded rejects a blank question with the component named"() {
        when: 'a DecisionNeeded is created with a blank question'
        new EscalationReport.DecisionNeeded(UntrustedText.agent(question), ConsultOptions.ofGnome([]))

        then: 'construction fails and the message names the blank component'
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('DecisionNeeded.question')

        where:
        question << ['', '   ', '\t', ' \n']
    }

    // FR10: an open-ended decision carries no options — an empty options list is valid
    def "DecisionNeeded accepts an empty options list"() {
        when: 'a DecisionNeeded is created with no options'
        def report = new EscalationReport.DecisionNeeded(UntrustedText.agent('Open question?'), ConsultOptions.ofGnome([]))

        then: 'the options list is empty'
        report.options().gnome().isEmpty()
    }

    // FR10: options are copied on construction — later source mutation cannot leak in
    def "DecisionNeeded options are defensively copied from the source"() {
        given: 'a mutable source list'
        def source = [UntrustedText.agent('a')]

        when: 'a DecisionNeeded is created and the source is then mutated'
        def report = new EscalationReport.DecisionNeeded(UntrustedText.agent('Pick one?'), ConsultOptions.ofGnome(source))
        source.add(UntrustedText.agent('sneaked in'))

        then: 'the report keeps its original single option'
        report.options().gnome()*.forLog() == ['a']
    }

    // FR10: the exposed options list is unmodifiable — it is carried verbatim
    def "DecisionNeeded options are unmodifiable"() {
        given: 'a DecisionNeeded report'
        def report = new EscalationReport.DecisionNeeded(
                UntrustedText.agent('Pick one?'), ConsultOptions.ofGnome([UntrustedText.agent('a')]))

        when: 'a caller tries to add an option'
        report.options().gnome().add(UntrustedText.agent('b'))

        then: 'the modification is rejected'
        thrown(UnsupportedOperationException)
    }

    // FR10: CannotVerify.reason is required — a report must state why verification failed
    def "CannotVerify rejects a blank reason with the component named"() {
        when: 'a CannotVerify is created with a blank reason'
        new EscalationReport.CannotVerify(
                sampleCheck(), UntrustedText.tracker(reason), UntrustedText.tracker('details'))

        then: 'construction fails and the message names the blank component'
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('CannotVerify.reason')

        where:
        reason << ['', '   ', '\t', ' \n']
    }

    // FR10: CannotVerify.details may be empty — an adapter need not always have a stack trace
    def "CannotVerify accepts empty details"() {
        when: 'a CannotVerify is created with empty details'
        def report = new EscalationReport.CannotVerify(
                sampleCheck(), UntrustedText.tracker('CI unavailable'), UntrustedText.tracker(''))

        then: 'the details are the empty string'
        report.details().forLog() == ''
    }

    // FR10: the stale stage is required — the report names the missing stage
    def "PipelineMismatch rejects a blank stale stage with the component named"() {
        when: 'a PipelineMismatch is created with a blank staleStage'
        new EscalationReport.PipelineMismatch(new MismatchCause.StaleStage(UntrustedText.branchDocument(staleStage)))

        then: 'construction fails and the message names the blank component'
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('MismatchCause.StaleStage.stage')

        where:
        staleStage << ['', '   ', '\t', ' \n']
    }

    // FR13 of define-executor-contract: an executor version cause names the executor and both versions
    def "PipelineMismatch rejects a blank #component of an executor version cause"() {
        when:
        new MismatchCause.ExecutorVersion(
                UntrustedText.manifest(executor), UntrustedText.branchDocument(recorded), UntrustedText.subprocess(current))

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('MismatchCause.ExecutorVersion.' + component)

        where:
        component | executor | recorded | current
        'executor' | ' ' | '1' | '2'
        'recorded' | 'acme' | '' | '2'
        'current' | 'acme' | '1' | ' \n'
    }

    // FR10: CannotExecute.cause is required — the preserved stack trace must be present
    def "CannotExecute rejects a blank cause with the component named"() {
        when: 'a CannotExecute is created with a blank cause'
        new EscalationReport.CannotExecute(UntrustedText.subprocess(cause), [])

        then: 'construction fails and the message names the blank component'
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('CannotExecute.cause')

        where:
        cause << ['', '   ', '\t', ' \n']
    }

    // FR7 of define-executor-contract: BudgetExhausted carries the bound it was built with
    def "BudgetExhausted exposes its bound as constructed"() {
        expect:
        new EscalationReport.BudgetExhausted(UntrustedText.agent('tokens 1000')).bound() == UntrustedText.agent('tokens 1000')
    }

    // FR7 of define-executor-contract: a budget report that names no bound is refused, naming it
    def "BudgetExhausted rejects a blank bound with the component named"() {
        when:
        new EscalationReport.BudgetExhausted(UntrustedText.agent(bound))

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'EscalationReport.BudgetExhausted.bound must not be blank'

        where:
        bound << ['', '   ', '\t', ' \n']
    }
}
