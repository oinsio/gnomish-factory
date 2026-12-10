package com.github.oinsio.gnomish.app

import static com.github.oinsio.gnomish.app.ProviderHoldWorld.HELD
import static com.github.oinsio.gnomish.app.ProviderHoldWorld.KEY
import static com.github.oinsio.gnomish.app.ProviderHoldWorld.hold

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.adapter.tracker.inmemory.CorrespondenceEntry
import com.github.oinsio.gnomish.app.condition.ProviderHoldRecorder
import com.github.oinsio.gnomish.app.port.run.ProviderHoldRefusal
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import spock.lang.Specification

/**
 * The whole sequence of design D10 of add-subscription-limit-gate on the in-memory tracker — record
 * the condition, mark the task with the note, release the claim — as {@link ClaimOutageRelease#held}
 * runs it: what a human reads, that a second recording of one hold changes nothing, that no
 * credential reaches the tracker, and what each failed step leaves (FR5, FR12, NFR-R1, NFR-O2,
 * NFR-S1, UX1).
 */
class ProviderHoldSequenceSpec extends Specification {

    private static final Instant RESET = Instant.parse('2026-12-09T17:00:00Z')

    private final ProviderHoldWorld world = new ProviderHoldWorld()
    private final List<RuntimeException> unreleased = []

    private void heldOn(TaskRef ref, Instant resetsAt = RESET) {
        ClaimOutageRelease.held(world.tracker, ref, new ProviderHoldRefusal('claude', InfrastructureReason.QUOTA,
                resetsAt, ModelScope.ALL), world.recorder, { unreleased << it })
    }

    private List<CorrespondenceEntry> heldEntries(TaskRef ref) {
        world.harness.thread(ref).findAll {
            it.kind() == CorrespondenceEntry.Kind.HELD
        }
    }

    // Scenario: lifecycle/provider-conditions / A stopped task carries a note
    def "NFR-O2: a stopped task carries a note naming the executor, the account, the limit and the reset time"() {
        given:
        def ref = world.claimed('github:o/r#1')

        when:
        heldOn(ref)

        then: 'one held marker naming the condition, with the note'
        def held = heldEntries(ref)
        held*.held() == [HELD]
        [
            'claude',
            'team-a',
            'quota',
            '2026-12-09 17:00:00 UTC'
        ].every {
            held.first().text().contains(it)
        }

        and: 'a note, not a park: no needs-human state, no park entry, the claim released'
        world.tracker.fetchTask(ref).state() == new TrackerTaskState.Working(ProviderHoldWorld.INSTANCE.value())
        world.harness.thread(ref)*.kind().every {
            it != CorrespondenceEntry.Kind.PARK
        }
        unreleased.isEmpty()
    }

    // UX1, UX2: the condition task's title names the executor, the account, the limit and the reset
    // time, and its text says that closing every open condition task of the account and models ends
    // the hold, and names the setting that names the account. The wording is ProviderHoldTextsSpec's.
    def "UX1: the condition task's title names the hold and its text says how to end it (#name)"() {
        when:
        heldOn(world.claimed('github:o/r#1'), resetsAt)

        then:
        def text = world.tap.texts.first()
        text.title() == title
        text.text().contains("close every open condition task of executor 'claude', account 'team-a' on every model")
        text.text().contains('factory.provider-accounts.claude')

        where:
        name | resetsAt || title
        'a time' | RESET || "Provider hold: executor 'claude', account 'team-a', quota on every model, until 2026-12-09 17:00:00 Z (2026-12-09 17:00:00 UTC)"
        'no time' | null || "Provider hold: executor 'claude', account 'team-a', quota on every model, until a human closes it"
    }

    // Scenario: lifecycle/provider-conditions / Recording twice equals recording once
    def "NFR-R1: recording one hold twice for one task leaves the condition task and the marker one recording left"() {
        given: 'a claimed task, the hold recorded once under its claim'
        def ref = world.claimed('github:o/r#1')
        world.recorder.record(ref, hold(RESET))
        def once = world.tracker.listConditions()
        def markedOnce = heldEntries(ref)

        when: 'the same hold is recorded again, later, under the same claim'
        world.clock.advance(Duration.ofMinutes(5))
        world.recorder.record(ref, hold(RESET))

        then: 'the condition task is not written again'
        world.tracker.listConditions() == once
        world.tap.texts.size() == 1

        and: 'the task carries the one marker the first recording left, through the real tracker'
        markedOnce*.held() == [HELD]
        heldEntries(ref) == markedOnce
    }

    // Scenario: lifecycle/provider-conditions / No credential reaches a condition task
    def "FR12, NFR-S1: neither the condition task nor the note carries the executor's token or a digest of it"() {
        given: 'the executor runs under a token, which reaches the factory as its environment does'
        def token = 'sk-ant-oat01-' + 'Q7x'.multiply(30)
        def digests = ['SHA-256', 'SHA-1', 'MD5'].collect {
            MessageDigest.getInstance(it).digest(token.bytes).encodeHex().toString()
        } + [
            token.bytes.encodeBase64().toString(),
            token.reverse()
        ]
        def ref = world.claimed('github:o/r#1')

        when:
        heldOn(ref)

        then:
        def written = world.tap.texts.collect {
            it.title() + it.text()
        } + world.records()*.toString() +
        world.tap.notes
        !written.isEmpty()
        ([token] + digests).every { secret ->
            written.every {
                !it.contains(secret)
            }
        }
    }

    def "NFR-R1: a condition that cannot be recorded leaves the task unmarked, and the claim is still released"() {
        given:
        def ref = world.claimed('github:o/r#1')
        world.tap.failOn('recordCondition', new IllegalStateException('tracker is down'))
        def logs = LogCaptureSupport.attach(ProviderHoldRecorder)

        when:
        heldOn(ref)

        then:
        heldEntries(ref).isEmpty()
        world.tracker.listConditions().isEmpty()
        unreleased.isEmpty()
        logs.list.findAll { it.level == Level.ERROR }*.formattedMessage.every {
            it.startsWith(OperatorEvent.PROVIDER_CONDITION_NOT_RECORDED.head()) && it.contains(ref.id())
        }
        logs.list.count { it.level == Level.ERROR } == 1
        logs.list.find {
            it.level == Level.ERROR
        }.throwableProxy.message == 'tracker is down'

        cleanup:
        logs.detach()
    }

    def "NFR-R1: a marker that cannot be written leaves the recorded condition, and the claim is still released"() {
        given:
        def ref = world.claimed('github:o/r#1')
        world.tap.failOn('markHeld', new IllegalStateException('tracker is down'))
        def logs = LogCaptureSupport.attach(ProviderHoldRecorder)

        when:
        heldOn(ref)

        then:
        world.records()*.resetsAt() == [RESET]
        heldEntries(ref).isEmpty()
        unreleased.isEmpty()
        def errors = logs.list.findAll { it.level == Level.ERROR }
        errors.size() == 1
        errors[0].formattedMessage.startsWith(OperatorEvent.PROVIDER_HOLD_NOT_MARKED.head())
        errors[0].formattedMessage.contains(ref.id())
        errors[0].throwableProxy.message == 'tracker is down'

        cleanup:
        logs.detach()
    }
}
