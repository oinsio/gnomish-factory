package com.github.oinsio.gnomish.app

import static com.github.oinsio.gnomish.app.LawChanges.RULE_AT_GATE
import static com.github.oinsio.gnomish.app.LawChanges.RULE_AT_STAGE
import static com.github.oinsio.gnomish.app.LawChanges.RULE_CLOSED
import static com.github.oinsio.gnomish.app.LawChanges.STALE_GATE
import static com.github.oinsio.gnomish.app.LawChanges.STALE_STAGE
import static com.github.oinsio.gnomish.app.LawChanges.VERSION
import static com.github.oinsio.gnomish.app.LawChanges.changed
import static com.github.oinsio.gnomish.app.LawChanges.fixed
import static com.github.oinsio.gnomish.app.LawChanges.names
import static com.github.oinsio.gnomish.app.LawChanges.recorded
import static com.github.oinsio.gnomish.app.LawChanges.report

import com.github.oinsio.gnomish.domain.engine.VisitOpening
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * {@code gnomish run --resume} of a task whose law changed under it (FR15, design D25 of
 * add-signal-transitions), on both lifecycle media over a bare origin. A rule that is gone, a stage
 * that left the pipeline and an executor of another version each park the task with exit code 10, and
 * the return of that park judges the law again. The task's record is planted as a killed run leaves
 * it; the resumes are the real ones.
 *
 * <p>A scripted box closes no round, so a container round that opened ends as an abort of its stage,
 * where the host's ends at the stage's own park ({@link MismatchResumes#stageRun}).
 */
class RunResumeMismatchParkSpec extends Specification implements MismatchResumes {

    private static final String TASK = 'MISMATCH-1'
    private static final List<String> MEDIA = ['host', 'container']

    private static final List<String> RETURNED_AND_PARKED = [
        'gnomish: task resumed',
        'gnomish: task escalated'
    ]

    @TempDir
    Path tempDir

    // Scenario: cli/manual-run / A pipeline mismatch on resume parks and exits 10
    // Scenario: cli/manual-run / A pipeline mismatch is an escalation, never an internal error
    // Scenario: pipeline/stage-transitions / A rule that no longer allows the source counts as gone
    def "FR15: on #medium, #cause parks the task and exits 10 with the report and the return path, and no round runs"() {
        given:
        def m = mediumOf(medium)
        m.record(TASK, recorded(cause))
        def history = new BranchHistory(m.origin(), TASK)
        def before = history.tip()

        when:
        def end = m.resume(TASK, changed(cause, m), 'plain-round', null)

        then: 'an escalation of its own exit code, already reported, so no stack trace follows'
        reportOf(end) == report(cause)
        new RunExitCodeMapper().getExitCode(end.stop) == 10
        RunExceptionReporting.calmLine(end.stop, null, null) == ''

        and: 'stdout names what no longer matches and how to continue'
        names(cause).every { end.printed.contains(it) }
        end.printed.contains('To continue: gnomish run --dir=')
        end.printed.contains("--resume=${TASK} [--decision=")

        and: 'the park is the one commit, and the state is as it was recorded'
        history.after(before).size() == 1
        parkedReport(history) == report(cause)
        history.state(history.tip()) == history.state(before)

        where:
        [medium, cause] << [
            MEDIA,
            [
                RULE_AT_STAGE,
                RULE_AT_GATE,
                RULE_CLOSED,
                STALE_STAGE,
                STALE_GATE,
                VERSION
            ]
        ].combinations()
    }

    // Scenario: cli/manual-run / A returned pipeline mismatch that still holds parks again
    def "FR15: on #medium, the return of #cause under the same law parks again with the same report and position"() {
        given: 'a parked mismatch'
        def m = mediumOf(medium)
        m.record(TASK, recorded(cause))
        def law = changed(cause, m)
        m.resume(TASK, law, 'plain-round', null)
        def history = new BranchHistory(m.origin(), TASK)
        def parked = history.tip()

        when:
        def end = m.resume(TASK, law, 'plain-round', null)

        then:
        reportOf(end) == report(cause)
        new RunExitCodeMapper().getExitCode(end.stop) == 10
        names(cause).every { end.printed.contains(it) }

        and: 'a stage is returned and parked anew; a gate is not approved, so its recorded park stands and nothing is written'
        history.after(parked).collect { history.subject(it) } == commits
        parkedReport(history) == report(cause)
        history.position(history.tip()) == recorded(cause).position()
        history.state(history.tip()).attempts().isEmpty()

        where:
        medium | cause || commits
        'host' | STALE_STAGE || RETURNED_AND_PARKED
        'container' | STALE_STAGE || RETURNED_AND_PARKED
        'host' | VERSION || RETURNED_AND_PARKED
        'container' | VERSION || RETURNED_AND_PARKED
        'host' | RULE_AT_GATE || []
        'container' | RULE_AT_GATE || []
        'host' | STALE_GATE || []
        'container' | STALE_GATE || []
    }

    // Scenario: cli/manual-run / A returned gone rule at a stage runs the stage
    // Scenario: pipeline/stage-transitions / A human's return of a gone rule at a stage runs the stage
    def "FR15: on #medium, the return of a gone rule at a stage opens a visit of the human's own, and the stage runs under the same law"() {
        given:
        def m = mediumOf(medium)
        m.record(TASK, recorded(RULE_AT_STAGE))
        def law = changed(RULE_AT_STAGE, m)
        m.resume(TASK, law, 'plain-round', null)
        def history = new BranchHistory(m.origin(), TASK)
        def parked = history.tip()

        when:
        def end = m.resume(TASK, law, 'plain-round', null)

        then:
        returned(history, history.after(parked).first(), recorded(RULE_AT_STAGE))
        stageRun(end) == 'build'

        where:
        medium << MEDIA
    }

    // Scenario: cli/manual-run / A returned pipeline mismatch continues once the law is fixed
    // Scenario: pipeline/stage-transitions / A parked mismatch continues when the rule is back
    def "FR15: on #medium, the return of #cause once the law is fixed clears the park in one commit and continues from the recorded position"() {
        given:
        def m = mediumOf(medium)
        m.record(TASK, recorded(cause))
        m.resume(TASK, changed(cause, m), 'plain-round', null)
        def history = new BranchHistory(m.origin(), TASK)
        def parked = history.tip()

        when:
        def end = m.resume(TASK, fixed(cause, m), 'plain-round', null)

        then:
        returned(history, history.after(parked).first(), recorded(cause))
        stageRun(end) == 'build'

        where:
        [medium, cause] << [
            MEDIA,
            [
                RULE_AT_STAGE,
                STALE_STAGE,
                VERSION
            ]
        ].combinations()
    }

    // D25: a decision with the return of a mismatch at a stage is recorded as on any escalation with no question
    def "FR15: on #medium, a decision given with the return of #cause is recorded in the commit that clears the park"() {
        given:
        def m = mediumOf(medium)
        m.record(TASK, recorded(cause))
        m.resume(TASK, changed(cause, m), 'plain-round', null)
        def history = new BranchHistory(m.origin(), TASK)
        def parked = history.tip()

        when:
        m.resume(TASK, changed(cause, m), 'plain-round', 'go on without it')
        def decided = history.after(parked).first()

        then:
        history.outcome(decided) == null
        history.decisionBodies(decided) == ['go on without it']
        history.state(decided).visit().opening() == VisitOpening.DECIDED
        history.position(decided) == recorded(cause).position()

        where:
        [medium, cause] << [
            MEDIA,
            [RULE_AT_STAGE, STALE_STAGE]
        ].combinations()
    }
}
