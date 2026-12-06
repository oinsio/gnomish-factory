package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.git.TaskIdSanitizer
import com.github.oinsio.gnomish.app.port.agent.RoundClose
import com.github.oinsio.gnomish.app.port.git.CurrentRound
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.ToolCall
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.fake.RoundStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.gitobjects.GitObjects
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import java.util.Optional
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR21, FR22 of add-sandbox-core (design D15); FR8 of harden-verification-integrity (design D19):
 * the sandboxed persist port is strict — when the state commit built in the factory clone cannot
 * land, the failure surfaces as {@link GitPersistFailedException} naming the step, never a silent
 * return, and nothing moved: the compare-and-swap on the round's last registered commit refuses a
 * branch another writer moved.
 */
class EnvironmentStateCommitFailureSpec extends Specification implements BareGitRepoFixture {

    static final String TASK = 'FAIL-1'
    static final String BRANCH = TaskIdSanitizer.branchName(TASK)

    @TempDir
    Path tempDir

    def runner = new GitProcessRunner()
    Path cloneDir
    LocalBoxEnvironment box
    CurrentRound rounds = new CurrentRound()
    EnvironmentRoundSnapshot snapshotStep
    EnvironmentAttemptPersistence persistence

    def setup() {
        cloneDir = initWorkingRepo(tempDir, 'factory-clone')
        new File(cloneDir.toFile(), 'seed.txt').text = 'seed'
        commitAll(cloneDir)
        gitOutput(cloneDir, 'branch', BRANCH)
        // The branch starts at a registered closing commit, as STARTED leaves it (design D13).
        gitOutput(cloneDir, 'update-ref', 'refs/gnomish-factory/' + BRANCH.substring('gnomish/'.length()), 'refs/heads/' + BRANCH)
        box = new LocalBoxEnvironment(cloneDir, Files.createDirectories(tempDir.resolve('box')))
        box.materialize(BRANCH, null)
        def gitObjects = GitObjects.open(cloneDir.resolve('.git'), Files.createDirectories(tempDir.resolve('tmp')))
        snapshotStep = new EnvironmentRoundSnapshot(box, runner, cloneDir, OpenedRound.reopen(rounds, cloneDir, BRANCH))
        persistence = new EnvironmentAttemptPersistence({
            -> Optional.of(box)
        }, runner, cloneDir, gitObjects, rounds, ClaimEpochSource.NONE, new VirtualClock())
    }

    def "FR8: a branch moved since the round's last registered commit refuses the state commit and moves nothing"() {
        given: 'a snapshotted round'
        new File(box.workingCopy.toFile(), 'work.txt').text = 'gnome work'
        def snapshot = snapshotStep.snapshot(TASK, 'implement', 1, RoundClose.VERIFIABLE)

        and: 'another writer moved the branch in the clone after the snapshot was registered'
        def tree = gitOutput(cloneDir, 'rev-parse', snapshot + '^{tree}')
        def other = gitOutput(cloneDir, 'commit-tree', tree, '-p', snapshot, '-m', 'another writer')
        gitOutput(cloneDir, 'update-ref', 'refs/heads/' + BRANCH, other)

        when:
        persistence.persist(TASK, RoundStates.recorded(TRACE.key()), TRACE)

        then: 'the strict port throws, naming the step'
        def ex = thrown(GitPersistFailedException)
        ex.message.contains('state commit')

        and: 'neither ref moved to a state commit: the branch keeps the other writer\'s, the register the snapshot'
        gitOutput(cloneDir, 'rev-parse', 'refs/heads/' + BRANCH) == other
        gitOutput(cloneDir, 'rev-parse', 'refs/gnomish-factory/' + TASK) == snapshot
    }

    private static final ToolTrace TRACE = new ToolTrace(new AttemptKey(TASK, 'implement', 1), [
        new ToolCall(0, 'bash', Instant.parse('2026-08-08T09:00:00Z'), Duration.ofMillis(100))
    ])
}
