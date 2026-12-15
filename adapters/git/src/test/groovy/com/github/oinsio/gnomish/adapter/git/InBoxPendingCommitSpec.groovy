package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.git.TaskIdSanitizer
import com.github.oinsio.gnomish.app.port.agent.RoundClose
import com.github.oinsio.gnomish.app.port.git.CurrentRound
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.PendingPollRecord
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.fake.RoundStates
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.pendingkey.PendingKey
import com.github.oinsio.gnomish.sandbox.ExecCommand
import com.github.oinsio.gnomish.sandbox.ExecHandle
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR2, FR20 of migrate-verify-to-executor-contract (design D21); FR8 of
 * harden-verification-integrity (design D19): a check's pending commit of a sandboxed round, built
 * from objects in the factory clone by the host's implementation ({@link HostPendingCommit}) — on the
 * round's last registered commit, carrying only {@code state.json}, landed with its register, and
 * with no write into any box. A round's own pending commit, made in its running box, is
 * {@code InBoxPendingRoundCommitSpec}'s.
 */
class InBoxPendingCommitSpec extends Specification implements InBoxPendingRound {

    @TempDir
    Path tempDir

    def setup() {
        setupPendingRound()
    }

    // Scenario: git/git-task-persistence / A pending commit sits on the round's last registered commit
    // Scenario: git/git-task-persistence / A check's pending commit is built outside the box
    // Scenario: git/git-task-persistence / No written document carries a read position
    def "FR20: the round's first pending commit sits on the snapshot, carries only state.json, and is admitted with its register"() {
        given: 'a round box that fails any write into it (design D19 of harden-verification-integrity)'
        def boxHead = gitOutput(box.workingCopy, 'rev-parse', 'HEAD')
        def untouchable = new LocalBoxEnvironment(cloneDir, Files.createDirectories(tempDir.resolve('untouchable'))) {
                    @Override
                    void putFile(String path, byte[] content) {
                        throw new AssertionError('putFile into the box: ' + path)
                    }

                    @Override
                    ExecHandle exec(ExecCommand command) {
                        throw new AssertionError('exec in the box: ' + command)
                    }

                    @Override
                    void harvest() {
                        throw new AssertionError('harvest from the box')
                    }
                }

        when:
        persistence(untouchable).persistPending(TASK, pendingState('run-1'))

        then:
        def pending = tip()
        registered() == pending
        parentsOf(pending) == snapshot
        changedIn(pending) == [STATE]
        gitOutput(cloneDir, 'log', '-1', '--format=%s', pending) == "gnomish: pending implement#1 ${rounds.opened().commit()}"
        gitOutput(cloneDir, 'show', pending + ':' + STATE).contains('run-1')
        rounds.closed().registered() == pending

        and: 'the registered commit\'s state.json carried a read position; the pending commit\'s carries none (FR10)'
        gitOutput(cloneDir, 'show', snapshot + ':' + STATE).contains('egressCursor')
        !gitOutput(cloneDir, 'show', pending + ':' + STATE).contains('egressCursor')
        rounds.closed().attemptCommit() == snapshot

        and: 'built from objects in the factory clone: the round box was not written, its HEAD is where it was'
        gitOutput(box.workingCopy, 'rev-parse', 'HEAD') == boxHead
        Files.readString(box.workingCopy.resolve(STATE)) == SEED_STATE
    }

    // Scenario: git/git-task-persistence / A second pending check stacks on the first pending commit
    def "FR20: a second pending check's commit stacks on the first"() {
        given:
        persistence().persistPending(TASK, pendingState('run-1'))
        def first = tip()

        when:
        persistence().persistPending(TASK, pendingState('run-1', 'run-2'))

        then:
        def second = tip()
        registered() == second
        parentsOf(second) == first
        changedIn(second) == [STATE]
        def state = gitOutput(cloneDir, 'show', second + ':' + STATE)
        state.contains('run-1') && state.contains('run-2')
    }

    // Scenario: git/git-task-persistence / A key rotation stacks a pending commit
    def "FR10: a rotated key's pending commit stacks on the previous one, admitted with its register"() {
        given:
        persistence().persistPending(TASK, pendingState('run-1'))
        def previous = tip()

        when:
        persistence().persistPending(TASK, pendingState('run-2'))

        then:
        def rotated = tip()
        registered() == rotated
        parentsOf(rotated) == previous
        changedIn(rotated) == [STATE]
        def state = gitOutput(cloneDir, 'show', rotated + ':' + STATE)
        state.contains('run-2') && !state.contains('run-1')
        rounds.closed().registered() == rotated
        gitOutput(box.workingCopy, 'rev-parse', 'HEAD') == snapshot
    }

    // Scenario: git/git-task-persistence / A pending commit is built from the registered commit alone
    def "FR20: a path a check staged in the box's own index does not enter the pending commit"() {
        given:
        new File(box.workingCopy.toFile(), 'check-report.txt').text = 'staged by the check'
        runner.run(box.workingCopy, 'add', 'check-report.txt')

        when:
        persistence().persistPending(TASK, pendingState('run-1'))

        then:
        def pending = tip()
        parentsOf(pending) == snapshot
        changedIn(pending) == [STATE]
        runner.run(cloneDir, 'cat-file', '-e', pending + ':check-report.txt').exitCode() != 0
    }

    // D21, "A round with no registered snapshot writes no pending commit"
    def "FR20: a cell with no snapshot refuses the pending write before anything is written"() {
        given:
        rounds.open(rounds.opened())
        def boxHead = gitOutput(box.workingCopy, 'rev-parse', 'HEAD')

        when:
        persistence().persistPending(TASK, pendingState('run-1'))

        then:
        thrown(GitPersistFailedException)
        gitOutput(box.workingCopy, 'rev-parse', 'HEAD') == boxHead
        registered() == snapshot
    }
}
