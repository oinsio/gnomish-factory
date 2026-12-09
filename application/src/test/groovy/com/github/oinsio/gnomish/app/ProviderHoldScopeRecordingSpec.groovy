package com.github.oinsio.gnomish.app

import static com.github.oinsio.gnomish.app.ProviderHoldWorld.HELD
import static com.github.oinsio.gnomish.app.ProviderHoldWorld.INSTANCE
import static com.github.oinsio.gnomish.app.ProviderHoldWorld.KEY
import static com.github.oinsio.gnomish.app.ProviderHoldWorld.NOW
import static com.github.oinsio.gnomish.app.ProviderHoldWorld.hold

import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord
import com.github.oinsio.gnomish.domain.engine.ModelScope
import java.time.Duration
import java.time.Instant
import spock.lang.Specification

/**
 * {@link com.github.oinsio.gnomish.app.condition.ProviderHoldRecorder} over holds of one account with
 * different model scopes (FR5, FR11 of add-subscription-limit-gate, design D20 "One limit, one
 * condition"): a hold updates the open condition of its own identity — its key and its scope — or
 * records one, and the due test and the strike are that condition's; a condition of another scope is
 * another limit, left as it is. The held marker names the hold's own identity.
 */
class ProviderHoldScopeRecordingSpec extends Specification {

    private static final Instant FIVE_HOURS = NOW.plus(Duration.ofHours(5))
    private static final Instant WEEKLY = NOW.plus(Duration.ofDays(6))
    private static final ModelScope FABLE = new ModelScope(['fable'])

    private final ProviderHoldWorld world = new ProviderHoldWorld()

    // Scenario: lifecycle/provider-conditions / A hold of another scope records its own condition
    def "D20: an all-model hold under a fable condition in force records its own condition and leaves the fable one"() {
        given: 'a fable condition in force until the weekly reset'
        world.recorder.record(world.claimed('github:o/r#1'), hold(WEEKLY, FABLE))
        def fable = world.tracker.listConditions()*.ref()

        when: 'a round on another model ends on the five-hour hold of every model'
        world.clock.advance(Duration.ofMinutes(5))
        def ref = world.claimed('github:o/r#2')
        world.recorder.record(ref, hold(FIVE_HOURS))

        then: 'two condition tasks, each with its own scope and reset instant, the fable one unchanged'
        world.tracker.listConditions().size() == 2
        world.tracker.listConditions().first().ref() == fable.first()
        world.records() == [
            new ConditionRecord(KEY, 'quota', FABLE, WEEKLY, 0, INSTANCE.value(), NOW),
            new ConditionRecord(KEY, 'quota', ModelScope.ALL, FIVE_HOURS, 0, INSTANCE.value(), NOW.plus(Duration.ofMinutes(5)))
        ]

        and: 'the task is marked as held by the all-model condition'
        world.harness.thread(ref)*.held().findAll() == [HELD]
    }

    // D20: the due test and the strike are the condition's own — a family hold met when the
    //     all-model hold's time comes is a second condition with no strike
    def "D20: a weekly hold of a family behind a five-hour hold of every model is a second condition with no strike"() {
        given:
        world.recorder.record(world.claimed('github:o/r#1'), hold(FIVE_HOURS))
        world.clock.advance(Duration.between(NOW, FIVE_HOURS).plusSeconds(61))

        when:
        world.recorder.record(world.claimed('github:o/r#2'), hold(WEEKLY, FABLE))

        then: 'the all-model condition is left due with no strike; the fable one is recorded with none'
        world.records()*.scope() == [ModelScope.ALL, FABLE]
        world.records()*.resetsAt() == [FIVE_HOURS, WEEKLY]
        world.records()*.strikes() == [0, 0]
        world.view().inForce('claude')*.identity() == [
            new ConditionIdentity(KEY, FABLE)
        ]
    }
}
