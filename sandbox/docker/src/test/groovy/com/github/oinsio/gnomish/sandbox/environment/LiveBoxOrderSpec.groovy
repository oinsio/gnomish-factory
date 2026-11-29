package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.sandbox.SandboxProperties
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import spock.lang.Specification
import spock.lang.TempDir

/**
 * NFR-R3, design D10, D15 and D18 of harden-verification-integrity (task 3.1), on real threads: a
 * box's name enters the live set before the box's first object is created and leaves it after its
 * last object is removed, so a pass that lists the objects and reads the set afterwards — the
 * order design D15 gives the sweep — finds every object it saw of a box in use named by the set,
 * whichever step of the creation or the disposal the pass falls between.
 *
 * <p>The creating slot runs on a thread of its own and is held, by the scripted daemon, before the
 * commands named below; the pass runs on the spec's thread while the slot is held, and releases it
 * when done. The order is made by the gates, never assumed ({@code testing.md}, "A scheduling order
 * is never a premise"). The verdict the sweep then gives an object the set names is task 3.2's
 * ({@code BoxOwnership}, ADR 0021 row 2); this spec pins the order that verdict rests on.
 */
class LiveBoxOrderSpec extends Specification {

    static final String KEY = 'org-repo-7'
    static final long BOUND_SECONDS = 10

    @TempDir
    Path tempDir

    def docker = new ScriptedSandboxDocker()

    /** The gates, each with the command it holds the slot before. */
    final Map<Closure<Boolean>, Gate> gates = [:]

    def setup() {
        Closure<DockerResult> scripted = docker.onRun
        docker.onRun = { List<String> args ->
            gates.findAll { it.key.call(args) }.values().each { it.hold() }
            // The guard answers running only once its creation was recorded, so the box creates its
            // own guard, as against a real daemon (the same answer BoxNameMintingSpec gives).
            boolean guardProbe = args.take(3) == [
                'inspect',
                '-f',
                '{{.State.Running}}'
            ]
            boolean created = docker.runs.any {
                it.take(3) == ['run', '-d', '--name'] && it[3] == args.last()
            }
            guardProbe && !created ? DockerResult.of(1, '', 'No such object') : scripted(args)
        }
    }

    private TaskExecutionEnvironment roundBox() {
        def sandbox = new SandboxProperties('gnomish/img', null, null, null, null, false, null, null, null, null)
        docker.environments(KEY, tempDir.resolve('clone'), sandbox, tempDir.resolve('guards')).roundEnvironment()
    }

    /** The pass: the objects first, the live set after; returns the objects the set names no box of. */
    private List<String> pass() {
        List<String> listed = new ArrayList<>(docker.objects.of(KEY))
        Set<BoxName> live = docker.liveBoxes.names()
        Set<String> named = live.collectMany { BoxName n ->
            [
                FactoryDockerLabels.containerName(n),
                FactoryDockerLabels.guardName(n),
                FactoryDockerLabels.volumeName(n),
                FactoryDockerLabels.networkName(n)
            ]
        } as Set
        listed.findAll { !named.contains(it) }
    }

    def "NFR-R3: a pass between the reservation and each creation step sees no object the live set does not name"() {
        given: 'the slot is held before the image inspection, before the volume, and before the container'
        def beforeAny = gate { List<String> args ->
            args == DockerCommands.inspectImageConfig('gnomish/img')
        }
        def beforeVolume = gate { List<String> args ->
            args.take(2) == ['volume', 'create']
        }
        def beforeContainer = gate { List<String> args ->
            args.take(2) == ['run', '-d'] && args.contains(FactoryDockerLabels.containerName(BoxNames.name(KEY)))
        }
        def box = roundBox()
        def slot = Slot.run { box.materialize('gnomish/t', null) }

        when: 'a pass runs at each hold, then the slot goes on'
        def before = passAt(beforeAny)
        def betweenNetworkAndVolume = passAt(beforeVolume)
        def betweenVolumeAndContainer = passAt(beforeContainer)
        slot.join()

        then: 'nothing existed yet at the first hold, while the name was already in the set'
        before.listed.isEmpty()
        before.live == [BoxNames.name(KEY)] as Set

        and: 'at the later holds the pass saw objects, and the set named every one of them'
        betweenNetworkAndVolume.listed == [
            FactoryDockerLabels.networkName(BoxNames.name(KEY))
        ]
        betweenNetworkAndVolume.unnamed.isEmpty()
        betweenVolumeAndContainer.listed.size() == 2
        betweenVolumeAndContainer.unnamed.isEmpty()

        and: 'the created box, its guard included, is named by the set once the slot returned'
        docker.objects.of(KEY).size() == 4
        pass().isEmpty()
    }

    def "NFR-R3: a pass during the disposal sees no remaining object the live set does not name, and the name leaves last"() {
        given: 'a materialized box, and the slot held before its volume removal'
        def box = roundBox()
        box.materialize('gnomish/t', null)
        def beforeVolumeRemoval = gate { List<String> args ->
            args.take(2) == ['volume', 'rm']
        }
        def slot = Slot.run { box.dispose() }

        when:
        def during = passAt(beforeVolumeRemoval)
        slot.join()

        then: 'the container and the guard were gone, the volume and the network left, and both named'
        during.listed.size() == 2
        during.unnamed.isEmpty()

        and: 'after the disposal nothing is listed and nothing is in use'
        docker.objects.of(KEY).isEmpty()
        docker.liveBoxes.names().isEmpty()
    }

    private Gate gate(Closure<Boolean> command) {
        def gate = new Gate()
        gates[command] = gate
        gate
    }

    /** Waits until the slot is held at {@code gate}, runs the pass, then lets the slot go on. */
    private PassResult passAt(Gate gate) {
        assert gate.arrived.await(BOUND_SECONDS, TimeUnit.SECONDS): 'the slot never reached the gate'
        def result = new PassResult(new ArrayList<>(docker.objects.of(KEY)), docker.liveBoxes.names(), pass())
        gate.released.countDown()
        result
    }

    /** One hold of the creating slot: it arrives, and waits for the pass to release it. */
    static final class Gate {
        final CountDownLatch arrived = new CountDownLatch(1)
        final CountDownLatch released = new CountDownLatch(1)

        void hold() {
            if (arrived.count == 0) {
                return // held once: the first command of its kind for the box
            }
            arrived.countDown()
            assert released.await(BOUND_SECONDS, TimeUnit.SECONDS): 'the pass never released the slot'
        }
    }

    static final class PassResult {
        final List<String> listed
        final Set<BoxName> live
        final List<String> unnamed

        PassResult(List<String> listed, Set<BoxName> live, List<String> unnamed) {
            this.listed = listed
            this.live = live
            this.unnamed = unnamed
        }
    }

    /** The creating slot: its body on a platform thread of its own, its failure rethrown at the join. */
    static final class Slot {
        final Thread thread
        volatile Throwable failure

        private Slot(Closure<?> body) {
            thread = Thread.ofPlatform().start {
                try {
                    body.call()
                } catch (Throwable t) {
                    failure = t
                }
            }
        }

        static Slot run(Closure<?> body) {
            new Slot(body)
        }

        void join() {
            assert thread.join(java.time.Duration.ofSeconds(BOUND_SECONDS)): 'the slot did not finish'
            if (failure != null) {
                throw failure
            }
        }
    }
}
