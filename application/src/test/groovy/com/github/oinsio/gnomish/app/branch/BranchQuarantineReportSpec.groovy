package com.github.oinsio.gnomish.app.branch

import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * BranchQuarantineReport: the tracker-facing text of a quarantine — what was found, how much
 * automatic recovery the task had already consumed, and what a human should do next, readable
 * without factory logs.
 *
 * FR15, NFR-O2, UX2 of harden-task-branch-contract.
 */
class BranchQuarantineReportSpec extends Specification {

    private static final AbortFacts FACTS =
    new AbortFacts(4, Instant.parse('2026-08-20T10:00:00Z'), 1)

    // NFR-O2: the report names the shape and its diagnosis — for an unsupported envelope, the
    // offending file with the observed and the supported version
    // Scenario: tracker/tracker-take / The quarantine report stands without the logs
    // Scenario: tracker/tracker-take / Unsupported version is a shape, not a crash
    // Scenario: lifecycle/task-branch-contract / Unsupported envelope version is its own shape, not a parse failure
    // Scenario: lifecycle/task-branch-contract / A quarantine report stands without the logs
    def "names the offending file with the observed and supported versions"() {
        when:
        def report = BranchQuarantineReport.of('PROJ-1', new BranchShape.UnsupportedVersion('state.json', 9, 1), FACTS)

        then:
        report.contains('PROJ-1')
        report.contains('state.json')
        report.contains('9')
        report.contains('1')
    }

    // NFR-O2: the attempts consumed are stated per category — "born unreadable" and "went
    // unreadable after four automatic attempts" are different diagnoses
    // Scenario: tracker/tracker-take / The quarantine report stands without the logs
    // Scenario: lifecycle/task-branch-contract / A quarantine report stands without the logs
    def "states the attempts consumed, split by category, and that the quarantine spent none"() {
        when:
        def report = BranchQuarantineReport.of('PROJ-1', new BranchShape.Corrupt('task.json: bad json'), FACTS)

        then: 'the total and both category shares appear'
        report.contains('4')
        report.contains('3 crashed runs')
        report.contains('1 failed branch repairs')

        and: 'the report says this quarantine consumed none of them'
        report.contains('spent none')
    }

    // UX2: the operator is told what to do next, not only what happened
    def "explains what a human should do next"() {
        when:
        def report = BranchQuarantineReport.of('PROJ-1', new BranchShape.Unknown('state without task'), FACTS)

        then:
        report.contains('state without task')
        report.contains('.gnomish-task/')
        report.contains('fix or remove the offending file')
        report.toLowerCase().contains('ready')
    }

    // UX2 of fix-claim-epoch-fence: the closing hint has to be TRUE for every shape that can still
    // produce a quarantine. A Bare branch carries no .gnomish-task/ files and no offending file, so
    // it is told the truth — return the task, and report the run, because the branch is healthy and
    // the routing is not.
    def "a Bare branch is not sent looking for an offending file it does not have"() {
        when:
        def report = BranchQuarantineReport.of('PROJ-1', new BranchShape.Bare(), FACTS)

        then: 'the envelope instruction is absent'
        !report.contains('fix or remove the offending file')

        and: 'and the operator is told what is actually true of this branch'
        report.contains('no .gnomish-task/ files to inspect')
        report.contains('routing defect')
        report.toLowerCase().contains('ready')
    }

    // FR10 of fix-terminal-receipt-convergence (design D13): an Unregistered branch names no file
    // either — its remedy is the read that fetches the register, and the inspection a branch still
    // Unregistered after it needs before the task returns to ready.
    def "an Unregistered branch is told to fetch its register, not to fix a file"() {
        when:
        def report = BranchQuarantineReport.of('PROJ-1', new BranchShape.Unregistered('refs/gnomish-factory/PROJ-1', 'b' * 40), FACTS)

        then: 'the diagnosis names the missing register'
        report.contains('fetched without its factory register')
        report.contains('refs/gnomish-factory/PROJ-1')

        and: 'the next step is the fetching read of this task, then an inspection if it stays Unregistered'
        report.contains('run `gnomish status PROJ-1` to fetch')
        report.contains('still Unregistered after it has no factory register at origin')
        report.toLowerCase().contains('ready')
        !report.contains('fix or remove the offending file')
    }

    // FR23 of harden-verification-integrity (design D27, D28): a foreign range names no file
    //     either — the operator admits the range or removes it at origin, and the admission comes
    //     before the task is returned to ready.
    def "FR23: a ForeignRange branch is told to admit the range or remove it at origin"() {
        when:
        def report = BranchQuarantineReport.of('PROJ-1', new BranchShape.ForeignRange('a' * 40, 'b' * 40), FACTS)

        then: 'the diagnosis names the register and the tip'
        report.contains('a foreign range')
        report.contains('a' * 40)
        report.contains('b' * 40)

        and: 'the next step is the admission of this task, or the removal at origin'
        report.contains('run `gnomish admit PROJ-1` before returning the task to the ready state')
        report.contains("remove them from origin's branch")
        !report.contains('fix or remove the offending file')
    }

    // FR23 of harden-verification-integrity (design D28 rule 4): a boundary violation raised outside
    //     a round is its own diagnosis — the commit or the path it names, quoted through the
    //     tracker's inline exit since one arm quotes what git printed — with the accounting quoted
    //     and untouched, and the two ways out: the commit removed at origin, or the kept box dropped.
    def "FR23: a boundary violation is quoted as the diagnosis, through the tracker's inline exit"() {
        given:
        def reason = UntrustedText.subprocess('commit cccc touched .gnomish-task/state.json @maintainer')
        assert reason.forCommentInline() != 'commit cccc touched .gnomish-task/state.json @maintainer'

        when:
        def report = BranchQuarantineReport.ofViolation('PROJ-1', reason, FACTS)

        then:
        report.startsWith('Boundary violation: the resume of PROJ-1 was refused')
        report.contains(reason.forCommentInline())
        !report.contains('@maintainer')
        report.contains('Neither the task branch nor its factory register moved')
        report.contains('Recovery attempts consumed so far: 4 (3 crashed runs, 1 failed branch repairs);'
                + ' this quarantine spent none of them.')
        report.contains("remove the commit the refusal names from origin's task branch")
        report.contains('`gnomish take PROJ-1 --discard-work`')
    }

    // UX2 of model-task-run-aggregate (design D3 as amended 2026-12-20): a delivered task whose
    // record cannot be read is told that it was delivered, that only its finish is owed, and why
    // the factory cannot post it, with the attempts quoted and none spent.
    def "UX2: the delivered form says the task was delivered, that only its finish is owed, and gives the diagnosis"() {
        when:
        def report = BranchQuarantineReport.ofDelivered('PROJ-1', new BranchShape.UnsupportedVersion('task.json', 1, 2), FACTS)

        then:
        report == 'Delivered task not finished: the task branch for PROJ-1 is delivered, and only its finish in the' +
                ' tracker is owed, but the record of its completed commit classifies as task.json declaring version 1' +
                ' where this factory supports 2, so the factory cannot post the finish from it. Neither the task branch' +
                ' nor its factory register moved; retrying would read the same commit again, so the factory stops on' +
                ' the first read instead of looping. Recovery attempts consumed so far: 4 (3 crashed runs, 1 failed' +
                ' branch repairs); this quarantine spent none of them. Next: the work is delivered; close the task in' +
                ' the tracker by hand.'
    }

    def "UX2: the delivered quarantine names the delivery and the file, and the ordinary one does not claim a delivery"() {
        given:
        def shape = new BranchShape.Corrupt('state.json: not a document')

        expect:
        with(BranchQuarantineException.ofDeliveredRecord('PROJ-1', shape)) {
            delivered()
            it.shape() == shape
            message == 'the task branch for PROJ-1 is delivered, but the record of its completed commit classifies as' +
                    ' corrupt content (state.json: not a document), so its finish in the tracker cannot be posted' +
                    ' from it; a human has to close the task'
        }
        !new BranchQuarantineException('PROJ-1', shape).delivered()
    }
}
