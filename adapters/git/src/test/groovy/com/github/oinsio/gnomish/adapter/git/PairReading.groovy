package com.github.oinsio.gnomish.adapter.git

/** Which git call reads the pair of a task, for a spec that acts right after it ({@link ActsAfterGitCall}). */
final class PairReading {

    private PairReading() {}

    /** Matches the one reading of the pair of {@code taskId}. */
    static Closure<Boolean> of(String taskId) {
        List<String> refs = [
            TaskBranchRefs.head(taskId),
            FactoryRegisterRefs.of(taskId).name()
        ]
        return { List<String> argv ->
            argv.first() == ShownPair.COMMAND && argv.containsAll(refs)
        }
    }
}
