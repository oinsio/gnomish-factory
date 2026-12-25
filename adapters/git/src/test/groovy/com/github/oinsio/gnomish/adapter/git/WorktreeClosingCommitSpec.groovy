package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.adapter.git.FactoryRegisterRead.RegisterReading
import com.github.oinsio.gnomish.domain.branch.TipRelation
import com.github.oinsio.gnomish.subprocess.Termination
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR13 of tighten-spec-contract (design D13, amended 2026-10-13): a host closing commit is made as an
 * object — {@code write-tree}, {@code commit-tree} — on the task branch's tip, then landed with its
 * register in one ref transaction. Over the runner's port: every step that fails is named and lands
 * nothing, an index equal to the branch's tree is "nothing to commit", and the transaction holds the
 * branch to the tip the commit was built on.
 *
 * <p>FR8 of fix-torn-pair-read (design D7): the pair is read by the caller. The scripted git here has
 * no answer for a reading of the pair, so a closing commit that took one of its own would fail every
 * feature; the race itself runs on a real repository.
 */
class WorktreeClosingCommitSpec extends Specification implements PlumbingCommitFixture, RegisteredBranchFixture {

    static final Path WORKTREE = Path.of('/wt')
    static final String TIP = 'a' * 40
    static final String TIP_TREE = 'b' * 40
    static final String TREE = 'c' * 40
    static final String COMMIT = 'd' * 40
    static final RegisterReading READING = RegisterReading.recorded(TIP)

    @TempDir
    Path tempDir

    private static ScriptedGit git(@DelegatesTo(ScriptedGit) Closure rows = {}) {
        def git = new ScriptedGit()
        git.with(rows)
        git.answer(['rev-parse', TIP + '^{tree}'], 0, "${TIP_TREE}\n")
        .answer(['write-tree'], 0, TREE + '\n')
        .answer(['commit-tree'], 0, COMMIT + '\n')
        .answer(['update-ref', '--stdin'], 0)
    }

    def "FR13: the commit is built on the branch tip and lands with its register in one transaction"() {
        given:
        def git = git()

        when:
        def outcome = new WorktreeClosingCommit(git).commit(WORKTREE, 'T-1', 'gnomish: round build#0', READING, JudgedRange.hostUndefended(READING))

        then:
        outcome == new WorktreeClosingCommit.Outcome.Landed(COMMIT)
        git.calls(['commit-tree'])*.argv == [
            [
                'commit-tree',
                TREE,
                '-p',
                TIP,
                '-m',
                'gnomish: round build#0'
            ]
        ]
        git.calls(['update-ref'])*.argv == [
            [
                'update-ref',
                '--stdin',
                'start',
                "update refs/heads/gnomish/T-1 ${COMMIT} ${TIP}".toString(),
                "update refs/gnomish-factory/T-1 ${COMMIT} ${TIP}".toString(),
                'prepare',
                'commit'
            ]
        ]
    }

    def "FR13: an index equal to the branch's tree is nothing to commit, and nothing is written"() {
        given:
        def git = git { answer(['write-tree'], 0, TIP_TREE + '\n') }

        when:
        def outcome = new WorktreeClosingCommit(git).commit(WORKTREE, 'T-1', 'm', READING, JudgedRange.hostUndefended(READING))

        then:
        outcome instanceof WorktreeClosingCommit.Outcome.Failed
        (outcome as WorktreeClosingCommit.Outcome.Failed).evidence().forLog().contains('nothing to commit')
        git.calls(['commit-tree']).isEmpty()
        git.calls(['update-ref']).isEmpty()
    }

    def "FR13: a failed #step is named, carries its account, and lands nothing"() {
        given:
        def git = git(rows)

        when:
        def outcome = new WorktreeClosingCommit(git).commit(WORKTREE, 'T-1', 'm', READING, JudgedRange.hostUndefended(READING))

        then:
        outcome instanceof WorktreeClosingCommit.Outcome.Failed
        (outcome as WorktreeClosingCommit.Outcome.Failed).step() == named
        (outcome as WorktreeClosingCommit.Outcome.Failed).evidence().forLog().contains(step == 'interrupted transaction' ? 'interrupted' : 'boom')
        git.calls(['update-ref']).size() == transactions

        where:
        step | named | transactions | rows
        'tree read' | 'git rev-parse ' + TIP + '^{tree}' | 0 | {
            answer(['rev-parse', TIP + '^{tree}'], 128, '', 'fatal: boom\n')
        }
        'index write' | 'git write-tree' | 0 | {
            answer(['write-tree'], 128, '', 'fatal: boom\n')
        }
        'commit write' | 'git commit-tree' | 0 | {
            answer(['commit-tree'], 128, '', 'fatal: boom\n')
        }
        'transaction' | 'closing ref transaction' | 1 | {
            answer(['update-ref', '--stdin'], 1, '', 'fatal: boom\n')
        }
        'interrupted transaction' | 'closing ref transaction' | 1 | {
            answer(['update-ref', '--stdin'], GitCommandResult.of(0, '', 'boom', Termination.INTERRUPTED))
        }
    }

    // FR8, D7 of fix-torn-pair-read: the commit was prepared for the pair the caller read, so a commit
    //     another writer lands after that reading must fail this one, not become its parent.
    def "FR8: a pair that moved after the caller's reading fails the #form at the closing ref transaction and moves neither ref"() {
        given: 'a task worktree with staged work, and the pair as its writer read it'
        def runner = new GitProcessRunner()
        def repo = initTaskWorkingRepo(tempDir, 'T-1')
        registerTip(repo, 'T-1')
        def reading = new FactoryRegisterRead(runner).at(repo, 'T-1', TaskBranchRefs.head('T-1'))
        new File(repo.toFile(), 'work.txt').text = 'work'
        gitOutput(repo, 'add', '-A')

        and: 'another writer lands a commit with its register'
        def other = plumbCommit(repo, reading.tip(), 'other writer')
        assert new FactoryRegister(runner)
        .close(repo, 'T-1', other, reading, JudgedRange.hostUndefended(reading)).succeeded()

        when:
        def outcome = write.call(new WorktreeClosingCommit(runner), repo, reading)

        then:
        outcome instanceof WorktreeClosingCommit.Outcome.Failed
        (outcome as WorktreeClosingCommit.Outcome.Failed).step() == 'closing ref transaction'

        and: 'both refs name the commit of the other writer'
        currentHead(repo) == other
        registeredId(repo, 'T-1') == other

        where:
        form | write
        'commit' | { WorktreeClosingCommit c, Path wt, RegisterReading r ->
            c.commit(wt, 'T-1', 'm', r, JudgedRange.hostUndefended(r))
        }
        'commit that may be empty' | { WorktreeClosingCommit c, Path wt, RegisterReading r ->
            c.commitAllowingEmpty(wt, 'T-1', 'm', r, JudgedRange.hostUndefended(r))
        }
    }

    def "FR19: a pair that takes no closing commit is named at the transaction and lands nothing"() {
        given: 'a register that is no ancestor of the tip'
        def git = git()
        def diverged = new RegisterReading(TIP, Optional.of(new RegisteredCommit(COMMIT)), new TipRelation.Diverged(COMMIT, TIP))

        when:
        def outcome = new WorktreeClosingCommit(git).commit(WORKTREE, 'T-1', 'm', diverged, JudgedRange.hostUndefended(diverged))

        then:
        outcome instanceof WorktreeClosingCommit.Outcome.Failed
        (outcome as WorktreeClosingCommit.Outcome.Failed).step() == 'closing ref transaction'
        (outcome as WorktreeClosingCommit.Outcome.Failed).evidence().forLog().contains('Diverged')
        git.calls(['update-ref']).isEmpty()
    }

    // Scenario: lifecycle/subprocess-supervision / A value reader asserts its frame
    def "FR17: a #step that exits zero without printing full object ids is named and lands nothing"() {
        given:
        def git = git(rows)

        when:
        def outcome = new WorktreeClosingCommit(git).commit(WORKTREE, 'T-1', 'm', READING, JudgedRange.hostUndefended(READING))

        then: 'the malformed answer is a named failure, never a parent, a tree or a commit'
        outcome instanceof WorktreeClosingCommit.Outcome.Failed
        (outcome as WorktreeClosingCommit.Outcome.Failed).step() == named
        (outcome as WorktreeClosingCommit.Outcome.Failed).evidence().forLog().contains('without printing')
        git.calls(['update-ref']).isEmpty()

        where:
        step | named | rows
        'tree read, bad tree' | 'git rev-parse ' + TIP + '^{tree}' | {
            answer(['rev-parse', TIP + '^{tree}'], 0, "${TIP_TREE}x\n")
        }
        'index write' | 'git write-tree' | {
            answer(['write-tree'], 0, TREE + 'c\n')
        }
        'commit write' | 'git commit-tree' | {
            answer(['commit-tree'], 0, 'not-an-id\n')
        }
    }
}
