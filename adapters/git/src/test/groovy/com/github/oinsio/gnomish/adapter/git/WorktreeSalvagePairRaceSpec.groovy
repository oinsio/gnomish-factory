package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException
import com.github.oinsio.gnomish.app.port.git.GitSalvageFailedException
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR8, UX2 of fix-torn-pair-read (design D7): a host salvage stands on the one reading of the pair it begins
 * with. Another writer moves the pair at a chosen git call of it, on a real repository.
 */
class WorktreeSalvagePairRaceSpec extends Specification
implements RegisteredRoundFixture, PairMoveFixture, PlumbingCommitFixture {

    private static final String REGISTER = 'refs/gnomish-factory/PROJ-1'

    @TempDir
    Path tempDir

    def setup() {
        setupRegisteredRound()
    }

    // Scenario: git/git-task-persistence / A commit landing during a host salvage fails that salvage
    def "FR8: a commit that lands after #step fails the salvage and stays the tip"() {
        given:
        String other = null
        def git = new ActsAfterGitCall(runner, matches, {
            other = otherWriterLands(cloneDir, TASK)
        })
        Files.writeString(worktree().resolve('left.txt'), 'half-done work')

        when:
        salvage(git)

        then: 'it fails at the step that holds both refs to the reading'
        def failure = thrown(GitSalvageFailedException)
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
    def "UX2: a salvage whose register cannot be read keeps its own failure and says why in git's words"() {
        given:
        def tip = gitOutput(cloneDir, 'rev-parse', TIP_REF)
        loseCommitOf(cloneDir, REGISTER)
        Files.writeString(worktree().resolve('left.txt'), 'half-done work')

        when:
        salvage(runner)

        then: 'the message carries the command, its exit and its words; the refusal is the cause'
        def failure = thrown(GitSalvageFailedException)
        failure.message.contains('(git show-ref ' + TIP_REF + ')')
        failure.message.contains('git show-ref exited 128')
        failure.message.contains('bad ref ' + REGISTER)
        failure.cause instanceof BranchTipUnavailableException

        and: 'nothing landed, and the working tree is as the round left it'
        gitOutput(cloneDir, 'rev-parse', TIP_REF) == tip
        gitOutput(worktree(), 'status', '--porcelain') == '?? left.txt'
    }

    // The question comes after the restore, and the restore stands on the reading, so the reading cannot
    //     wait for the answer: an envelope the gnome committed shows as a leftover only once restored.
    def "FR8: a clean worktree whose gnome committed an envelope edit is salvaged with the register's envelope"() {
        given:
        def registered = registeredId(cloneDir, TASK)
        gnomeRewrites('state.json') { it.forged = true }
        assert gitOutput(worktree(), 'status', '--porcelain').blank

        when:
        salvage(runner)

        then:
        subjectOf(cloneDir, TIP_REF) == ServiceCommitMessages.salvage()
        gitOutput(cloneDir, 'show', TIP_REF + ':.gnomish-task/state.json') == gitOutput(cloneDir, 'show', registered + ':.gnomish-task/state.json')
    }

    def "FR8: a salvage with no leftovers reads the pair by one git process and writes nothing"() {
        given:
        def calls = []
        def git = new ActsAfterGitCall(runner, { List<String> argv ->
            calls << argv.first(); false
        }, {})
        def tip = gitOutput(cloneDir, 'rev-parse', TIP_REF)

        when:
        salvage(git)

        then:
        calls == [
            'show-ref',
            'ls-tree',
            'restore',
            'clean',
            // the whole working copy, then what an ignore rule hides under the state directory
            'status',
            'status'
        ]
        gitOutput(cloneDir, 'rev-parse', TIP_REF) == tip
        registeredId(cloneDir, TASK) == tip
    }

    private void salvage(GitRunner git) {
        new WorktreeSalvage(git, worktree(), ClaimEpochSource.NONE).salvage(TASK)
    }
}
