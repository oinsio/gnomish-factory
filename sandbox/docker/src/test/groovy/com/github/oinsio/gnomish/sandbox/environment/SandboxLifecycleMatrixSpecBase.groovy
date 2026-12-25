package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.app.git.ProjectScope
import com.github.oinsio.gnomish.app.sandboxlifecycle.OwnershipFixture
import java.time.Duration
import java.time.Instant

/**
 * The world of the sweep-matrix specs (task 3.3 of harden-verification-integrity): a Docker host
 * holding the listed objects one row names, scripted through the real listing, inspect and action
 * argv of {@link SandboxLifecycleSweep}, so a row exercises the whole pass — classification from
 * the labels, the production ownership verdict ({@code OwnershipFixture} over a real tenure book),
 * the decision matrix and the action — and reads back only what the host saw: the verdicts, the
 * {@code stop}/{@code rm} argv, and the key-triple disposals.
 *
 * <p>FR12, NFR-R5, D13, D14, D15 of harden-verification-integrity.
 */
abstract class SandboxLifecycleMatrixSpecBase extends SandboxLifecycleSweepSpecBase {

    static final String PROJECT = 'proj-1'
    static final def SCOPE = new ProjectScope(PROJECT, Optional.empty())
    static final long EPOCH = 7L
    static final Instant RECENT = NOW - Duration.ofDays(1)

    final List<String> disposedKeys = []

    def setup() {
        disposal.disposeEach(_) >> { String key ->
            disposedKeys << key
            [Disposal.GONE]
        }
    }

    /** An object of this instance under {@link #EPOCH}, as every tracked creation stamps it. */
    static Map stamped(String name, ObjectKind kind, String role, String task, Map timing) {
        [name: name, kind: kind, labels: labels(task, role, OwnershipFixture.THIS.value(), EPOCH)] + timing
    }

    /** An object stamped by another instance under {@link #EPOCH}. */
    static Map others(String name, ObjectKind kind, String role, String task, Map timing) {
        [name: name, kind: kind, labels: labels(task, role, OwnershipFixture.OTHER.value(), EPOCH)] + timing
    }

    /** A taskless probe: role and instance only, no epoch (design D14 as amended). */
    static Map probe(String name, ObjectKind kind) {
        [name: name, kind: kind, labels: labels(DockerImageReadiness.HELPER_KEY, 'probe', OwnershipFixture.THIS.value(), null),
            running: kind == ObjectKind.CONTAINER, finished: null]
    }

    /** An object created before the stamp: no instance, no epoch. */
    static Map unstamped(String name, ObjectKind kind, String role, String task, Map timing) {
        [name: name, kind: kind, labels: labels(task, role, null, null)] + timing
    }

    static Map up() {
        [running: true, finished: null]
    }

    static Map down(Instant finished) {
        [running: false, finished: finished]
    }

    /** Runs one pass of the sweep over {@code objects}, judged by {@code ownership}. */
    void pass(List<Map> objects, def ownership) {
        docker.onRun = { List<String> args -> answer(objects, args) }
        sweep.evaluate(SCOPE, ownership, NOW, THRESHOLDS)
    }

    /** The argv of every act the pass took on an object: a stop or a removal by name. */
    List<List<String>> acts() {
        docker.runs.findAll {
            it[0] in ['stop', 'rm'] || (it[0] in ['volume', 'network'] && it[1] == 'rm')
        }
    }

    protected DockerResult answer(List<Map> objects, List<String> args) {
        if (existenceProbe(args)) {
            return absent()
        }
        def listings = [
            (ObjectKind.CONTAINER): DockerLifecycleCommands.listFactoryContainersWithLabels(PROJECT),
            (ObjectKind.VOLUME) : DockerLifecycleCommands.listFactoryVolumesWithLabels(PROJECT),
            (ObjectKind.NETWORK) : DockerLifecycleCommands.listFactoryNetworksWithLabels(PROJECT)]
        def kind = listings.find { it.value == args }?.key
        if (kind != null) {
            return ok(objects.findAll {
                it.kind == kind
            }.collect {
                "${it.name}\t${it.labels}\n"
            }.join(''))
        }
        def container = objects.find {
            args == DockerLifecycleCommands.inspectContainerTiming(it.name)
        }
        if (container != null) {
            return ok("${container.running} ${container.finished ?: '0001-01-01T00:00:00Z'} ${OLD} ${OLD}")
        }
        def remnant = objects.find {
            args == DockerLifecycleCommands.inspectVolumeCreatedAt(it.name) ||
            args == DockerLifecycleCommands.inspectNetworkCreatedAt(it.name)
        }
        remnant != null ? ok(OLD.toString()) : ok('')
    }

    protected static String labels(String task, String role, String instance, Long epoch) {
        def pairs = [
            (FactoryDockerLabels.TASK_LABEL): task,
            (FactoryDockerLabels.ROLE_LABEL): role,
            (FactoryDockerLabels.MODE_LABEL): 'tracked']
        if (instance != null) {
            pairs[FactoryDockerLabels.INSTANCE_LABEL] = instance
        }
        if (epoch != null) {
            pairs[FactoryDockerLabels.EPOCH_LABEL] = epoch.toString()
        }
        pairs.collect { k, v -> "${k}=${v}" }.join(',')
    }
}
