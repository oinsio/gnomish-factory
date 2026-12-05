package com.github.oinsio.gnomish.app

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.git.RevocationLeftovers
import com.github.oinsio.gnomish.sandbox.environment.GuardImageAvailability
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.TimeUnit
import spock.lang.IgnoreIf
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

/**
 * FR8, FR16, NFR-R5, NFR-R6 and design D9, D13, D18 of harden-verification-integrity (task 4.3), on a
 * real Docker daemon: the kill windows of D9's table over the box states of ADR 0021. Each feature
 * lets a dying instance take the steps of one sequence up to a kill, runs the pickup — the sweep, the
 * next instance's resume, or both, as the row names its recovery owner — asserts the state and its
 * convergence, and runs the pickup again to find nothing left to do. A box is never started again in
 * any of them: what a box holds is read through a salvage helper, and a stopped box is disposed or
 * left as it is. The salvage rows of the table are {@link BoxLifecycleSalvageKillPointSpec}'s.
 */
@Timeout(value = 900, unit = TimeUnit.SECONDS)
@IgnoreIf(value = {
    !GuardImageAvailability.available()
},
reason = 'Docker daemon or guard image unavailable — Docker is a dev/CI prerequisite for the container E2E layer')
class BoxLifecycleKillPointSpec extends Specification {

    @TempDir
    Path tempDir

    BoxLifecycleWorld world

    def setup() {
        world = new BoxLifecycleWorld(tempDir, "BOX-KP-${System.nanoTime() % 100000}").created()
    }

    def cleanup() {
        ContainerE2eDocker.removeTaskObjects(world.taskId)
    }

    // D9, the row "round ends → attempt commit harvested → box stopped", the stop taken; then the
    //     row "checks run → state commit", killed before the transaction.
    // Scenario: sandbox/execution-environment / The round box waits for the verdict stopped
    def "killed after the close's stop: the box waits stopped with its volume, and the resume re-verifies and releases it unsalvaged"() {
        given: 'the round closed: its snapshot harvested, then its box stopped'
        world.opened('echo done > output.txt')
        world.closed()
        def snapshot = world.tip()

        expect: 'stopped, its container, volume and network kept'
        world.kept()
        ContainerE2eDocker.taskObjects(world.taskId).containsAll([
            world.box,
            ContainerE2eDocker.named('vol', world.taskId),
            ContainerE2eDocker.named('net', world.taskId)
        ])

        when: 'the sweep passes, then the next instance resumes'
        world.swept()
        def kept = world.kept()
        def verification = world.resumed()

        then: 'the sweep left the stopped box Kept; the resume re-verifies the snapshot and released the box unsalvaged'
        kept
        verification != null
        verification.attemptCommit() == snapshot
        ContainerE2eDocker.taskObjects(world.taskId).isEmpty()
        world.footprint().salvages.isEmpty()
        world.tip() == snapshot

        and:
        world.secondPassIsNoOp()
    }

    // D9, the row "round ends → attempt commit harvested → box stopped", killed after the harvest and
    //     before the stop: a process left in the box writes on; the sweep stops it and the resume
    //     releases it without a salvage, as the next row's state.
    // Scenario: sandbox/execution-environment / A stopped round box receives nothing
    def "killed after the harvest, before the stop: the sweep stops the box, and nothing written after the harvest reaches the branch"() {
        given: 'the snapshot harvested, the stop never taken, and a process the round left writing after it'
        world.opened('echo done > output.txt')
        def snapshot = world.harvestedOnly()
        world.inBox('echo late > output.txt && echo late > late.txt && git add -A && git -c core.hooksPath= commit -qm late')
        assert world.running()

        when:
        def sweep = world.swept()

        then: 'the sweep stopped it, never disposed it'
        sweep.contains('stopped')
        world.kept()

        when:
        def verification = world.resumed()

        then: 'the resume re-verifies the snapshot and released the box without a salvage'
        verification.attemptCommit() == snapshot
        !ContainerE2eDocker.containerExists(world.box)
        world.tip() == snapshot
        world.show('output.txt') == 'done'
        world.footprint().salvages.isEmpty()

        and:
        world.secondPassIsNoOp()
    }

    // D13 as amended 2026-12-02, the revocation stop: a lost claim found after the close finds no
    //     running box, pushes and salvages nothing, and leaves the box stopped for the resume.
    // Scenario: sandbox/execution-environment / A run that ends before the verdict keeps the round box
    def "a claim lost after the close: the revocation salvages nothing, the box stays stopped, and the resume disposes it"() {
        given:
        world.opened('echo done > output.txt')
        world.closed()
        world.persisted()
        def record = world.tip()

        when: 'the run ends on the lost claim'
        def leftovers = world.dying.revocationSalvageAndPush(world.taskId)

        then: 'nothing salvaged, the box stopped with its volume'
        leftovers instanceof RevocationLeftovers.StoppedAfterHarvest
        world.kept()
        world.tip() == record

        when:
        world.resumed()

        then: 'the round is closed on the branch, so nothing is owed: the box is disposed'
        ContainerE2eDocker.taskObjects(world.taskId).isEmpty()
        world.tip() == record
        world.footprint().salvages.isEmpty()

        and:
        world.secondPassIsNoOp()
    }

    // D9, the row "checks run → state commit → dispose (continue) or keep (park)", the dispose taken:
    //     the next round's key disposes the stopped box and a new one is created.
    // Scenario: sandbox/execution-environment / A passed or retried attempt disposes its round box
    def "a retried attempt: the next round's key disposes the stopped box, and its round runs in a new one"() {
        given:
        world.opened('echo done > output.txt')
        world.closed()
        world.persisted()
        def first = world.box

        when: 'the next attempt opens its round'
        world.opened('echo again > output.txt')

        then:
        !ContainerE2eDocker.containerExists(first)
        world.box != first
        world.running()
    }

    // D9, the same row, the keep taken (a park): the keep of a box already stopped stops nothing
    //     anew, and the sweep leaves the Kept box until its retention age, then ages it out.
    // Scenario: sandbox/execution-environment / A parked task keeps its last round box
    // Scenario: observability/factory-logging / A kept box is named when it is kept
    def "a park keeps the stopped box and names it with its task, and the sweep keeps it until its retention age"() {
        given:
        world.opened('echo done > output.txt')
        world.closed()
        world.persisted()
        def logs = LogCaptureSupport.attach(Class.forName('com.github.oinsio.gnomish.sandbox.environment.ContainerEnvironmentKeeper'))

        when: 'the task parks'
        def started = BoxStartRecord.startedAt(world.box)
        world.dying.keepStopped()
        def lines = logs.list.findAll {
            it.level == Level.INFO
        }*.formattedMessage
        logs.detach()

        then: 'the box stays stopped with its volume, never started again'
        world.kept()
        BoxStartRecord.startedAt(world.box) == started

        and: 'one INFO line names the kept container and, apart from it, the task'
        lines.size() == 1
        lines[0].startsWith("kept container ${world.box} of task ${world.taskId} stopped")

        when: 'the sweep passes within the retention age'
        world.swept()

        then:
        world.kept()

        when: 'and past it'
        world.swept(Duration.ofMillis(1))

        then: 'the Kept box aged out'
        !ContainerE2eDocker.containerExists(world.box)

        and:
        world.secondPassIsNoOp()
    }
}
