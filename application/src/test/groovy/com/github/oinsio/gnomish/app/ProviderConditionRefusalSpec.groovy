package com.github.oinsio.gnomish.app

import static com.github.oinsio.gnomish.app.ProviderHoldWorld.HELD
import static com.github.oinsio.gnomish.app.ProviderHoldWorld.KEY
import static com.github.oinsio.gnomish.app.ProviderHoldWorld.NOW
import static com.github.oinsio.gnomish.app.ProviderHoldWorld.hold

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.adapter.tracker.inmemory.CorrespondenceEntry
import com.github.oinsio.gnomish.app.condition.ProviderHoldRecorder
import com.github.oinsio.gnomish.app.port.run.ProviderHoldRefusal
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord
import com.github.oinsio.gnomish.app.port.tracker.ConditionText
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import spock.lang.Specification

/**
 * A round the round gate refused (design D7, D18 of add-subscription-limit-gate) ends the claimed run
 * through the same road as a hold its executor met — {@link ClaimOutageRelease#held} — but it met no
 * provider: its condition is already recorded, so the task is marked as held by it and released, and
 * nothing is recorded — no record written, no strike added, even past the condition's time on a
 * condition that has called a human (FR8, FR11).
 */
class ProviderConditionRefusalSpec extends Specification {

    private final ProviderHoldWorld world = new ProviderHoldWorld()
    private final List<RuntimeException> unreleased = []

    private void refusedOn(TaskRef ref, ProviderHoldRefusal refusal) {
        ClaimOutageRelease.held(world.tracker, ref, refusal, world.recorder, {
            unreleased << it
        })
    }

    private List<CorrespondenceEntry> heldEntries(TaskRef ref) {
        world.harness.thread(ref).findAll {
            it.kind() == CorrespondenceEntry.Kind.HELD
        }
    }

    def "FR8: a refused round marks the task as held by the condition, releases it and writes no record"() {
        given: 'a condition that called a human and whose time has come'
        def condition = world.tracker.recordCondition(null, new ConditionRecord(KEY, 'quota', ModelScope.ALL,
                NOW.minusSeconds(3600), 3, 'factory-b', NOW.minusSeconds(7200)), new ConditionText('t', 'x'))
        world.tracker.callHumanOnCondition(condition)
        def before = world.records()
        def ref = world.claimed('github:o/r#1')

        when:
        refusedOn(ref, ProviderHoldRefusal.byCondition(hold(NOW.minusSeconds(3600)), condition.id()))

        then: 'the task is marked as held by the condition, and released'
        heldEntries(ref)*.held() == [HELD]
        unreleased.isEmpty()

        and: 'no record is written and no strike added'
        world.tap.texts.isEmpty()
        world.records() == before
    }

    def "NFR-R1: a marker that cannot be written for a refused round is logged once, and the claim is still released"() {
        given:
        def ref = world.claimed('github:o/r#1')
        world.tap.failOn('markHeld', new IllegalStateException('tracker is down'))
        def logs = LogCaptureSupport.attach(ProviderHoldRecorder)

        when:
        refusedOn(ref, ProviderHoldRefusal.byCondition(hold(NOW.plusSeconds(600)), '7'))

        then:
        def errors = logs.list.findAll { it.level == Level.ERROR }
        errors.size() == 1
        errors[0].formattedMessage.startsWith(OperatorEvent.PROVIDER_HOLD_NOT_MARKED.head())
        unreleased.isEmpty()
        world.tap.texts.isEmpty()

        cleanup:
        logs.detach()
    }

    def "FR8: a refusal by a condition names the condition task, says the round was not started, and is no executor's report"() {
        when:
        def refusal = ProviderHoldRefusal.byCondition(hold(NOW.plusSeconds(600), new ModelScope(['fable'])), '42')

        then:
        refusal.byCondition()
        refusal.message.startsWith('the provider condition 42 holds the round: ')
        refusal.message.contains("executor 'claude'")
        refusal.message.contains(NOW.plusSeconds(600).toString())
        refusal.message.contains('the round is not started')
        !new ProviderHoldRefusal('claude', hold(null).reason(), null, ModelScope.ALL).byCondition()
    }
}
