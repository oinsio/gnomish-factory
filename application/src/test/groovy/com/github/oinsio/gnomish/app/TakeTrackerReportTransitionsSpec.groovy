package com.github.oinsio.gnomish.app

import static com.github.oinsio.gnomish.app.TransitionReportFixtures.*

import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.TransitionCounts
import com.github.oinsio.gnomish.status.TrackerCommentLimit
import spock.lang.Specification

/**
 * What the checkpoint and finish reports say of a task's transitions (design D21 of
 * add-signal-transitions), read from the text the real exits publish on the tracker, under the
 * definition of the run that reports. The lines themselves are {@code StatusTransitionsSpec}'s.
 *
 * <p>Implements FR16 of add-signal-transitions (task 4.6).
 */
class TakeTrackerReportTransitionsSpec extends Specification {

    /** The lines of {@code report} between its stage line and the first blank line or decision list. */
    private static List<String> standing(String report) {
        report.readLines().drop(2).takeWhile {
            !it.isEmpty() && !it.startsWith('Decisions') && !it.startsWith('Rounds')
        }
    }

    // Scenario: tracker/tracker-take / A checkpoint report names where an approval leads
    def "FR16: the checkpoint report of a gate with a pending signal names the signal and the stage an approval leads to"() {
        when:
        def report = checkpoint(gated(TransitionCounts.none()))

        then: 'the visit and the signal, with no law line, since the report was read against its own run'
        standing(report) == [
            'Visit: 6 (opened advanced)',
            'Pending signal: changes-needed (from the stage); an approval leads to fix-code'
        ]

        and: 'the gate and the way on are named as before'
        report.readLines()[1] == "Stage: awaiting approval after 'review'"
        report.endsWith("Stage 'review' passed. Awaiting approval.\n"
                + 'Review the work, then move the task back to ready to continue. A reply in the tracker is optional and is recorded as a decision.')
    }

    // Scenario: tracker/tracker-take / A checkpoint report shows the counts against their limits
    def "FR16: the checkpoint report after two transitions of one rule shows them against the rule and the task limit"() {
        expect:
        standing(checkpoint(gated(taken(2)))) == [
            'Visit: 6 (opened advanced)',
            'Transitions since the last human act:',
            '  review/changes-needed: 2 of 5',
            '  task: 2 of 15',
            '  lifetime: 2',
            'Pending signal: changes-needed (from the stage); an approval leads to fix-code'
        ]
    }

    // Scenario: tracker/tracker-take / A finish report shows the lifetime total
    def "FR16: the finish report of a task with three transitions shows the lifetime total: #label"() {
        expect: 'no visit line, since no stage is visited at the end of the pipeline'
        standing(finish(finished(counts))) == [
            'Transitions since the last human act:'
        ] + working + ['  lifetime: 3']

        where:
        label | counts | working
        'no human acted' | taken(3) | [
            '  review/changes-needed: 3 of 5',
            '  task: 3 of 15'
        ]
        'a human acted after them' | taken(0, 3) | ['  task: 0 of 15']
    }

    // Scenario: tracker/tracker-take / A report of a task with no transition has no transition section
    def "FR16: the finish report of a task that took no transition says nothing of transitions or of the law"() {
        when:
        def report = finish(finished(TransitionCounts.none()))

        then:
        standing(report).isEmpty()
        [
            'Transitions',
            'lifetime',
            'Pending signal',
            'Law'
        ].every {
            !report.contains(it)
        }
    }

    // D21: the visit, the counts and the pending signal are head lines, which the fit never shortens:
    //     a human approving the gate must see where the approval leads, however long the history is.
    def "FR16: a checkpoint report cut to the comment budget keeps the visit, the counts and the pending signal"() {
        given:
        def decisions = (1..60).collect {
            new Decision("decision ${it} " + 'd' * 600, 'implement', 'alice', null, null, DecisionScope.TASK)
        }

        when:
        def report = checkpoint(gated(taken(2)), law(), context(decisions))

        then: 'the decision list was shortened'
        report.length() <= TrackerCommentLimit.BUDGET_CHARS
        report.contains('decisions not listed here')

        and: 'the standing was not'
        standing(report) == standing(checkpoint(gated(taken(2))))
    }

    // NFR-S1: stage names come from the target repository's law and from the task branch. A signal's
    //     grammar holds no character a comment acts on (SignalSpec), so its name is printed as it stands
    def "FR16: a stage name can neither ping a team nor open a line in the checkpoint report"() {
        given:
        def gate = '@team\nBranch: forged'
        def signal = 'see-12'
        def counts = taken(1, 1, gate, signal)

        when:
        def report = checkpoint(gated(counts, gate, signal), law(gate, signal, '@owners see #12'))

        then:
        !report.contains('@team')
        !report.contains('@owners')
        !report.contains('#12')
        !report.readLines().any {
            it.startsWith('Branch: forged')
        }

        and: 'the names are still readable: the stage line, the count, the pending signal and the closing line'
        report.count('team\\nBranch: forged') == 3
        report.count('see-12') == 2
        report.contains('owners see #​12')
    }
}
