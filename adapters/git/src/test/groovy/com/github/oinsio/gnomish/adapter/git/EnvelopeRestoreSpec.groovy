package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException
import com.github.oinsio.gnomish.subprocess.Termination
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR13, NFR-S2 of tighten-spec-contract (design D18): the host restore of the factory-owned paths
 * from the registered commit, and the round close's working-tree half of the boundary, over the
 * runner's port — each git step that fails is reported, never staged over.
 */
class EnvelopeRestoreSpec extends Specification implements BareGitRepoFixture, RegisteredBranchFixture {

    static final Path WORKTREE = Path.of('/wt')
    static final RegisteredCommit REGISTERED = new RegisteredCommit('a' * 40)

    /** The writer's own failure, as each caller of the restore states one. */
    static final WriteReading.Refusal REFUSED = { String step, BranchTipUnavailableException unread ->
        new IllegalStateException(step, unread)
    }

    @TempDir
    Path tempDir

    private static ScriptedGit git(@DelegatesTo(ScriptedGit) Closure rows = {}) {
        def git = new ScriptedGit()
        git.with(rows)
        git.answer(['ls-tree'], 0, "040000 tree ${'b' * 40}\t.gnomish-task\n")
        .answer(['restore'], 0)
        .answer(['clean'], 0)
        .answer(['status'], 0, '')
    }

    def "FR13: the owned paths are restored from the register, then the untracked rest is cleaned"() {
        given:
        def git = git()

        when:
        def failure = new EnvelopeRestore(git, WORKTREE).restore(REGISTERED, REFUSED)

        then:
        failure.isEmpty()
        git.calls(['restore'])*.argv == [
            [
                'restore',
                '--source=' + REGISTERED.id(),
                '--staged',
                '--worktree',
                '--',
                '.gnomish-task',
                ':(exclude).gnomish-task/decisions'
            ]
        ]
        git.calls(['clean'])*.argv == [
            [
                'clean',
                '-fdxq',
                '--',
                '.gnomish-task',
                ':(exclude).gnomish-task/decisions'
            ]
        ]
    }

    def "FR13: a register that carries no state directory has nothing of the factory's to restore"() {
        given:
        def git = git { answer(['ls-tree'], 0, '') }

        expect:
        new EnvelopeRestore(git, WORKTREE).restore(REGISTERED, REFUSED).isEmpty()
        git.calls(['restore']).isEmpty()
    }

    def "FR8: a tree git could not list is refused with git's words, and nothing is restored"() {
        given:
        def git = git {
            answer(['ls-tree'], exit, printed, 'fatal: not a tree object\n')
        }

        when:
        new EnvelopeRestore(git, WORKTREE).restore(REGISTERED, REFUSED)

        then:
        def failure = thrown(IllegalStateException)
        failure.message == 'git ls-tree ' + REGISTERED.id()
        def refusal = failure.cause as BranchTipUnavailableException
        refusal.message.contains(REGISTERED.id())
        refusal.message.contains("git ls-tree exited ${exit}")
        refusal.message.contains('fatal: not a tree object')
        git.calls(['restore']).isEmpty()
        git.calls(['clean']).isEmpty()

        where:
        exit | printed
        128 | ''
        1 | "040000 tree ${'b' * 40}\t.gnomish-task\n"
    }

    // FR8 of fix-torn-pair-read (design D7): "no envelope" and "could not look" were one answer, so the
    //     restore was skipped and the caller staged whatever the gnome had left in the working tree.
    def "FR8: a registered commit whose tree the clone does not hold refuses the restore"() {
        given: 'an envelope at the register, edited in the working tree'
        Path repo = initTaskWorkingRepo(tempDir, 'T-1')
        Path taskJson = Files.createDirectories(repo.resolve('.gnomish-task')).resolve('task.json')
        Files.writeString(taskJson, 'registered')
        commitAll(repo, 'envelope')
        registerTip(repo, 'T-1')
        Files.writeString(taskJson, 'edited by the gnome')

        and: 'the tree of the registered commit is gone from the clone'
        String tree = gitOutput(repo, 'rev-parse', 'HEAD^{tree}')
        Files.delete(repo.resolve('.git/objects').resolve(tree.take(2)).resolve(tree.drop(2)))

        when:
        new EnvelopeRestore(new GitProcessRunner(), repo).restore(new RegisteredCommit(registeredId(repo, 'T-1')), REFUSED)

        then:
        def failure = thrown(IllegalStateException)
        failure.cause instanceof BranchTipUnavailableException
        Files.readString(taskJson) == 'edited by the gnome'
    }

    def "FR13: a failed #step is reported, not swallowed"() {
        given:
        def git = git(rows)

        when:
        def failure = new EnvelopeRestore(git, WORKTREE).restore(REGISTERED, REFUSED)

        then:
        failure.present
        failure.get().forLog().contains(named)

        where:
        step | named | rows
        'restore' | 'restore of the factory-owned paths' | {
            answer(['restore'], 1, '', 'fatal: no\n')
        }
        'clean' | 'clean of the factory-owned paths' | {
            answer(['clean'], 1, '', 'fatal: no\n')
        }
    }

    def "FR13: the working-tree half of the boundary has three outcomes — #outcome"() {
        given:
        def git = new ScriptedGit().answer(['status'], answer)

        expect:
        new EnvelopeRestore(git, WORKTREE).uncommittedEdits(PathPermit.none()).class == expected

        where:
        outcome | answer || expected
        'clean' | GitCommandResult.of(0, '', '') || RangeVerdict.Clean
        'an edit' | GitCommandResult.of(0, ' M .gnomish-task/task.json\0', '') || RangeVerdict.Violated
        'a failed status' | GitCommandResult.of(128, '', 'fatal: no') || RangeVerdict.CannotVerify
        'a status cut short' | GitCommandResult.of(0, '', '', Termination.INTERRUPTED) || RangeVerdict.CannotVerify
    }

    // FR5 of add-signal-transitions (design D22): the round's own answer file is the one path permitted
    def "FR5: the working-tree half permits exactly the path it is given — #shape"() {
        given:
        def git = new ScriptedGit().answer(['status'], 0, entries.collect {
            it + '\0'
        }.join(''))

        when:
        def verdict = new EnvelopeRestore(git, WORKTREE).uncommittedEdits(PathPermit.only('.gnomish-task/decisions/own.json'))

        then:
        verdict instanceof RangeVerdict.Clean == refused.isEmpty()
        refused.isEmpty() || (verdict as RangeVerdict.Violated).reason().forLog() ==
                '.gnomish-task/ was modified by the gnome in the working tree: ' + refused.join(', ')

        where:
        shape | entries || refused
        'untracked' | [
            '?? .gnomish-task/decisions/own.json'
        ] || []
        'staged' | [
            'A  .gnomish-task/decisions/own.json'
        ] || []
        'the name of another round\'s file' | [
            '?? .gnomish-task/decisions/other.json'
        ] || [
            '.gnomish-task/decisions/other.json'
        ]
        'ignored' | [
            '!! .gnomish-task/decisions/own.json',
            '!! .gnomish-task/planted.txt'
        ] || [
            '.gnomish-task/planted.txt'
        ]
        'beside two edits' | [
            ' M .gnomish-task/state.json',
            '?? .gnomish-task/decisions/own.json',
            '?? .gnomish-task/x y.txt'
        ] || [
            '.gnomish-task/state.json',
            '.gnomish-task/x y.txt'
        ]
        'a file under a directory of that name' | [
            '?? .gnomish-task/decisions/own.json/x'
        ] || [
            '.gnomish-task/decisions/own.json/x'
        ]
    }
}
