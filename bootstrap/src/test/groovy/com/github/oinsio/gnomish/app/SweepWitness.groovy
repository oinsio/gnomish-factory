package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.port.tracker.InstanceId
import com.github.oinsio.gnomish.app.sandboxlifecycle.BoxOwnership
import com.github.oinsio.gnomish.app.sandboxlifecycle.OwnershipFixture
import com.github.oinsio.gnomish.app.sandboxlifecycle.OwnershipListing
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepInstance
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepOwnership
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepVerdict
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepVerdictListener
import com.github.oinsio.gnomish.app.serve.SandboxLifecyclePass
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import com.github.oinsio.gnomish.sandbox.environment.StampFixture
import java.nio.file.Path
import java.time.Duration
import java.time.InstantSource

/**
 * The production sweep pass, run at a step of a container run and asked what it did to one task's
 * objects (G6, M5 of harden-verification-integrity; design D15, ADR 0021 "What the sweep may judge").
 * Each {@link #pass} runs the pass twice — as the instance whose tenure book holds the task's epoch,
 * and as a sibling instance that lists the claim of that epoch — over thresholds of one millisecond,
 * so the minimum age and the retention age protect nothing and an object can survive only by its
 * ownership verdict. It records the task's objects (and each container's running state) before and
 * after, and every verdict the passes gave them.
 *
 * <p>At a park the tenure has ended: the pass then holds no epoch and lists the task awaiting a
 * human (row 6), which is what a tracker shows for a parked task.
 */
final class SweepWitness {

    /** One step's sweep: the task's objects before and after, and the verdicts they got. */
    static final class Step {
        String name
        Map<String, String> before
        Map<String, String> after
        List<SweepVerdict> verdicts = []
    }

    final List<Step> steps = []

    private final Path cloneDir
    private final String taskId
    private final InstanceId instance
    private final SandboxLifecyclePass pass

    SweepWitness(Path cloneDir, String taskId, InstanceId instance, String image) {
        this.cloneDir = cloneDir
        this.taskId = taskId
        this.instance = instance
        def tiny = Duration.ofMillis(1)
        def ages = new SandboxProperties(image, null, null, null, [], false, null, tiny, tiny, tiny, null, null)
        // real-time-wiring: a real Docker daemon stamps the boxes' creation on the wall clock, and the
        //     pass ages them against its clock; the end-to-end layer needs the same time.
        this.pass = SandboxLifecyclePassFactory.create(ages, new FactoryProperties(null, null, null, null), InstantSource.system())
    }

    /** Sweeps at the step named {@code step}, as both instances; {@code parked} once the task waits for a human. */
    void pass(String step, boolean parked = false) {
        def record = new Step(name: step, before: objects())
        SweepVerdictListener ownOnly = { SweepVerdict v ->
            if (v.objectName().contains(taskId)) {
                record.verdicts << v
            }
        }
        pass.run(cloneDir, thisInstance(parked), ownOnly)
        pass.run(cloneDir, OwnershipFixture.asOther(parked
                ? [
                    OwnershipFixture.awaitingHuman(taskId)
                ]
                : [
                    OwnershipFixture.claimed(taskId, StampFixture.EPOCH.token())
                ]), ownOnly)
        record.after = objects()
        steps << record
    }

    /** The names of the steps whose sweep changed, stopped or removed an object of the task. */
    List<String> touched() {
        steps.findAll { it.before != it.after }*.name
    }

    /** The ownership reasons the verdicts of the steps {@code which} selects gave the task's objects. */
    Set<String> reasons(Closure<Boolean> which) {
        steps.findAll(which)*.verdicts.flatten()*.reason() as Set
    }

    /** The task's objects by name, each container as {@code running} or {@code stopped}, a volume or network as {@code present}. */
    Map<String, String> objects() {
        ContainerE2eDocker.taskObjects(taskId).collectEntries { String name ->
            def container = !name.startsWith('gnomish-vol-') && !name.startsWith('gnomish-net-')
            [(name): container ? (ContainerE2eDocker.containerRunning(name) ? 'running' : 'stopped') : 'present']
        }
    }

    private SweepOwnership thisInstance(boolean parked) {
        def book = parked ? new ClaimEpochBook() : OwnershipFixture.book([(taskId): StampFixture.EPOCH.token()])
        def open = parked ? [
            OwnershipFixture.awaitingHuman(taskId)
        ] : []
        new BoxOwnership(book, {
            open
        } as OwnershipListing, {
            instance
        } as SweepInstance)
    }
}
