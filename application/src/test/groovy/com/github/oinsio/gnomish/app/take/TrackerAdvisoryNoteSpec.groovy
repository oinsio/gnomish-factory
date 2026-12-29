package com.github.oinsio.gnomish.app.take

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.git.RecordedDecision
import com.github.oinsio.gnomish.app.port.git.TaskStoreGit
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.port.tracker.TrackerUnavailableException
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.EntryReason
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.HumanAuthor
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RefusedSignal
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TransitionCounts
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.SignalFindings
import com.github.oinsio.gnomish.domain.engine.fake.SignalledVisits
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification

/**
 * FR8, NFR-R1, UX3 of add-decision-arbiter (design D9, D12 step 5): the advisory note is posted from
 * the one read of the branch's last decision, never blocks the work when it cannot be, and is
 * re-posted by a pickup exactly when the tip is {@code Answered} with a decision an arbiter wrote
 * last — authorship judged by {@link HumanAuthor#arbiterWrote}, never by the current law (D9 as
 * amended 2026-12-07).
 */
class TrackerAdvisoryNoteSpec extends Specification {

    static final TaskRef REF = new TaskRef('PROJ-1')
    static final Path CLONE = Path.of('/tmp/gnomish-clone')
    static final String COMMIT = '0123456789abcdef0123456789abcdef01234567'
    static final Instant AT = Instant.parse('2026-12-07T09:00:00Z')
    static final Decision ARBITERS = new Decision('keep it', 'build', 'opus', AT, DecisionScope.TASK)
    static final Decision RENAMED = new Decision('keep it', 'build', 'opus-old', AT, DecisionScope.TASK)
    static final Decision HUMANS = new Decision('keep it', 'build', HumanAuthor.TRACKER.token(), AT, DecisionScope.TASK)
    static final Decision OPERATORS = new Decision('keep it', 'build', HumanAuthor.OPERATOR.token(), AT, DecisionScope.TASK)
    static final Decision UNATTRIBUTED = new Decision('keep it', 'build', null, AT, DecisionScope.TASK)

    Tracker tracker = Mock()
    TaskStoreGit store = Mock()
    TrackerAdvisoryNote note = new TrackerAdvisoryNote(tracker, REF, store, CLONE)

    private static TaskContext contextWith(List<Decision> decisions) {
        new TaskContext('PROJ-1', UntrustedText.tracker('t'), UntrustedText.tracker('b'), decisions)
    }

    private static TaskState withRound(TaskState state) {
        def round = AttemptRecords.of(0, AttemptRecord.Result.QUALITY_FAILURE, AT, [], ExecutorUsage.none(), [], new Stop.None())
        state.recordUnburnedRound(round, ExecutorVersions.none())
    }

    /**
     * A tip a decision commit froze: a round asked, the decision opened the next visit, no round
     * since. The live decision commit still carries the visit until task 6.4 of
     * model-task-run-aggregate, so the transition is called here.
     */
    private static TaskState decided() {
        withRound(StartStates.at('build')).decided()
    }

    // FR8, D9: the note is the one read's decision rendered by the one renderer, posted on the claimed task
    def "FR8: posting reads the branch's last decision and posts its rendered note"() {
        given:
        def recorded = new RecordedDecision(ARBITERS, 2, COMMIT)
        store.lastDecision(CLONE, 'PROJ-1') >> Optional.of(recorded)

        when:
        note.post('PROJ-1')

        then:
        1 * tracker.postNote(REF, AdvisoryNoteText.of(recorded))
    }

    // FR8, D9 (work does not block): a read that throws, an empty read and a refused note are one WARN each, never a throw
    def "FR8: a note that cannot be posted (#label) logs one GF203 warning naming the task and does not throw"() {
        given:
        store.lastDecision(CLONE, 'PROJ-1') >> read
        tracker.postNote(_, _) >> {
            throw new TrackerUnavailableException('down')
        }

        when:
        def logs = LogCaptureSupport.capture(TrackerAdvisoryNote, Level.WARN) {
            note.post('PROJ-1')
        }

        then:
        noExceptionThrown()
        logs.size() == 1
        logs[0].level == Level.WARN
        logs[0].formattedMessage.startsWith(OperatorEvent.ADVISORY_NOTE_NOT_POSTED.head())
        logs[0].formattedMessage.contains("task PROJ-1's decision ${named} was not posted")
        (logs[0].throwableProxy != null) == thrown

        where:
        label | read | named | thrown
        'the tracker refuses it' | Optional.of(new RecordedDecision(ARBITERS, 3, COMMIT)) | '#3' | true
        'no decision is recorded' | Optional.empty() | '(its number unread)' | false
    }

    // FR8: a branch read that throws is the same single warning, carrying the cause
    def "FR8: a branch read that throws logs one GF203 warning with its cause and posts nothing"() {
        given:
        store.lastDecision(CLONE, 'PROJ-1') >> {
            throw new IllegalStateException('unreadable')
        }

        when:
        def logs = LogCaptureSupport.capture(TrackerAdvisoryNote, Level.WARN) {
            note.post('PROJ-1')
        }

        then:
        0 * tracker.postNote(_, _)
        logs*.formattedMessage.every {
            it.startsWith(OperatorEvent.ADVISORY_NOTE_NOT_POSTED.head())
        }
        logs.size() == 1
        logs[0].throwableProxy.message == 'unreadable'
    }

    // NFR-R1, D12 step 5: only an Answered tip whose last decision an arbiter wrote owes the note
    // Scenario: pipeline/decision-arbiter / A human decision is never read as an arbiter's
    def "NFR-R1: a pickup re-posts the note only for an Answered tip with an arbiter's decision last (#label)"() {
        given:
        store.lastDecision(CLONE, 'PROJ-1') >> Optional.of(new RecordedDecision(ARBITERS, 1, COMMIT))

        when:
        note.repostIfOwed('PROJ-1', contextWith(decisions), state, outcome)

        then:
        posts * tracker.postNote(REF, _)

        where:
        label | decisions | state | outcome || posts
        'Answered, the arbiter\'s last' | [HUMANS, ARBITERS] | decided() | null || 1
        'Answered, a renamed arbiter\'s last' | [RENAMED] | decided() | null || 1
        'the arbiter\'s signal moved the task, no round since' | [ARBITERS] | signalled(SignalSource.ARBITER) | null || 1
        'the arbiter\'s signal was refused, the park not recorded' | [ARBITERS] | refused() | null || 1
        'a round\'s own signal was refused after the arbiter decided, the park not recorded' | [ARBITERS] | refusedRound() | null || 0
        'the arbiter\'s signal was refused and the park is recorded' | [ARBITERS] | refused() | new RecordedOutcome.Escalated(new EscalationReport.AttemptsExhausted(1)) || 0
        'a round\'s own signal moved the task since' | [ARBITERS] | signalled(SignalSource.STAGE) | null || 0
        'an outcome is recorded' | [ARBITERS] | decided() | new RecordedOutcome.Paused('build') || 0
        'a round ran since' | [ARBITERS] | withRound(decided()) | null || 0
        'no decision recorded' | [] | decided() | null || 0
        'a tracker reply last' | [ARBITERS, HUMANS] | decided() | null || 0
        'an operator decision last' | [ARBITERS, OPERATORS] | decided() | null || 0
        'an unattributed decision last' | [ARBITERS, UNATTRIBUTED] | decided() | null || 0
    }

    private static final RuleRef RULE = new RuleRef('build', new Signal('plan-invalid'))

    private static TaskState signalled(SignalSource source) {
        def visit = SignalledVisits.opened(2, RULE, source)
        new TaskState(new Position.AtStage('plan'), visit, 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0,
        TransitionCounts.recorded([visit], 1), Optional.empty(), Optional.empty())
    }

    private static TaskState refused() {
        withRound(StartStates.at('build')).refusing(new RefusedSignal(new EntryReason(RULE, SignalSource.ARBITER), []))
    }

    /** The visit the arbiter's decision opened, whose first round passed with a signal a limit refused (row 14). */
    private static TaskState refusedRound() {
        withRound(decided()).refusing(new RefusedSignal(new EntryReason(RULE, SignalSource.STAGE), SignalFindings.TWO))
    }

    // FR3 of model-task-run-aggregate, D4: the opening is read from the visit record
    // Scenario: pipeline/decision-arbiter / A kill after an arbiter's decision commit posts the note at the next pickup
    def "FR3: a tip whose visit an arbiter's decision opened, no round since, has the note posted again"() {
        given:
        def recorded = new RecordedDecision(ARBITERS, 1, COMMIT)
        store.lastDecision(CLONE, 'PROJ-1') >> Optional.of(recorded)

        when:
        note.repostIfOwed('PROJ-1', contextWith([ARBITERS]), decided(), null)

        then:
        1 * tracker.postNote(REF, AdvisoryNoteText.of(recorded))
    }

    // FR3 of model-task-run-aggregate, D4: a visit a bare return opened owes no note, whoever decided last;
    // neither does a visit the start opened, nor a state that records no visit
    // Scenario: pipeline/decision-arbiter / A bare return after an older arbiter decision posts no note
    def "FR3: a tip whose visit #label, no round since, posts no note though an arbiter decided last"() {
        given:
        store.lastDecision(CLONE, 'PROJ-1') >> Optional.of(new RecordedDecision(ARBITERS, 1, COMMIT))

        when:
        note.repostIfOwed('PROJ-1', contextWith([ARBITERS]), state, null)

        then:
        0 * tracker.postNote(_, _)
        0 * store.lastDecision(_, _)

        where:
        label | state
        'a bare return opened' | withRound(decided()).resumed()
        'the start opened' | StartStates.at('build')
        'is not recorded' | StartStates.inFirstVisit(new Position.AtStage('build'), 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 1)
    }
}
