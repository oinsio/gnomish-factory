package com.github.oinsio.gnomish.app.killpoint

import static com.github.oinsio.gnomish.app.GateReplies.MISTYPED
import static com.github.oinsio.gnomish.app.GateReplies.SEND_BACK
import static com.github.oinsio.gnomish.app.GateReplies.warnings

import com.github.oinsio.gnomish.adapter.tracker.inmemory.CorrespondenceEntry
import com.github.oinsio.gnomish.app.GateReplies
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * A task whose thread holds a comment a human wrote before the factory ever turned to anyone, returned
 * with no reply and picked up by a real {@code take} on both media over a bare origin (design D26 of
 * add-signal-transitions): the comment answers nothing, whatever it says.
 *
 * <p>Implements FR10, FR11 of add-signal-transitions (task 7.5b).
 */
class TakeOlderCommentSpec extends Specification implements GateReturns {

    private static final List<String> MEDIA = ['host', 'container']
    private static final String REMARK = 'this looks like a duplicate of #90'

    @TempDir
    Path root

    private void commentedBeforeThePark(String text) {
        world.trackerHarness.reply(world.ref, text, Instant.parse('2026-12-26T00:00:00Z'))
    }

    private List<CorrespondenceEntry> acknowledges() {
        world.trackerHarness.thread(world.ref).findAll {
            it.kind() == CorrespondenceEntry.Kind.ACK
        }
    }

    // Scenario: tracker/tracker-port / A comment posted before the first park is no reply
    // Scenario: tracker/tracker-take / Returned checkpoint is approved before the run continues
    def "on #medium, a checkpoint returned with no reply is approved with no decision, though the thread holds the older comment '#comment'"() {
        given:
        worldAt(root, medium, TakeGateReplySpec.plainPass())
        commentedBeforeThePark(comment)
        parkedAtCheckpoint()

        when:
        def warned = warnings { returnedWith() }
        def commits = history.after(parked)

        then: 'the approval comes first, and no commit of the run holds a decision'
        GateReplies.approved(history.state(parked), history.state(commits.first()))
        commits.every { history.decisionBodies(it).isEmpty() }
        world.agentRounds.call() == 1

        and: 'nothing was acknowledged, and nothing refused'
        acknowledges().isEmpty()
        warned.every { !it.contains('GF228') }

        where:
        [medium, comment] << [
            MEDIA,
            [REMARK, MISTYPED, SEND_BACK]
        ].combinations()
    }

    // Scenario: tracker/tracker-port / A comment posted before the first park is no reply
    def "on #medium, a question returned with no reply is asked again, though the thread holds an older comment"() {
        given:
        freshWorld(root, medium)
        commentedBeforeThePark(REMARK)
        def asked = new EscalationReport.DecisionNeeded(UntrustedText.agent('which plan?'), ConsultOptions.ofGnome([
            UntrustedText.agent('a')
        ]))
        world.store.apply(world.taskId, new RunCommand.End(new RecordedOutcome.Escalated(asked), TrackerWrite.OWED))
        world.tracker.park(world.ref, ParkReason.ESCALATION, 'which plan?')
        world.store.confirmTerminalWrite(world.taskId)
        parked = history.tip()

        when:
        returnedWith()

        then: 'the branch is as the human left it, and the question stands again'
        history.tip() == parked
        parkReason() == ParkReason.ESCALATION
        parkReports().size() == 2
        parkReports().last().contains('which plan?')
        acknowledges().isEmpty()
        world.agentRounds.call() == 0

        where:
        medium << MEDIA
    }
}
