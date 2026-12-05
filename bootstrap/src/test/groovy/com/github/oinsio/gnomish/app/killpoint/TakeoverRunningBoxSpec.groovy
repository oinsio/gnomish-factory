package com.github.oinsio.gnomish.app.killpoint

import com.github.oinsio.gnomish.adapter.git.DenialCursorSource
import com.github.oinsio.gnomish.app.ParkPipelines
import com.github.oinsio.gnomish.sandbox.environment.ScriptedSandboxDocker
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR16, NFR-R5 and design D20 of harden-verification-integrity (ADR 0021: a box is never entered
 * again), through {@code take}: the first instance died with its round box still running, the claim
 * reaper removed its claim, and a second instance takes the task over through the production claimed
 * run ({@code TakeClaimAndWork}) over the daemon-free container medium. The component rows are
 * {@code KeptBoxSalvageContainerSpec} (a real daemon) and {@code BoxLifecycleSalvageKillPointSpec};
 * this one asserts that the take path reaches them in order.
 *
 * <p>The order is read from one log of every command the scripted daemon received — its {@code
 * docker} calls and its exec launches, interleaved as they arrived on the take's own thread — so the
 * order asserted is the order the takeover issued, never a scheduling premise.
 */
class TakeoverRunningBoxSpec extends Specification implements TakeKillPointWorlds {

    private static final String KEY = 'PROJ-1'
    private static final String OLD_BOX = "gnomish-box-${KEY}-old1"

    @TempDir
    Path tempDir

    private ScriptedSandboxDocker docker = new ScriptedSandboxDocker()
    private TakeKillPointWorld world

    /** Every command the scripted daemon received, in order: {@code [run, argv]} or {@code [exec, argv]}. */
    private final List<List> received = []

    def setup() {
        world = takeContainerWorld(tempDir, ParkPipelines.escalating(), DenialCursorSource.NONE, docker)
        Closure scripted = docker.onRun
        docker.onRun = { List<String> args ->
            received << ['run', args]
            scripted(args)
        }
        docker.execExit = { List<String> args ->
            received << ['exec', args]
            null
        }
        // The round box the dead instance left running, with its guard, volume and network.
        docker.objects.plant(KEY, OLD_BOX, "gnomish-guard-${KEY}-old1", "gnomish-vol-${KEY}-old1",
                "gnomish-net-${KEY}-old1")
    }

    // Scenario: tracker/tracker-take / Takeover of a task whose box still runs stops it first
    def "D20: a take that seizes a task whose dead holder left its round box running stops it before any salvage, and runs no round in it"() {
        when: 'the reaper removed the dead holder\'s claim, and another instance takes the task over'
        world.reap()
        world.secondRoutes.claimed.call(world.claimAsSecondInstance())

        then: 'the old box was stopped once, and before anything was read or salvaged from it'
        int stop = received.findIndexOf { it == ['run', ['stop', OLD_BOX]] }
        stop >= 0
        received.count { it == ['run', ['stop', OLD_BOX]] } == 1
        int helper = received.findIndexOf { kind, List<String> args ->
            kind == 'run' && args.take(2) == ['run', '-d'] && args.any {
                it.startsWith("gnomish-salvage-${KEY}-")
            }
        }
        helper> stop
        received.take(stop).every { kind, List<String> args ->
            kind == 'run' && !(args.take(2) == ['run', '-d'] && args.any {
                it.startsWith('gnomish-salvage-')
            }) &&
            args[0] != 'logs' && !(args[0] == 'cp' || args.contains('--volumes-from'))
        }

        and: 'the old box was never started, and no command ran inside it'
        !received.any { kind, List<String> args ->
            kind == 'run' && args[0] == 'start' && args.contains(OLD_BOX)
        }
        !received.any { kind, List<String> args ->
            kind == 'exec' && args.contains(OLD_BOX)
        }

        and: 'the takeover\'s round ran in a box of its own, created after the old one was stopped'
        int box = received.findIndexOf { kind, List<String> args ->
            kind == 'run' && args.take(2) == ['run', '-d'] && args.any {
                it.startsWith("gnomish-box-${KEY}-") && it != OLD_BOX
            }
        }
        box> stop
        def rounds = received.findAll { kind, List<String> args ->
            kind == 'exec' && args.contains('stream-json')
        }
        !rounds.isEmpty()
        rounds.every { kind, List<String> args ->
            args.any {
                it.startsWith("gnomish-box-${KEY}-") && it != OLD_BOX
            }
        }
    }
}
