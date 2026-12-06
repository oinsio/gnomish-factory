package com.github.oinsio.gnomish.sandbox.environment

/**
 * The objects a {@link ScriptedSandboxDocker} holds, each with the labels it was created with —
 * what a stamped listing selects now that no name is computed from a key (design D12 of
 * harden-verification-integrity, task 2.3). A creation the fake answers records its object and its
 * {@code --label} pairs, a removal drops it, and a scenario about a box that survived an earlier run
 * plants one with the labels that run stamped. A listing answers the objects carrying every {@code
 * label=k=v} filter it names, as docker ANDs them. A container's state is never answered from
 * here: the scripted daemon keeps answering every materialize as a fresh one, as it always has.
 */
final class ScriptedDockerObjects {

    private static final String TASK = FactoryDockerLabels.TASK_LABEL

    /** Object name → its labels, in creation order. */
    private final Map<String, Map<String, String>> labelled = [:]

    /**
     * Plants objects of {@code environmentKey} that exist before the spec's run, as a kept box's do:
     * stamped with the task label, the project {@link ScriptedSandboxDocker#environments} builds
     * under, and no instance of this run's — an earlier run created them.
     */
    void plant(String environmentKey, String... names) {
        names.each {
            labelled[it] = [(TASK): environmentKey, (FactoryDockerLabels.PROJECT_LABEL): ScriptedSandboxDocker.PROJECT]
        }
    }

    /** The names {@code environmentKey}'s objects carry now. */
    List<String> of(String environmentKey) {
        labelled.findAll { it.value[TASK] == environmentKey }*.key
    }

    /**
     * {@code environmentKey}'s objects now, each with the labels it was created with — what a
     * sweep's listing reads a stamp from (design D14, D15 of harden-verification-integrity). A copy,
     * detached from later creations and removals.
     */
    Map<String, Map<String, String>> stampsOf(String environmentKey) {
        labelled.findAll {
            it.value[TASK] == environmentKey
        }.collectEntries {
            [(it.key): new LinkedHashMap<>(it.value)]
        }
    }

    /**
     * Applies {@code args} to the object set: a listing is answered, a creation or a removal is
     * recorded and left to the scripted answers. Null when the fake's own script answers.
     */
    DockerResult answer(List<String> args) {
        Map<String, String> filters = labelFilters(args)
        if (filters.containsKey(TASK) && args[0] in ['ps', 'volume', 'network']) {
            String head = args[0] == 'ps' ? 'gnomish-box-|gnomish-guard-' : args[0] == 'volume' ? 'gnomish-vol-' : 'gnomish-net-'
            return DockerResult.of(0, labelled.findAll { entry ->
                entry.key =~ ('^(' + head + ')') && filters.every {
                    entry.value[it.key] == it.value
                }
            }.collect {
                it.key + '\n'
            }.join(''), '')
        }
        String created = created(args)
        if (created != null && labels(args).containsKey(TASK)) {
            labelled[created] = labels(args)
        }
        if (removed(args) != null) {
            labelled.remove(removed(args))
        }
        null
    }

    /** The {@code --filter label=k=v} pairs of a listing (a bare {@code label=k} filter is skipped). */
    private static Map<String, String> labelFilters(List<String> args) {
        args.findAll {
            it.startsWith('label=') && it.indexOf('=', 6) > 0
        }.collectEntries {
            String pair = it.substring(6)
            [(pair.substring(0, pair.indexOf('='))): pair.substring(pair.indexOf('=') + 1)]
        }
    }

    /** The {@code --label k=v} pairs of a creation, the stamp it carries. */
    /**
     * The base task key an object's labels name — its task label with a judge or verification box's
     * role suffix removed, through the production classification — the key the tenure book's read
     * side is asked by (design D15 of harden-verification-integrity).
     */
    static String taskKeyOf(Map<String, String> labels) {
        ObjectRoleClassifier.baseTaskKey(labels[TASK])
    }

    static Map<String, String> labels(List<String> args) {
        Map<String, String> found = [:]
        args.eachWithIndex { String arg, int i ->
            if (arg == '--label' && i + 1 <args.size() && args[i + 1].contains('=')) {
                String pair = args[i + 1]
                found[pair.substring(0, pair.indexOf('='))] = pair.substring(pair.indexOf('=') + 1)
            }
        }
        found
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
