package com.github.oinsio.gnomish.app

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import java.nio.file.Files
import java.nio.file.Path

/**
 * A task branch as release 0.1.0 left it at origin: `.gnomish-task/task.json` and `state.json` of
 * version 1, the branch and its factory register at origin and in the registered clone (FR13, NFR-R2, UX2 of
 * model-task-run-aggregate). The state files are the ones a 0.1.0 runner wrote, kept under
 * `adapters/git/src/test/resources/legacy-state/`; the task file is the 0.1.0 shape with this
 * spec's task in it. The commits are made in a clone of the operator's own, as no factory of this
 * release can write version 1.
 */
trait VersionOneBranchFixture implements BareGitRepoFixture {

    static final String BRANCH = 'gnomish/PROJ-1'
    static final String REGISTER = 'refs/gnomish-factory/PROJ-1'

    abstract Path getTempDir()

    abstract Path getProjectDir()

    /** A state file written by release 0.1.0, by its fixture name. */
    static String legacyState(String name) {
        Files.readString(RepoSourceTree.repoRoot().resolve("adapters/git/src/test/resources/legacy-state/${name}.state.json"))
    }

    /** The `task.json` of release 0.1.0 for this spec's task, over {@code baseCommit}, with {@code outcome}. */
    static String legacyTask(String baseCommit, Map outcome) {
        taskFile(1, baseCommit, outcome)
    }

    /** This spec's `task.json` at {@code version}, over {@code baseCommit}, with {@code outcome}. */
    static String taskFile(int version, String baseCommit, Map outcome) {
        new ObjectMapper().writeValueAsString([version : version, taskId: 'PROJ-1', title: 'Add widgets', body: 'please add widgets',
            createdAt : '2026-12-01T10:00:00.000Z', baseCommit: baseCommit, decisions: [], outcome: outcome,
            lastEscalation: null, trackerWritePending: null, baseRef: null, baseRule: null, baseKind: null])
    }

    /**
     * A task in flight under 0.1.0: one lifecycle commit carrying both files of version 1, its
     * register on it, at origin and in the registered clone.
     *
     * @return the registered commit
     */
    String inFlightVersionOneBranch(String stateFixture) {
        Path work = versionOneClone('in-flight')
        String base = gitOutput(work, 'rev-parse', 'HEAD')
        envelope(work, legacyTask(base, null), legacyState(stateFixture))
        String tip = commitAs(work, 'gnomish: task started')
        pushPair(work)
        tip
    }

    /**
     * A task delivered under 0.1.0: the started commit, the {@code Completed} commit, and the
     * cleanup commit that removed `.gnomish-task/`, with the register on the cleanup commit.
     *
     * @return the commits, oldest first: started, completed, cleanup
     */
    List<String> deliveredVersionOneBranch() {
        deliveredBranch('delivered', { String base ->
            legacyTask(base, [type: 'completed'])
        }, legacyState('after-pass'))
    }

    /**
     * A delivered branch, as {@link #deliveredVersionOneBranch} builds it, whose {@code Completed}
     * commit carries the task file {@code completedTask} makes from the base commit and the state
     * file {@code completedState}.
     *
     * @return the commits, oldest first: started, completed, cleanup
     */
    List<String> deliveredBranch(String name, Closure<String> completedTask, String completedState) {
        Path work = versionOneClone(name)
        String base = gitOutput(work, 'rev-parse', 'HEAD')
        envelope(work, legacyTask(base, null), legacyState('mid-visit'))
        String started = commitAs(work, 'gnomish: task started')
        envelope(work, completedTask(base), completedState)
        String completed = commitAs(work, 'gnomish: task completed')
        gitOutput(work, 'rm', '-r', '-q', '.gnomish-task')
        String cleanup = commitAs(work, 'gnomish: cleanup')
        pushPair(work)
        [started, completed, cleanup]
    }

    /** The operator's clone of origin, on a branch made from origin's default branch. */
    private Path versionOneClone(String name) {
        Path work = tempDir.resolve("version-one-${name}")
        seedClone(tempDir, tempDir.resolve('origin.git').toString(), work)
        gitOutput(work, 'checkout', '-q', '-b', 'task', 'origin/' + currentBranch(projectDir))
        work
    }

    private static void envelope(Path work, String task, String state) {
        Path dir = Files.createDirectories(work.resolve('.gnomish-task'))
        Files.writeString(dir.resolve('task.json'), task)
        Files.writeString(dir.resolve('state.json'), state)
    }

    private String commitAs(Path work, String subject) {
        gitOutput(work, 'add', '-A')
        gitOutput(work, '-c', 'user.email=o@b.c', '-c', 'user.name=o', 'commit', '-q', '-m', subject)
        gitOutput(work, 'rev-parse', 'HEAD')
    }

    /** The pair at origin, and in the registered clone that release 0.1.0 worked in. */
    private void pushPair(Path work) {
        gitOutput(work, 'push', '-q', 'origin', "HEAD:refs/heads/${BRANCH}", "HEAD:${REGISTER}")
        [
            "refs/heads/${BRANCH}:refs/heads/${BRANCH}",
            "${REGISTER}:${REGISTER}"
        ].each { String refspec ->
            assert fetchFromOrigin(projectDir, refspec).exitCode() == 0
        }
    }

    /**
     * The restart steps of the section "The task branch format is version 2" of
     * `docs/releases/v0.2.0.md`, read from the notes and run as they are written, in the
     * registered clone the first step changes to: the proof is of the text an operator reads.
     */
    void applyReleaseNotesRestart(String task) {
        List<String> steps = releaseNotesRestartSteps()
        assert steps.first() == 'cd <the registered clone>'
        steps.drop(1).each { String step ->
            List<String> argv = step.replace('<task>', task).split(' ') as List<String>
            assert argv.first() == 'git': "a step of the notes that is not git: ${step}"
            assert gitExitCode(projectDir, *argv.drop(1)) == 0: "the step of the notes failed: ${step}"
        }
    }

    /** The lines of the one shell block of the section, in order. */
    static List<String> releaseNotesRestartSteps() {
        String section = releaseNotesSection()
        String block = section.substring(section.indexOf('```bash\n') + '```bash\n'.length())
        block.substring(0, block.indexOf('```')).readLines()*.strip().findAll {
            !it.isEmpty()
        }
    }

    /** The section "The task branch format is version 2" of the release notes, as written. */
    static String releaseNotesSection() {
        String notes = Files.readString(RepoSourceTree.repoRoot().resolve('docs/releases/v0.2.0.md'))
        String section = notes.substring(notes.indexOf('## The task branch format is version 2'))
        section.substring(0, section.indexOf('\n## ', 1))
    }
}
