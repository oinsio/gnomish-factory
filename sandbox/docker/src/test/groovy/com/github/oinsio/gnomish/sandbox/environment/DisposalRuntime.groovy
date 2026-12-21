package com.github.oinsio.gnomish.sandbox.environment

/**
 * A daemon-free runtime for the disposal specs (design D22 of model-task-run-aggregate): it holds
 * named objects, all stamped with the key {@code k9}, answers a stamped listing with what is still
 * held, and applies a removal to its set. A removal of an object no longer held, or of one the
 * scenario refuses, answers an error, as the daemon does. That is what makes the answer of a
 * disposal, judged by the listing after its steps, a question at all.
 */
final class DisposalRuntime {

    static final BoxName BOX = BoxNames.name('k9')

    static final StampSelector KEY = new StampSelector('k9', null)

    /** The four objects of {@link #BOX}, in the order a disposal removes them. */
    static final List<String> OBJECTS = [
        'gnomish-box-k9-s1',
        'gnomish-guard-k9-s1',
        'gnomish-vol-k9-s1',
        'gnomish-net-k9-s1'
    ]

    /** Two boxes of the key: one found by its container and guard, a remnant found by its volume. */
    static final List<String> TWO_BOXES = [
        'gnomish-guard-k9-k0',
        'gnomish-box-k9-k0',
        'gnomish-vol-k9-k0',
        'gnomish-vol-k9-k1',
        'gnomish-net-k9-k0'
    ]

    private static final Map<ObjectKind, String> HEADS = [
        (ObjectKind.CONTAINER): /^gnomish-(box|guard)-/,
        (ObjectKind.VOLUME): /^gnomish-vol-/,
        (ObjectKind.NETWORK): /^gnomish-net-/
    ]

    private DisposalRuntime() {}

    /** The four removals of the box of key {@code k9} with {@code suffix}, in their order. */
    static List<List<String>> removalsOf(String suffix) {
        def box = new BoxName('k9', ObjectRole.MAIN_BOX, suffix)
        [
            DockerCommands.removeContainer(FactoryDockerLabels.containerName(box)),
            GuardCommands.removeGuard(box),
            DockerCommands.removeVolume(FactoryDockerLabels.volumeName(box)),
            DockerCommands.removeNetwork(FactoryDockerLabels.networkName(box)),
        ]
    }

    /** Whether {@code args} is a stamped listing of the key. */
    static boolean isListing(List<String> args) {
        ObjectKind.values().any {
            args == DockerLifecycleCommands.listStamped(it, KEY)
        }
    }

    /**
     * The {@code onRun} closure of a runtime holding {@code held}.
     *
     * @param refused the objects whose removal the runtime refuses
     * @param listingAnswer a listing's scripted answer by kind, or null for the held objects; may throw
     */
    static Closure<DockerResult> host(Collection<String> held, Set<String> refused = [] as Set,
            Closure<DockerResult> listingAnswer = { null }) {
        Set<String> objects = Collections.synchronizedSet(new LinkedHashSet<>(held))
        return { List<String> args ->
            def kind = ObjectKind.values().find {
                args == DockerLifecycleCommands.listStamped(it, KEY)
            }
            if (kind != null) {
                def scripted = listingAnswer(kind)
                if (scripted != null) {
                    return scripted
                }
                synchronized (objects) {
                    return DockerResult.of(0, objects.findAll {
                        it =~ HEADS[kind]
                    }.collect {
                        it + '\n'
                    }.join(''), '')
                }
            }
            def target = args.last()
            if (args.take(2) in [
                        ['rm', '-f'],
                        ['volume', 'rm'],
                        ['network', 'rm']
                    ]) {
                if (target in refused) {
                    return DockerResult.of(1, '', 'Error response from daemon: volume is in use')
                }
                return objects.remove(target) ? DockerResult.of(0, target, '') : DockerResult.of(1, '', 'No such object')
            }
            DockerResult.of(0, '', '')
        }
    }
}
