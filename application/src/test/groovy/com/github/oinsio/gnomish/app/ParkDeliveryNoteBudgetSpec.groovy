package com.github.oinsio.gnomish.app

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.git.ParkDeliveryVerdict
import com.github.oinsio.gnomish.app.port.tracker.InstanceId
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.app.take.ParkTransition
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeRetries
import com.github.oinsio.gnomish.status.TrackerCommentLimit
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * FR8, NFR-R3, design D16 as amended 2026-12-07 of add-decision-arbiter (task 6.4a): the delivery
 * note of a park whose push to origin failed is a part of the comment fit, after the return path —
 * so a park comment that fills the budget leaves through the real {@code GuardedPark} and the
 * comment budget backstop within the budget, the note whole, and the backstop cuts nothing.
 *
 * <p>The note is as long as a tracker's task id can make it: the names built from the id are bounded
 * by nothing the fit can read, which is why no reserve is held back for them. It is the longer of the
 * two notes {@code ParkDeliveryNotes} of the git adapter writes, in that class's own words: the
 * unverified one, whose check and push each name the branch and the register in full (FR10, UX3 of
 * fix-torn-pair-read), so the id stands in it five times.
 */
class ParkDeliveryNoteBudgetSpec extends Specification {

    static final TaskRef REF = new TaskRef('PROJ-1')
    static final InstanceId INSTANCE = new InstanceId('gnomish', 'ab12cd')
    static final Instant AT = Instant.parse('2026-12-07T10:00:00Z')
    static final String TASK = 'PROJ-1-' + 'b' * 1_500
    static final String BOTH_REFS = "refs/heads/gnomish/${TASK} refs/gnomish-factory/${TASK}"
    static final String NOTE = "Note: this park's delivery to origin could not be verified — the push of branch " +
    "gnomish/${TASK} was cut off on its deadline and origin did not answer the re-check, so the remote may or " +
    "may not carry the recorded outcome. Check with (git ls-remote origin ${BOTH_REFS}) and push it from this " +
    "machine (git push --atomic origin ${BOTH_REFS}) if it is missing, before resuming this task elsewhere."
    static final TaskContext DECIDED = new TaskContext('PROJ-1', UntrustedText.tracker('t'), UntrustedText.tracker('b'),
    (1..60).collect {
        new Decision("decision ${it} " + 'd' * 600, 'build', 'tracker', AT, DecisionScope.TASK)
    })

    Tracker delegate = Mock()
    Tracker tracker = new CommentBudgetTracker(delegate)

    def setup() {
        delegate.fetchTask(REF) >> TrackerTaskFixtures.taskWith(REF, new TrackerTaskState.Working(INSTANCE.value()))
    }

    private static ParkTransition pushFailed() {
        new ParkTransition.Fresh({
            new ParkDeliveryVerdict.Undelivered(NOTE)
        } as ParkTransition.ParkIntent, {})
    }

    // Scenario: observability/status-report / A delivery note does not push a fitted comment over the budget
    def "an escalation park comment filling the budget is published within it with the delivery note whole and no cut"() {
        given:
        def logs = LogCaptureSupport.attach(CommentBudgetTracker, Level.WARN)
        def question = new EscalationReport.DecisionNeeded(UntrustedText.agent('Which approach?'), ConsultOptions.ofGnome([
            UntrustedText.agent('A'),
            UntrustedText.agent('B')
        ]))
        String posted = null

        when:
        def result = TakeEscalationExit.exit(new TaskOutcome.Escalated(StartStates.at('build'), DECIDED, question),
                TrackerTaskFixtures.orderFor(REF, tracker, INSTANCE), VirtualTimeRetries.terminalWrite(), pushFailed())

        then: 'the decision list made room; the note follows the return path whole'
        1 * delegate.park(REF, ParkReason.ESCALATION, _) >> { _, __, String text ->
            posted = text
        }
        posted.length() <= TrackerCommentLimit.BUDGET_CHARS
        posted.contains('decisions not listed here')
        posted.endsWith(EscalationParkComment.REPLY_REQUIRED_RETURN_PATH + '\n' + NOTE)
        (result as TakeResult.AwaitingHuman).report() == posted

        and: 'the backstop cut nothing'
        logs.list.isEmpty()

        cleanup:
        logs?.detach()
    }

    def "a checkpoint report filling the budget is published within it with the delivery note whole and no cut"() {
        given:
        def logs = LogCaptureSupport.attach(CommentBudgetTracker, Level.WARN)
        String posted = null

        when:
        def result = new TakePauseExit(RecordedHistoryFixtures.none()).finish(
                new TaskOutcome.Paused(StartStates.at('verify'), DECIDED, 'build'),
                'gnomish/PROJ-1',
                TrackerTaskFixtures.orderFor(REF, tracker, INSTANCE),
                VirtualTimeRetries.terminalWrite(),
                pushFailed())

        then:
        1 * delegate.park(REF, ParkReason.CHECKPOINT, _) >> { _, __, String text ->
            posted = text
        }
        posted.length() <= TrackerCommentLimit.BUDGET_CHARS
        posted.contains('decisions not listed here')
        posted.endsWith('Review the work, then move the task back to ready to continue. A reply in the tracker is optional and is recorded as a decision.\n' + NOTE)
        (result as TakeResult.AwaitingHuman).report() == posted

        and:
        logs.list.isEmpty()

        cleanup:
        logs?.detach()
    }
}
