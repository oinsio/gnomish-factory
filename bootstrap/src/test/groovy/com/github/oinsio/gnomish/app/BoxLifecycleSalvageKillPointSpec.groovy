package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.sandbox.environment.GuardImageAvailability
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.TimeUnit
import spock.lang.IgnoreIf
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

/**
 * FR9, FR16, FR17, NFR-R4, NFR-R6 and design D9, D20, D21 of harden-verification-integrity (task 4.3,
 * with the two salvage rows task 4.2b assigned to it), on a real Docker daemon: the kill windows of
 * D9's rows a resume converges by reading a box — a remnant left inside creation, the resume's own
 * sequence (stop → salvage through a helper → dispose), the salvage of one box killed after each of
 * its steps, a box the branch superseded — and the operator's discard. Each runs the pickup, asserts
 * the state and its convergence, asserts the box was never started again, and finds a second pass
 * with nothing to do. The rows that end at the round's close are {@link BoxLifecycleKillPointSpec}'s.
 */
@Timeout(value = 900, unit = TimeUnit.SECONDS)
@IgnoreIf(value = {
    !GuardImageAvailability.available()
},
reason = 'Docker daemon or guard image unavailable — Docker is a dev/CI prerequisite for the container E2E layer')
class BoxLifecycleSalvageKillPointSpec extends Specification {

    @TempDir
    Path tempDir

    BoxLifecycleWorld world

    def setup() {
        world = new BoxLifecycleWorld(tempDir, "BOX-SV-${System.nanoTime() % 100000}").created()
    }

    def cleanup() {
        ContainerE2eDocker.removeTaskObjects(world.taskId)
    }

    // D9, the rows "claim → create volume, network, seed helper, guard, container" killed inside the
    //     creation, and "the run ends with no keep and no dispose": a remnant whose container is gone.
    //     The sweep disposes the unowned guard and leaves the volume to its retention age; the resume
    //     salvages the volume through a helper, owes nothing, and disposes what is left.
    // Scenario: sandbox/execution-environment / A stopped box is never started
    def "killed inside the box's creation: the remnant's volume is read through a helper and disposed, never run again"() {
        given: 'the box created, then its container gone — what a kill inside create or dispose leaves'
        world.opened('true')
        def tip = world.tip()
        ContainerE2eDocker.removeContainer(world.box)
        def since = BoxStartRecord.now()

        when:
        world.swept()

        then: 'the unowned guard is disposed; the volume and network wait for their retention age'
        !ContainerE2eDocker.containerExists(ContainerE2eDocker.named('guard', world.taskId))
        ContainerE2eDocker.taskObjects(world.taskId).contains(ContainerE2eDocker.named('vol', world.taskId))

        when:
        world.resumed()

        then: 'nothing was owed, nothing is left, and nothing of the box ran again'
        ContainerE2eDocker.taskObjects(world.taskId).isEmpty()
        world.tip() == tip
        BoxStartRecord.startsSince(world.box, since) == 0

        and:
        world.secondPassIsNoOp()
    }

    // D9, the rows "resume: stop a box of the task that still runs → salvage through a helper →
    //     dispose" and "the salvage of one box (D21): helper commits the leftovers on the box's HEAD →
    //     harvest to the quarantine → the salvage commit landed with its register → dispose", killed
    //     after each step: the next resume imports the same HEAD once, or owes nothing and disposes.
    // Scenario: sandbox/execution-environment / A stopped box is never started
    def "a salvage killed #window: the next resume lands the work exactly once and disposes the box, never starting it"() {
        given: 'a round killed mid-round with work in its box, which a pass then took up to the kill'
        world.opened('echo unsnapshotted > work.txt && git add -A && git -c core.hooksPath= commit -qm leftovers')
        if (window != 'after the commit') {
            world.round.environment().harvest()
        }
        if (window == 'after the transaction') {
            world.dying.liveSalvage().get().salvageHarvested(world.taskId)
        }
        if (window != 'after the commit') {
            // Kept; after the commit alone the box still runs, and the resume stops it first.
            ContainerE2eDocker.stop(world.box)
        }
        def since = BoxStartRecord.now()

        when:
        world.resumed()

        then: 'one salvage commit carries the work, and the box is gone'
        world.footprint().salvages.size() == 1
        world.show('work.txt') == 'unsnapshotted'
        world.register() == world.tip()
        ContainerE2eDocker.taskObjects(world.taskId).isEmpty()
        BoxStartRecord.startsSince(world.box, since) == 0

        and:
        world.secondPassIsNoOp()

        where:
        window << [
            'after the commit',
            'after the harvest',
            'after the transaction'
        ]
    }

    // D9, the row "the same sequence, the merge reports a conflict": nobody converges it, by
    //     decision — nothing is admitted, the box stays Kept, and the sweep disposes it at the
    //     retention age.
    // Scenario: sandbox/execution-environment / A stopped box is never started
    def "a box the branch superseded is kept as it is, nothing of it admitted, until the sweep ages it out"() {
        given: 'the box changed a file the branch then changed too'
        world.opened('echo box > seed.txt && git add -A && git -c core.hooksPath= commit -qm leftovers')
        ContainerE2eDocker.stop(world.box)
        world.factoryCommit(['seed.txt': 'branch\n'])
        def tip = world.tip()
        def started = BoxStartRecord.startedAt(world.box)

        when: 'the resume, and the sweep within the retention age, which disposes the unowned guard alone'
        world.resumed()
        world.swept()

        then: 'nothing admitted, the box kept as it was and not started'
        world.tip() == tip
        world.show('seed.txt') == 'branch'
        world.kept()
        BoxStartRecord.startedAt(world.box) == started

        and:
        world.secondPassIsNoOp()

        when:
        world.swept(Duration.ofMillis(1))

        then:
        !ContainerE2eDocker.containerExists(world.box)
    }

    // The operator's discard (ADR 0021, "Never": the one exception to a round box's dispose from the
    //     running state): every box of the task disposed, nothing salvaged.
    // Scenario: sandbox/execution-environment / Discard is the operator's
    def "--discard-work disposes a surviving box with its work and salvages nothing"() {
        given:
        world.opened('echo unsaved > work.txt')
        def tip = world.tip()

        when:
        world.resumed(true)

        then:
        ContainerE2eDocker.taskObjects(world.taskId).isEmpty()
        world.tip() == tip
        world.footprint().salvages.isEmpty()

        and:
        world.secondPassIsNoOp()
    }
}
