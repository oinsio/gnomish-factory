package com.github.oinsio.gnomish.app.take

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.git.RecordedDecision
import com.github.oinsio.gnomish.app.port.git.RecordedOutcome
import com.github.oinsio.gnomish.app.port.git.TaskStoreGit
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.port.tracker.TrackerUnavailableException
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.HumanAuthor
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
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

    private static TaskState withRound() {
        def round = AttemptRecords.of(0, AttemptRecord.Result.PASSED, AT, [], ExecutorUsage.none(), [], new Stop.None())
        TaskState.atStageStart('build').recordUnburnedRound(round, ExecutorVersions.none())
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
        'Answered, the arbiter\'s last' | [HUMANS, ARBITERS] | TaskState.atStageStart('build') | null || 1
        'Answered, a renamed arbiter\'s last' | [RENAMED] | TaskState.atStageStart('build') | null || 1
        'an outcome is recorded' | [ARBITERS] | TaskState.atStageStart('build') | new RecordedOutcome.Paused('build') || 0
        'a round ran since' | [ARBITERS] | withRound() | null || 0
        'no decision recorded' | [] | TaskState.atStageStart('build') | null || 0
        'a tracker reply last' | [ARBITERS, HUMANS] | TaskState.atStageStart('build') | null || 0
        'an operator decision last' | [ARBITERS, OPERATORS] | TaskState.atStageStart('build') | null || 0
        'an unattributed decision last' | [ARBITERS, UNATTRIBUTED] | TaskState.atStageStart('build') | null || 0
    }
}
