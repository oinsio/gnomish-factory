package com.github.oinsio.gnomish.app

import static com.github.oinsio.gnomish.app.ProviderHoldWorld.INSTANCE
import static com.github.oinsio.gnomish.app.ProviderHoldWorld.KEY
import static com.github.oinsio.gnomish.app.ProviderHoldWorld.NOW
import static com.github.oinsio.gnomish.app.ProviderHoldWorld.hold

import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord
import com.github.oinsio.gnomish.app.port.tracker.ConditionText
import com.github.oinsio.gnomish.domain.engine.ModelScope
import java.time.Duration
import java.time.Instant
import spock.lang.Specification

/**
 * {@link com.github.oinsio.gnomish.app.condition.ProviderHoldRecorder}, step 1 of design D10 of
 * add-subscription-limit-gate, over the in-memory tracker on virtual time: the first hold of an
 * account records a condition task, a later one of the same scope updates it, a strike is counted only when the
 * replaced time has come, and the third strike calls a human (FR5, FR11).
 */
class ProviderHoldRecordingSpec extends Specification {

    private static final Instant FIVE_HOURS = NOW.plus(Duration.ofHours(5))
    private static final Instant WEEKLY = NOW.plus(Duration.ofDays(6))

    private final ProviderHoldWorld world = new ProviderHoldWorld()

    /** Moves the clock past {@code resetsAt} by more than the 60 s margin: the condition's time has come. */
    private void timeComesFor(Instant resetsAt) {
        world.clock.advance(Duration.between(world.clock.instant(), resetsAt).plusSeconds(61))
    }

    // Scenario: lifecycle/provider-conditions / The first hold of an account records a condition task
    def "FR5: the first hold of an account records one condition task naming the executor, the account and the hold"() {
        when:
        world.recorder.record(world.claimed('github:o/r#1'), hold(FIVE_HOURS, new ModelScope(['opus'])))

        then:
        world.records() == [
            new ConditionRecord(KEY, 'quota', new ModelScope(['opus']), FIVE_HOURS, 0, INSTANCE.value(), NOW)
        ]
    }

    // Scenario: lifecycle/provider-conditions / A second hold of the same account updates the open condition task
    def "FR5: a hold before the time updates the open condition task and never shortens it (#name)"() {
        given:
        world.recorder.record(world.claimed('github:o/r#1'), hold(FIVE_HOURS, new ModelScope(['opus'])))
        def first = world.tracker.listConditions()*.ref()

        when:
        world.clock.advance(Duration.ofMinutes(5))
        world.recorder.record(world.claimed('github:o/r#2'), hold(second, new ModelScope(['opus'])))

        then: 'no second condition task'
        world.tracker.listConditions()*.ref() == first

        and: 'the later reset instant, the scope of both, no strike'
        def record = world.records().first()
        record.resetsAt() == kept
        record.scope() == new ModelScope(['opus'])
        record.strikes() == 0
        record.recordedAt() == recordedAt

        where: 'a hold that leaves the record as it was is not written again'
        name | second || kept | recordedAt
        'a later reset' | WEEKLY || WEEKLY | NOW.plus(Duration.ofMinutes(5))
        'an earlier reset' | FIVE_HOURS.minusSeconds(600) || FIVE_HOURS | NOW
        'no reset' | null || null | NOW.plus(Duration.ofMinutes(5))
    }

    // Scenario: lifecycle/provider-conditions / A resumption that meets a hold again is a strike
    def "FR11: the first hold after the condition's time carries the new reset instant and one more strike"() {
        given:
        world.recorder.record(world.claimed('github:o/r#1'), hold(FIVE_HOURS))
        timeComesFor(FIVE_HOURS)
        def next = world.clock.instant().plus(Duration.ofHours(5))

        when:
        world.recorder.record(world.claimed('github:o/r#2'), hold(next))

        then:
        world.records()*.resetsAt() == [next]
        world.records()*.strikes() == [1]
    }

    // Scenario: lifecycle/provider-conditions / Several slots reporting one rejection count once
    def "FR11: two holds in turn after the condition's time count one strike"() {
        given:
        world.recorder.record(world.claimed('github:o/r#1'), hold(FIVE_HOURS))
        timeComesFor(FIVE_HOURS)
        def next = world.clock.instant().plus(Duration.ofHours(5))

        when:
        world.recorder.record(world.claimed('github:o/r#2'), hold(next))
        world.recorder.record(world.claimed('github:o/r#3'), hold(next))

        then:
        world.records()*.strikes() == [1]
    }

    // Scenario: lifecycle/provider-conditions / A weekly limit behind a five-hour one is one strike
    def "FR11: a weekly hold met when the five-hour hold's time comes holds until the weekly reset with one strike"() {
        given:
        world.recorder.record(world.claimed('github:o/r#1'), hold(FIVE_HOURS))
        timeComesFor(FIVE_HOURS)

        when:
        world.recorder.record(world.claimed('github:o/r#2'), hold(WEEKLY))

        then:
        world.records()*.resetsAt() == [WEEKLY]
        world.records()*.strikes() == [1]
        !world.tracker.listConditions().first().calledHuman()
        !world.view().inForce('claude').isEmpty()
    }

    // Scenario: lifecycle/provider-conditions / The third strike calls a human
    def "FR11: the third strike calls a human, and the condition is in force whatever its reset instant"() {
        given: 'a condition with two strikes whose time has come'
        def ref = world.tracker.recordCondition(null,
                new ConditionRecord(KEY, 'quota', ModelScope.ALL, FIVE_HOURS, 2, 'other-instance', NOW),
                new ConditionText('t', 'x'))
        timeComesFor(FIVE_HOURS)
        def next = world.clock.instant().plus(Duration.ofHours(5))

        when:
        world.recorder.record(world.claimed('github:o/r#1'), hold(next))

        then: 'the one condition task carries three strikes and has called a human'
        world.tracker.listConditions()*.ref() == [ref]
        world.records()*.strikes() == [3]
        world.tracker.listConditions().first().calledHuman()

        when: 'its new time has come too'
        timeComesFor(next)

        then: 'it holds until a human closes it'
        !world.view().inForce('claude').isEmpty()
    }

    def "FR11: below three strikes nobody is called"() {
        given:
        world.recorder.record(world.claimed('github:o/r#1'), hold(FIVE_HOURS))
        timeComesFor(FIVE_HOURS)
        def next = world.clock.instant().plus(Duration.ofHours(5))
        world.recorder.record(world.claimed('github:o/r#2'), hold(next))
        timeComesFor(next)

        when:
        world.recorder.record(world.claimed('github:o/r#3'), hold(world.clock.instant().plus(Duration.ofHours(5))))

        then:
        world.records()*.strikes() == [2]
        !world.tracker.listConditions().first().calledHuman()
    }
}
