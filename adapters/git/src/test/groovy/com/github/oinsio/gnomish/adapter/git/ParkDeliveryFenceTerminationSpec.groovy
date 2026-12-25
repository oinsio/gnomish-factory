package com.github.oinsio.gnomish.adapter.git

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.git.ParkDeliveryVerdict
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Path
import java.time.Duration
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR7, UX2, M3 of bound-subprocess-commands: the fence in front of a park's tracker write must
 * never turn a push it could not finish into a claim about what origin holds. An interrupted push
 * spends no re-attempt and produces no {@code origin is behind} note; a timed-out one spends no
 * re-attempt either, and earns that note only when a bounded re-check of the remote tip confirms
 * the park is genuinely missing — the kill may well have landed after the transfer did.
 *
 * <p>Driven through the runner's port rather than a real remote ({@link StalledPush}, design D27
 * of supervise-daemon-loops-and-embed-dashboard): a scripted git that answers every read the fence
 * makes from values this spec controls, and whose {@code push} ends as the runner reports a kill on
 * its deadline, or blocks until interrupted. That is the only way to script "the push was killed and
 * the commit arrived anyway" deterministically. The real-remote behaviour of the same fence lives in
 * {@link ParkDeliveryFenceSpec}.
 */
class ParkDeliveryFenceTerminationSpec extends Specification {

    private static final String TASK_ID = 'PROJ-1'

    @TempDir
    Path tempDir

    // Scenario: git/git-task-persistence / An interrupted delivery check reports delivery unverified
    // Scenario: git/git-task-persistence / An interrupted delivery check spends no re-attempt
    def "FR7, UX2: an interrupted push spends no re-attempt and claims nothing about origin"() {
        given: 'a push that never finishes, and a run that is shut down while it is in flight'
        def push = StalledPush.blocking()
        def fence = new ParkDeliveryFence(push.git)
        ParkDeliveryVerdict verdict = null

        when:
        def events = LogCaptureSupport.capture(ParkDeliveryFence, Level.INFO) {
            def runner = new Thread({
                verdict = fence.ensureDelivered(tempDir, TASK_ID)
            })
            runner.start()
            push.awaitPushStarted(runner)
            runner.interrupt()
            runner.join(Duration.ofSeconds(30).toMillis())
        }

        then: 'the push was attempted once, not twice — a shutdown is not a transient rejection'
        push.pushAttempts() == 1

        and: 'the operator is told delivery is unknown, never that origin is behind'
        verdict instanceof ParkDeliveryVerdict.Undelivered
        def note = (verdict as ParkDeliveryVerdict.Undelivered).note()
        note.contains('could not be verified')
        note.contains('was interrupted before it finished')
        note.contains('(git push --atomic origin refs/heads/gnomish/PROJ-1 refs/gnomish-factory/PROJ-1)')
        !note.contains('origin is behind')

        and: 'NFR-O2: the WARN names the interruption and does not call the push a failure'
        def warnings = events.findAll { it.level == Level.WARN }
        warnings.size() == 1
        warnings[0].formattedMessage.startsWith(OperatorEvent.PARK_FENCE_INTERRUPTED.head()
                + 'park delivery push interrupted, delivery unverified')
        !warnings.any { it.formattedMessage.contains('push failed') }
    }

    // Scenario: git/git-task-persistence / A timed-out delivery push is re-verified before any claim
    def "FR7, M3: a timed-out push whose commit did arrive is confirmed delivered by the re-check"() {
        given: 'a push that stalls only after the remote has taken the tip — the kill lands too late'
        ParkDeliveryVerdict verdict = null
        def push = StalledPush.timingOut(StalledPush.landing('gnomish/PROJ-1'))

        when:
        def events = LogCaptureSupport.capture(ParkDeliveryFence, Level.INFO) {
            verdict = new ParkDeliveryFence(push.git).ensureDelivered(tempDir, TASK_ID)
        }

        then: 'origin itself answers that it carries the park, so the park report says nothing'
        verdict instanceof ParkDeliveryVerdict.Delivered
        push.pushAttempts() == 1

        and: 'FR12 of harden-logging-observability: a recovered transient is INFO, not a WARN —'
        // the delivery happened; there is nothing here for an operator to act on.
        events.findAll { it.level == Level.WARN }.isEmpty()
        events.findAll { it.level == Level.INFO }*.formattedMessage.any {
            it.startsWith('park delivery push timed out, but origin carries the park')
        }
    }

    // Scenario: git/git-task-persistence / A timed-out delivery push is re-verified before any claim
    def "FR7, UX2: a timed-out push claims origin is behind only once origin confirms it"() {
        given: 'origin answers the re-check and does not have the branch'
        ParkDeliveryVerdict verdict = null
        def push = StalledPush.timingOut()

        when:
        def events = LogCaptureSupport.capture(ParkDeliveryFence, Level.INFO) {
            verdict = new ParkDeliveryFence(push.git).ensureDelivered(tempDir, TASK_ID)
        }

        then:
        verdict instanceof ParkDeliveryVerdict.Undelivered
        def note = (verdict as ParkDeliveryVerdict.Undelivered).note()
        note.contains('origin is behind this park')
        note.contains('(git push --atomic origin refs/heads/gnomish/PROJ-1 refs/gnomish-factory/PROJ-1)')

        and: 'still one push: the deadline proved the remote unresponsive, a second wait proves nothing'
        push.pushAttempts() == 1
        events.findAll { it.level == Level.WARN }*.formattedMessage.any {
            it.startsWith(OperatorEvent.PARK_FENCE_TIMED_OUT_ORIGIN_BEHIND.head()
            + 'park delivery push timed out, origin confirmed behind')
        }
    }

    // Scenario: git/git-task-persistence / A timed-out delivery push is re-verified before any claim
    def "FR7, UX2: an unanswerable re-check reports that delivery could not be verified"() {
        given: 'the remote stops answering ls-remote too, so nothing about origin can be established'
        ParkDeliveryVerdict verdict = null
        def push = StalledPush.timingOut(StalledPush.originGone())

        when:
        def events = LogCaptureSupport.capture(ParkDeliveryFence, Level.INFO) {
            verdict = new ParkDeliveryFence(push.git).ensureDelivered(tempDir, TASK_ID)
        }

        then:
        verdict instanceof ParkDeliveryVerdict.Undelivered
        def note = (verdict as ParkDeliveryVerdict.Undelivered).note()
        note.contains('could not be verified')
        note.contains('origin did not answer the re-check')
        !note.contains('origin is behind')

        and:
        push.pushAttempts() == 1
        events.findAll { it.level == Level.WARN }*.formattedMessage.any {
            it.startsWith(OperatorEvent.PARK_FENCE_TIMED_OUT_ORIGIN_SILENT.head()
            + 'park delivery push timed out and origin did not answer the re-check')
        }
    }
}
