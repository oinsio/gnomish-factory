package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.app.lease.ClaimEpochBook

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
 * <p>The slot claims through the production claim writer ({@code EpochRecordingTracker}) and creates
 * its box through the production creation owner over the scripted daemon, on a thread of its own,
 * held by the daemon before the commands named below; the pass runs on the spec's thread while the
 * slot is held. The order is made by the gates, never assumed ({@code testing.md}, "A scheduling order
 * is never a premise"). An object in flight — a {@code run --rm} helper while its command runs — is
 * listed with the labels its command carries, as a daemon lists a running container.
 *
 * <p>The pass here is the read side and the stamp only: which object a live tenure holds
 * ({@code LiveTenures.holds}). The verdict built on it — age (row 1), "untouched" (row 2), the
 * matrix for an unowned object — is task 3.2's {@code BoxOwnership} and task 3.3's matrix.
 */
class TenureOrderSpec extends TenureWorld {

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
        def slot = TenureGatedDaemon.slot(BOUND_SECONDS) {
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
        // Scenario: sandbox/sandbox-lifecycle / A seed helper of a live tenure is owned
        // The read side asks no age: a helper past the minimum age (verdict row 1, task 3.2) reaches
        // this same question, answered by its task and epoch labels alone.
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
        def slot = TenureGatedDaemon.slot(BOUND_SECONDS) {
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

    private TenureGatedDaemon.Gate gate(Closure<Boolean> command) {
        daemon.gate(command)
    }

    /** Waits until the slot is held at {@code gate}, runs the pass, then lets the slot go on. */
    private TenurePass passAt(TenureGatedDaemon.Gate gate) {
        gate.whileHeld { pass() }
    }
}
