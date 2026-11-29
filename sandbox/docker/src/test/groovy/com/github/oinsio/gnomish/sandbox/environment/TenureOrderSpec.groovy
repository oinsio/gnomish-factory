package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.app.git.TaskIdSanitizer
import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.lease.EpochRecordingTracker
import com.github.oinsio.gnomish.app.lease.LiveTenures
import com.github.oinsio.gnomish.app.port.tracker.ClaimResult
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import spock.lang.Specification
import spock.lang.TempDir

/**
 * NFR-R3, FR12, design D15 as amended 2026-11-30 and D18 of harden-verification-integrity (task
 * 3.1a; ADR 0021 decision 7), on real threads: the claim's tenure is the owner's lease. The epoch is
 * in the tenure book from the claim on, before the first object exists, and every object of the
 * box — the unnamed seed helper and the probe included — is stamped with it, so a pass that lists
 * the objects first and reads the book afterwards (the order D15 gives the sweep) finds each object
 * it saw held by a live tenure, whichever creation step it falls between. Once the tenure has ended,
 * the same read finds none of them held, though the run disposed nothing: what a killed process
 * leaves.
 *
 * <p>The slot claims through the production claim writer ({@link EpochRecordingTracker}) and creates
 * its box through the production creation owner over the scripted daemon, on a thread of its own,
 * held by the daemon before the commands named below; the pass runs on the spec's thread while the
 * slot is held. The order is made by the gates, never assumed ({@code testing.md}, "A scheduling order
 * is never a premise"). An object in flight — a {@code run --rm} helper while its command runs — is
 * listed with the labels its command carries, as a daemon lists a running container.
 *
 * <p>The pass here is the read side and the stamp only: which object a live tenure holds
 * ({@link LiveTenures#holds}). The verdict built on it — age (row 1), "untouched" (row 2), the matrix
 * for an unowned object — is task 3.2's {@code BoxOwnership} and task 3.3's matrix.
 */
class TenureOrderSpec extends Specification {

    static final String TASK_ID = 'org/repo#7'
    static final String KEY = TaskIdSanitizer.sanitize(TASK_ID)
    static final TaskRef REF = new TaskRef(TASK_ID)
    static final ClaimEpoch EPOCH = new ClaimEpoch(41L)
    static final long BOUND_SECONDS = 10

    @TempDir
    Path tempDir

    def docker = new ScriptedSandboxDocker()
    def book = new ClaimEpochBook()

    /** The production claim writer over a tracker that issues {@link #EPOCH} and releases quietly. */
    def tracker = new EpochRecordingTracker([
        claim: { TaskRef ref, String instance ->
            new ClaimResult.Acquired(EPOCH)
        },
        release: { TaskRef ref -> },
    ] as Tracker, book)

    /** The gates, each with the command it holds the slot before. */
    final Map<Closure<Boolean>, Gate> gates = [:]

    /** The {@code run --rm} helpers whose command is running now, by a name of the spec's own. */
    final Map<String, Map<String, String>> inFlight = new ConcurrentHashMap<>()

    def setup() {
        Closure<DockerResult> scripted = docker.onRun
        docker.onRun = { List<String> args ->
            String helper = args.take(2) == ['run', '--rm'] ? 'helper-' + docker.runs.size() : null
            if (helper != null) {
                inFlight[helper] = ScriptedDockerObjects.labels(args)
            }
            try {
                gates.findAll { it.key.call(args) }.values().each { it.hold() }
                // The guard answers running only once its creation was recorded, so the box creates
                // its own guard, as against a real daemon (the answer BoxNameMintingSpec gives).
                boolean guardProbe = args.take(3) == [
                    'inspect',
                    '-f',
                    '{{.State.Running}}'
                ]
                boolean created = docker.runs.any {
                    it.take(3) == ['run', '-d', '--name'] && it[3] == args.last()
                }
                guardProbe && !created ? DockerResult.of(1, '', 'No such object') : scripted(args)
            } finally {
                if (helper != null) {
                    inFlight.remove(helper)
                }
            }
        }
    }

    private def roundBox() {
        def sandbox = new SandboxProperties('gnomish/img', null, null, null, null, false, null, null, null, null)
        def ownership = RunOwnership.of(OwnershipMode.TRACKED, ScriptedSandboxDocker.PROJECT, StampFixture.INSTANCE, TASK_ID, book)
        docker.environments(KEY, tempDir.resolve('clone'), sandbox, tempDir.resolve('guards'), ownership).roundEnvironment()
    }

    /** The pass: the objects first, the book after. */
    private Pass pass() {
        Map<String, Map<String, String>> listed = docker.objects.stampsOf(KEY) + new LinkedHashMap<>(inFlight)
        new Pass(listed, book.liveTenures())
    }

    def "NFR-R3, D15: a pass that lists between the claim and each creation step never finds an object no live tenure holds"() {
        given: 'the slot is held before its first command, before the volume, during the seed clone, and before the container'
        def beforeAny = gate { List<String> args ->
            args == DockerCommands.inspectImageConfig('gnomish/img')
        }
        def beforeVolume = gate { List<String> args ->
            args.take(2) == ['volume', 'create']
        }
        def duringSeed = gate { List<String> args ->
            args.take(2) == ['run', '--rm'] && ScriptedDockerObjects.labels(args)[FactoryDockerLabels.ROLE_LABEL] == ObjectRole.SEED_HELPER.label()
        }
        def beforeContainer = gate { List<String> args ->
            args.take(2) == ['run', '-d'] && args.any {
                it.startsWith(FactoryDockerLabels.CONTAINER_PREFIX)
            }
        }
        def box = roundBox()
        def slot = Slot.run {
            tracker.claim(REF, StampFixture.INSTANCE.value())
            box.materialize('gnomish/t', null)
        }

        when: 'a pass runs at each hold, then the slot goes on'
        def before = passAt(beforeAny)
        def afterNetwork = passAt(beforeVolume)
        def seeding = passAt(duringSeed)
        def afterVolume = passAt(beforeContainer)
        slot.join()
        def created = pass()

        then: 'nothing existed at the first hold, while the tenure was already live'
        before.listed.isEmpty()
        before.tenures.holds(KEY, EPOCH)

        and: 'at every later hold the pass saw objects, and a live tenure held each of them'
        afterNetwork.listed.keySet() == [
            FactoryDockerLabels.networkName(BoxNames.name(KEY))
        ] as Set
        afterVolume.listed.size() == 2
        [afterNetwork, afterVolume].every { it.unheld().isEmpty() }

        and: 'the unnamed seed helper, listed while it ran, is held by its epoch, with no case of its own'
        seeding.listed.values().count {
            it[FactoryDockerLabels.ROLE_LABEL] == ObjectRole.SEED_HELPER.label()
        } == 1
        seeding.unheld().isEmpty()

        and: 'the created box, its guard included, is held once the slot returned'
        created.listed.size() == 4
        created.unheld().isEmpty()
    }

    def "NFR-R3, D15: a pass after the tenure's end finds no object of it held, though nothing was disposed"() {
        given: 'a slot that claims, creates its box and ends its tenure with neither a keep nor a dispose'
        def box = roundBox()
        def slot = Slot.run {
            tracker.claim(REF, StampFixture.INSTANCE.value())
            box.materialize('gnomish/t', null)
            tracker.release(REF)
        }

        when:
        slot.join()
        def after = pass()

        then: 'every object of the box is still there, and not one of them is held'
        after.listed.size() == 4
        after.unheld() == after.listed.keySet()

        and: 'exactly as the book of a process that died answers: no tenure at all'
        after.tenures.isEmpty()
        new ClaimEpochBook().liveTenures().isEmpty()
    }

    def "NFR-R3, D9: a creation that fails part-way leaves its remnant held until the tenure ends, and unheld after"() {
        given: 'the volume creation fails after the network exists'
        Closure<DockerResult> scripted = docker.onRun
        docker.onRun = { List<String> args ->
            args.take(2) == ['volume', 'create'] ? DockerResult.of(1, '', 'no space left on device') : scripted(args)
        }
        def box = roundBox()
        tracker.claim(REF, StampFixture.INSTANCE.value())

        when:
        box.materialize('gnomish/t', null)

        then: 'the failure is the creation\'s own, and the network it created stays, still its tenure\'s'
        thrown(DockerCommandFailedException)
        def during = pass()
        during.listed.keySet() == [
            FactoryDockerLabels.networkName(BoxNames.name(KEY))
        ] as Set
        during.unheld().isEmpty()

        when: 'the tenure ends'
        tracker.release(REF)

        then: 'the remnant is no tenure\'s, as after a kill'
        pass().unheld() == [
            FactoryDockerLabels.networkName(BoxNames.name(KEY))
        ] as Set
    }

    private Gate gate(Closure<Boolean> command) {
        def gate = new Gate()
        gates[command] = gate
        gate
    }

    /** Waits until the slot is held at {@code gate}, runs the pass, then lets the slot go on. */
    private Pass passAt(Gate gate) {
        assert gate.arrived.await(BOUND_SECONDS, TimeUnit.SECONDS): 'the slot never reached the gate'
        def result = pass()
        gate.released.countDown()
        result
    }

    /** One pass's reads: the objects it listed with their labels, then the live tenures. */
    static final class Pass {
        final Map<String, Map<String, String>> listed
        final LiveTenures tenures

        Pass(Map<String, Map<String, String>> listed, LiveTenures tenures) {
            this.listed = listed
            this.tenures = tenures
        }

        /** The listed objects no live tenure of this instance holds, judged by task and epoch label. */
        Set<String> unheld() {
            listed.findAll { name, labels ->
                !tenures.holds(labels[FactoryDockerLabels.TASK_LABEL], new ClaimEpoch(labels[FactoryDockerLabels.EPOCH_LABEL] as long))
            }.keySet()
        }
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
