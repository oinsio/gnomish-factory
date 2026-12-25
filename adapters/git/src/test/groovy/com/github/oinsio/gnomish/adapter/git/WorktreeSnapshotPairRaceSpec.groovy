package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.RoundToken
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR8, UX2 of fix-torn-pair-read (design D7): a host round snapshot stands on the one reading of the pair it begins
 * with. Another writer moves the pair at a chosen git call of it, on a real repository.
 */
class WorktreeSnapshotPairRaceSpec extends Specification
implements RegisteredRoundFixture, PairMoveFixture, PlumbingCommitFixture {

    private static final String REGISTER = 'refs/gnomish-factory/PROJ-1'

    @TempDir
    Path tempDir

    def setup() {
        setupRegisteredRound()
    }

    // Scenario: git/git-task-persistence / A commit landing during a host snapshot fails that snapshot
    def "FR8: a commit that lands after #step fails the snapshot and stays the tip"() {
        given:
        String other = null
        def git = new ActsAfterGitCall(runner, matches, {
            other = otherWriterLands(cloneDir, TASK)
        })
        Files.writeString(worktree().resolve('left.txt'), 'half-done work')

        when:
        snapshot(git)

        then: 'it fails at the step that holds both refs to the reading'
        def failure = thrown(GitPersistFailedException)
        failure.message.contains('closing ref transaction')
        git.hasActed()

        and: 'nothing of it landed: both refs name the commit of the other writer'
        gitOutput(cloneDir, 'rev-parse', TIP_REF) == other
        registeredId(cloneDir, TASK) == other

        where:
        step | matches
        'the reading' | PairReading.of(TASK)
        'the restore' | { List<String> argv ->
            argv.first() == 'restore'
        }
        'the staging' | { List<String> argv ->
            argv == ['add', '-A']
        }
    }

    // The register names a commit the clone lost, so git refuses the read and names the ref in its words.
    def "UX2: a snapshot whose register cannot be read keeps its own failure and says why in git's words"() {
        given:
        def tip = gitOutput(cloneDir, 'rev-parse', TIP_REF)
        loseCommitOf(cloneDir, REGISTER)
        Files.writeString(worktree().resolve('left.txt'), 'half-done work')

        when:
        snapshot(runner)

        then: 'the message carries the command, its exit and its words; the refusal is the cause'
        def failure = thrown(GitPersistFailedException)
        failure.message.contains('(git show-ref ' + TIP_REF + ')')
        failure.message.contains('git show-ref exited 128')
        failure.message.contains('bad ref ' + REGISTER)
        failure.cause instanceof BranchTipUnavailableException

        and: 'nothing landed, and the working tree is as the round left it'
        gitOutput(cloneDir, 'rev-parse', TIP_REF) == tip
        gitOutput(worktree(), 'status', '--porcelain') == '?? left.txt'
    }

    private void snapshot(GitRunner git) {
        def opened = RoundToken.of(gitOutput(worktree(), 'rev-parse', 'HEAD'))
        new WorktreeSnapshot(git, worktree(), TASK, ClaimEpochSource.NONE)
                .commit(new SnapshotOrder(new AttemptKey(TASK, 'implement', 1), opened, 'gnomish: snapshot implement#1', []))
    }
}
