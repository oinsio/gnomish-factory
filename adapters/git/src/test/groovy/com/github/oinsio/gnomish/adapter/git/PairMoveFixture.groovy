package com.github.oinsio.gnomish.adapter.git

import java.nio.file.Path

/** Another writer of a task's pair, for specs that move both refs at a chosen point of a reader. */
trait PairMoveFixture implements BareGitRepoFixture {

    /**
     * Moves the branch and the register of {@code taskId} to the two ids in one ref transaction, as
     * a closing write does. It runs through a runner of its own, so a spec that wraps the runner of
     * the code under test can call it as another writer.
     */
    void movePair(Path repo, String taskId, String tip, String register) {
        def moved = new GitProcessRunner().run(repo, new RefTransaction([
            new RefTransaction.Update(TaskBranchRefs.head(taskId), tip, null),
            new RefTransaction.Update(FactoryRegisterRefs.of(taskId).name(), register, null)
        ]))
        assert moved.exitCode() == 0: "the ref transaction failed: ${moved.stderr()}"
    }

    /** Lands a commit with its register, over the tree of the branch, as another writer. */
    String otherWriterLands(Path repo, String taskId) {
        String tip = gitOutput(repo, 'rev-parse', TaskBranchRefs.head(taskId))
        String other = gitOutput(repo, '-c', 'user.email=g@b.c', '-c', 'user.name=g',
                'commit-tree', tip + '^{tree}', '-p', tip, '-m', 'other writer')
        movePair(repo, taskId, other, other)
        other
    }
}
