package com.github.oinsio.gnomish.app.lease

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.tracker.ClaimVersion
import com.github.oinsio.gnomish.app.port.tracker.HeartbeatResult
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.time.Duration
import java.time.Instant
import spock.lang.Specification

/**
 * FR13, D16 of harden-verification-integrity: the beat keeps each held claim with the epoch of the
 * tenure it was registered under. A lost claim is written under the epoch the beat was made for and
 * dropped only while it is still held under that epoch, so a former tenure's late answer neither
 * marks nor stops beating the tenure that replaced it. Driven through {@code tick()} under a parked
 * sleeper, against the real {@link ClaimLossFlag}.
 */
class InstanceHeartbeatTenureSpec extends Specification {

    private static final Duration INTERVAL = Duration.ofMinutes(5)
    private static final TaskRef A = new TaskRef('github:o/r#1')
    private static final HeartbeatResult BEATEN = new HeartbeatResult.Beaten(new ClaimVersion('m', Instant.EPOCH, new ClaimEpoch(1)))

    private final Tracker tracker = Mock()
    private final HeartbeatProgress progress = new HeartbeatProgress()
    private final ClaimLossFlag flag = new ClaimLossFlag()
    private final InstanceHeartbeat hb = new InstanceHeartbeat(
    tracker, progress, VirtualTimeEquipment.on(new VirtualClock(), new BlockingSleeper()), INTERVAL, flag)

    private void progressAt(TaskRef ref, String stage, int attempt) {
        ProgressFixtures.progressAt(progress, ref, stage, attempt)
    }

    def cleanup() {
        hb.unregister(A)
    }

    // FR13 of harden-verification-integrity (D16): the tick beat A under its former tenure; while
    //     that beat was on the wire the task was claimed again and registered under epoch 2. The
    //     late "gone" is written under the former epoch, and the new tenure keeps being beaten.
    // Scenario: lifecycle/claim-heartbeat / A late beat of a former tenure is recorded under its own epoch
    def "a former tenure's late claim-gone answer is recorded under its own epoch and leaves the re-claim beating"() {
        given:
        progressAt(A, 'plan', 0)
        hb.seedHeldForTest(A, new ClaimEpoch(1))

        when:
        hb.tick()

        then: 'the re-claim registers while the former tenure\'s beat is answered'
        1 * tracker.heartbeat(A, _) >> {
            hb.seedHeldForTest(A, new ClaimEpoch(2))
            new HeartbeatResult.ClaimGone()
        }
        flag.isLost(A, new ClaimEpoch(1))
        !flag.isLost(A, new ClaimEpoch(2))

        and: 'the new tenure is still held under its own epoch'
        hb.epochOf(A) == Optional.of(new ClaimEpoch(2))
        hb.heldClaims() == 1

        when: 'the next tick beats the new tenure'
        hb.tick()

        then:
        1 * tracker.heartbeat(A, _) >> BEATEN
    }

    // FR13 of harden-verification-integrity (D16): a loss of the tenure still held is dropped.
    def "a claim-gone answer for the tenure still held drops it and records it under that epoch"() {
        given:
        hb.seedHeldForTest(A, new ClaimEpoch(3))

        when:
        hb.tick()

        then:
        1 * tracker.heartbeat(A, _) >> new HeartbeatResult.ClaimGone()
        flag.isLost(A, new ClaimEpoch(3))
        !flag.isLost(A, new ClaimEpoch(1))
        hb.epochOf(A).isEmpty()
        hb.heldClaims() == 0
    }

    // FR4 of harden-logging-observability with D16: a claim reported gone ends its outage streak
    //     like an unregister, so the re-claim's own outage is announced again.
    def "a claim reported gone ends its outage streak, so the re-claim announces its own outage"() {
        given:
        progressAt(A, 'plan', 0)
        hb.seedHeldForTest(A, new ClaimEpoch(1))
        def logs = LogCaptureSupport.attach(HeartbeatBeater, Level.DEBUG)

        when: 'the former tenure fails a beat, then is reported gone; the task is claimed again and fails'
        hb.tick()
        hb.tick()
        hb.seedHeldForTest(A, new ClaimEpoch(2))
        hb.tick()

        then:
        1 * tracker.heartbeat(A, _) >> { throw new RuntimeException('5xx') }
        1 * tracker.heartbeat(A, _) >> new HeartbeatResult.ClaimGone()
        1 * tracker.heartbeat(A, _) >> { throw new RuntimeException('5xx') }

        and: 'each tenure announces its own outage'
        logs.list.count {
            it.formattedMessage.startsWith(OperatorEvent.HEARTBEAT_BEAT_FAILED.head())
        } == 2

        cleanup:
        logs.detach()
    }
}
