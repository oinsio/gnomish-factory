package com.github.oinsio.gnomish.sandbox.environment

/**
 * The objects a {@link ScriptedSandboxDocker} holds, by the task label they were created with —
 * what the key-scoped keep and disposal list now that no name is computed from a key (task 2.1 of
 * harden-verification-integrity, design D12). A creation the fake answers records its object, a
 * removal drops it, and a scenario about a box that survived an earlier run plants one. A
 * container's state is never answered from here: the scripted daemon keeps answering every
 * materialize as a fresh one, as it always has.
 */
final class ScriptedDockerObjects {

    private static final String TASK = FactoryDockerLabels.TASK_LABEL + '='

    /** Environment key → object names, in creation order. */
    private final Map<String, List<String>> byKey = [:].withDefault { [] }

    /** Plants objects of {@code environmentKey} that exist before the spec's run, as a kept box's do. */
    void plant(String environmentKey, String... names) {
        byKey[environmentKey].addAll(names)
    }

    /** The names {@code environmentKey}'s objects carry now. */
    List<String> of(String environmentKey) {
        List.copyOf(byKey[environmentKey])
    }

    /**
     * Applies {@code args} to the object set: a listing is answered, a creation or a removal is
     * recorded and left to the scripted answers. Null when the fake's own script answers.
     */
    DockerResult answer(List<String> args) {
        String filtered = args.find { it.startsWith('label=' + TASK) }
        if (filtered != null && args[0] in ['ps', 'volume', 'network']) {
            String key = filtered.substring(('label=' + TASK).length())
            String head = args[0] == 'ps' ? 'gnomish-box-|gnomish-guard-' : args[0] == 'volume' ? 'gnomish-vol-' : 'gnomish-net-'
            return DockerResult.of(0, byKey[key].findAll {
                it =~ ('^(' + head + ')')
            }.collect {
                it + '\n'
            }.join(''), '')
        }
        String labelled = args.find { it.startsWith(TASK) }
        if (labelled != null && created(args) != null) {
            byKey[labelled.substring(TASK.length())] << created(args)
        }
        if (removed(args) != null) {
            byKey.values().each { it.remove(removed(args)) }
        }
        null
    }

    private static String created(List<String> args) {
        if (args.take(2) == ['run', '-d']) {
            return args[args.indexOf('--name') + 1]
        }
        args.take(2) in [
            ['network', 'create'],
            ['volume', 'create']
        ] ? args.last() : null
    }

    private static String removed(List<String> args) {
        args.take(2) in [
            ['rm', '-f'],
            ['volume', 'rm'],
            ['network', 'rm']
        ] ? args.last() : null
    }
}
