package com.github.oinsio.gnomish.app

import static com.github.oinsio.gnomish.app.ProviderHoldWorld.HELD
import static com.github.oinsio.gnomish.app.ProviderHoldWorld.INSTANCE
import static com.github.oinsio.gnomish.app.ProviderHoldWorld.KEY
import static com.github.oinsio.gnomish.app.ProviderHoldWorld.hold

import com.github.oinsio.gnomish.app.lease.Reaper
import com.github.oinsio.gnomish.app.lease.StalenessMemory
import com.github.oinsio.gnomish.app.lease.VirtualMonotonicTime
import com.github.oinsio.gnomish.app.port.run.ProviderHoldRefusal
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import java.time.Duration
import java.time.Instant
import spock.lang.Specification

/**
 * The kill windows of the recording sequence (design D10 of add-subscription-limit-gate, the table
 * "Kill windows"; NFR-R1; {@code crash-consistency.md} items 1–3, 8, 10). The instance is killed —
 * an {@code Error} no catch of the sequence stops — after the round's rejection and before step 1,
 * after step 1 (the condition recorded), and after step 2 (the task marked), so the claim is never
 * released. Each frozen state is the one shape the table names, a stale claim, whose one owner is the
 * reaper: once the claim TTL passes on its clock the reaper returns the task to Ready, and a second
 * pass changes nothing. Afterwards the condition holds the task where it was recorded, and the next
 * pickup that meets the hold again converges on the state an uninterrupted sequence leaves.
 */
class ProviderHoldKillPointSpec extends Specification {

    private static final Duration TTL = Duration.ofMinutes(15)
    private static final Instant RESET = Instant.parse('2026-12-09T17:00:00Z')

    /** The instance's death at a step: thrown past every {@code catch (RuntimeException)}. */
    static final class Killed extends Error {
        Killed() {
            super('killed')
        }
    }

    private final ProviderHoldWorld world = new ProviderHoldWorld()
    private final VirtualMonotonicTime monotonic = new VirtualMonotonicTime()
    private final Reaper reaper = new Reaper(world.tracker, new StalenessMemory(monotonic, TTL))

    /** A tracker whose release kills the instance: the sequence ran to step 2 and died before step 3. */
    private final Tracker killedAtRelease = [release: { TaskRef ref ->
            throw new Killed()
        }] as Tracker

    private void meetsHold(TaskRef ref, Tracker releasing) {
        ClaimOutageRelease.held(releasing, ref,
                new ProviderHoldRefusal('claude', InfrastructureReason.QUOTA, RESET, ModelScope.ALL), world.recorder, {})
    }

    /** Runs the sequence on {@code ref} and kills the instance at {@code window}. */
    private void killedIn(String window, TaskRef ref) {
        switch (window) {
            case 'before step 1':
                return
            case 'after step 1':
                world.tap.failOn('markHeld', new Killed())
                break
            case 'after step 2':
                break
        }
        try {
            meetsHold(ref, killedAtRelease)
        } catch (Killed ignored) {
            // the instance is gone
        }
    }

    /** One standing-reaper pass after the claim TTL has passed on its clock. */
    private void recoveryPass() {
        reaper.reapOnce([])
        monotonic.advance(TTL)
        reaper.reapOnce([])
    }

    private List<Object> frozen() {
        [
            world.tracker.listReady(10),
            world.tracker.listConditions()
        ]
    }

    // Scenario: lifecycle/provider-conditions / A kill between the record and the release leaves a named state
    def "NFR-R1: killed #window, the task is a stale claim the reaper returns, and a second pass changes nothing"() {
        given:
        def ref = world.claimed('github:o/r#1')

        when:
        killedIn(window, ref)

        then: 'a stale claim: Working under the dead instance, nothing released'
        world.tracker.fetchTask(ref).state() == new TrackerTaskState.Working(INSTANCE.value())

        when:
        recoveryPass()
        def once = frozen()

        then: 'the reaper returned it, held as the window left it'
        world.tracker.fetchTask(ref).state() == new TrackerTaskState.Ready()
        world.tracker.listReady(10)*.heldBy() == [heldBy]
        world.records()*.key() == conditions

        and: 'a recorded condition holds this account afterwards'
        !world.view().inForce('claude').isEmpty() == !conditions.isEmpty()

        when: 'a second recovery pass'
        recoveryPass()

        then: 'changes nothing'
        frozen() == once

        where:
        window || heldBy | conditions
        'before step 1' || null | []
        'after step 1' || null | [KEY]
        'after step 2' || HELD | [KEY]
    }

    def "NFR-R1: killed #window, the next pickup that meets the hold converges on what an uninterrupted sequence leaves"() {
        given: 'the uninterrupted sequence, on another task of the same world'
        def reference = new ProviderHoldWorld()
        def untouched = reference.claimed('github:o/r#1')
        reference.recorder.record(untouched, hold(RESET))
        reference.tracker.release(untouched)

        and: 'this task, killed in the window and returned by the reaper'
        def ref = world.claimed('github:o/r#1')
        killedIn(window, ref)
        world.tap.failOn('markHeld', null)
        recoveryPass()

        when: 'the next pickup claims it and its round meets the same hold'
        world.tracker.claim(ref, INSTANCE.value())
        meetsHold(ref, world.tracker)
        recoveryPass()
        def converged = frozen()

        then: 'one condition, as one recording leaves it, and the task held by it'
        world.records().collect {
            strip(it)
        } == reference.records().collect {
            strip(it)
        }
        world.tracker.listReady(10)*.heldBy() == [HELD]

        when: 'a second recovery pass'
        recoveryPass()

        then:
        frozen() == converged

        where:
        window << [
            'before step 1',
            'after step 1',
            'after step 2'
        ]
    }

    private static List<Object> strip(ConditionRecord record) {
        [
            record.key(),
            record.reason(),
            record.scope(),
            record.resetsAt(),
            record.strikes()
        ]
    }
}
