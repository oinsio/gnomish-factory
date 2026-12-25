package com.github.oinsio.gnomish.sandbox.environment

import java.time.Duration
import java.time.Instant

/**
 * A daemon-free host for the box inventory's specs (design D21 of model-task-run-aggregate): it holds
 * named objects with their labels and their timestamps, answers the host-wide and the keyed stamped
 * listings, the timing and creation inspects, the listing by an object's name, a stop and the removals, and
 * applies a stop or a removal to what it holds. An object it no longer holds answers an inspect and
 * a removal with an error, as the daemon does.
 */
final class InventoryRuntime {

    static final Instant NOW = Instant.parse('2026-12-18T12:00:00Z')

    static final class Held {
        String name
        ObjectKind kind
        Map<String, String> labels
        boolean running
        Instant created
    }

    final Map<String, Held> objects = Collections.synchronizedMap(new LinkedHashMap<>())
    /** Every argv the inventory ran, in order. */
    final List<List<String>> runs = Collections.synchronizedList([])
    /** Objects whose removal the runtime refuses. */
    Set<String> refused = [] as Set
    /** Containers whose stop the runtime refuses. */
    Set<String> stopRefused = [] as Set
    /** Guard logs by guard name; a guard with none answers an empty log. */
    Map<String, String> guardLogs = [:]
    /** Called after every argv is answered: lets a spec change the host between two runs. */
    Closure afterRun = { List<String> args -> }
    /** Whether the host-wide listing is refused. */
    boolean listingRefused
    /** Whether a listing by an object's name is refused: the runtime answers no "is it still there". */
    boolean nameListingRefused

    /** The stamp labels of an object of a box of {@code key} under {@code project}. */
    static Map<String, String> stamp(String project, String key, String role = 'main', String mode = 'tracked') {
        [
            (FactoryDockerLabels.FACTORY_LABEL): 'true',
            (FactoryDockerLabels.TASK_LABEL): key,
            (FactoryDockerLabels.MODE_LABEL): mode,
            (FactoryDockerLabels.PROJECT_LABEL): project,
            (FactoryDockerLabels.ROLE_LABEL): role,
        ]
    }

    /** Holds the four objects of a box (or those named in {@code kinds}), created {@code age} ago. */
    InventoryRuntime box(String project, String key, String suffix) {
        box([:], project, key, suffix)
    }

    InventoryRuntime box(Map options, String project, String key, String suffix) {
        Duration age = options.age ?: Duration.ofDays(3)
        List<String> kinds = options.kinds ?: ['box', 'guard', 'vol', 'net']
        String role = key.endsWith('-j') ? 'judge' : key.endsWith('-v') ? 'verification' : 'main'
        kinds.each { kind ->
            def labels = stamp(project, key, kind == 'guard' ? 'guard' : role, options.mode ?: 'tracked')
            hold("gnomish-${kind}-${key}-${suffix}".toString(),
                    kind in ['box', 'guard'] ? ObjectKind.CONTAINER : kind == 'vol' ? ObjectKind.VOLUME : ObjectKind.NETWORK,
                    labels, kind == 'box' && options.running == true || kind == 'guard' && options.running == true, NOW - age)
        }
        this
    }

    InventoryRuntime hold(String name, ObjectKind kind, Map<String, String> labels, boolean running = false,
            Instant created = NOW - Duration.ofDays(3)) {
        objects[name] = new Held(name: name, kind: kind, labels: labels, running: running, created: created)
        this
    }

    Set<String> names() {
        synchronized (objects) {
            new LinkedHashSet<>(objects.keySet())
        }
    }

    RecordingDockerCli docker() {
        def docker = new RecordingDockerCli()
        docker.onRun = { List<String> args ->
            runs << args
            def answer = answer(args)
            afterRun(args)
            answer
        }
        docker
    }

    private DockerResult answer(List<String> args) {
        def every = StampSelector.everyFactoryObject()
        def kind = ObjectKind.values().find {
            args == DockerLifecycleCommands.listStamped(it, every)
        }
        if (kind != null) {
            if (listingRefused) {
                return DockerResult.of(1, '', 'Error response from daemon: nope')
            }
            return DockerResult.of(0, held(kind).collect {
                it.name + '\t' + it.labels.collect { k, v ->
                    "${k}=${v}"
                }.join(',')
            }.join('\n'), '')
        }
        def named = args.find { it.startsWith('name=') }
        if (named != null) {
            if (nameListingRefused) {
                return DockerResult.of(1, '', 'Error response from daemon: nope')
            }
            def listedKind = args[0] == 'ps' ? ObjectKind.CONTAINER : args[0] == 'volume' ? ObjectKind.VOLUME : ObjectKind.NETWORK
            String part = named.substring('name='.length())
            return DockerResult.of(0, held(listedKind).findAll {
                it.name.contains(part)
            }*.name.join('\n'), '')
        }
        def keyed = keyedListing(args)
        if (keyed != null) {
            return DockerResult.of(0, keyed.join('\n'), '')
        }
        String last = args.last()
        Held object = objects[last]
        if (args[0] == 'logs') {
            return object == null ? gone(last) : DockerResult.of(0, '', guardLogs[last] ?: '')
        }
        if (args == DockerLifecycleCommands.inspectContainerTiming(last)) {
            return object?.kind != ObjectKind.CONTAINER ? gone(last)
                    : DockerResult.of(0, "${object.running} ${object.running ? '0001-01-01T00:00:00Z' : object.created} ${object.created} ${object.created}", '')
        }
        if (args == DockerLifecycleCommands.inspectVolumeCreatedAt(last)) {
            return object?.kind != ObjectKind.VOLUME ? gone(last) : DockerResult.of(0, object.created.toString(), '')
        }
        if (args == DockerLifecycleCommands.inspectNetworkCreatedAt(last)) {
            return object?.kind != ObjectKind.NETWORK ? gone(last) : DockerResult.of(0, "\"${object.created}\"", '')
        }
        if (args == DockerCommands.stop(last)) {
            if (object == null || last in stopRefused) {
                return gone(last)
            }
            object.running = false
            return DockerResult.of(0, last, '')
        }
        if (args in [
                    DockerCommands.removeContainer(last),
                    DockerCommands.removeVolume(last),
                    DockerCommands.removeNetwork(last)
                ]) {
            if (object == null || last in refused) {
                return gone(last)
            }
            objects.remove(last)
            return DockerResult.of(0, last, '')
        }
        gone(last)
    }

    private static DockerResult gone(String name) {
        DockerResult.of(1, '', 'Error: No such object: ' + name)
    }

    private List<Held> held(ObjectKind kind) {
        synchronized (objects) {
            objects.values().findAll { it.kind == kind }.toList()
        }
    }

    /** The answer of a keyed stamped listing: the names of the objects of its kind whose labels it names. */
    private List<String> keyedListing(List<String> args) {
        if (!(args[0] in ['ps', 'volume', 'network']) || args.contains('\t{{.Labels}}')) {
            return null
        }
        int format = args.indexOf('--format')
        if (format < 0 || args[format + 1].contains('Labels')) {
            return null
        }
        def kind = args[0] == 'ps' ? ObjectKind.CONTAINER : args[0] == 'volume' ? ObjectKind.VOLUME : ObjectKind.NETWORK
        def filters = []
        args.eachWithIndex { a, i ->
            if (a == '--filter') filters << args[i + 1]
        }
        held(kind).findAll { object ->
            filters.every { String f ->
                def pair = f.substring('label='.length())
                int eq = pair.indexOf('=')
                eq < 0 ? object.labels.containsKey(pair) : object.labels[pair.substring(0, eq)] == pair.substring(eq + 1)
            }
        }*.name
    }
}
