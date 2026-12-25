package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.git.TaskIdSanitizer
import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException
import com.github.oinsio.gnomish.app.port.git.GitSalvageFailedException
import com.github.oinsio.gnomish.subprocess.Termination
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR17, NFR-R6 of harden-verification-integrity (design D21): the decisions of {@link SalvageImport}
 * and {@link SalvageMerge} over answers git gives rarely or never in a healthy clone — a read that
 * fails, a merge whose result would change a factory-owned path, a branch some other writer moves on
 * every pass — scripted through the one fake of the runner, so each refusal is pinned to its cause.
 */
class SalvageImportDecisionSpec extends Specification implements BareGitRepoFixture {

    static final String TASK = 'DEC-1'
    static final String H = 'a' * 40
    static final String T = 'b' * 40
    static final String B = 'c' * 40
    static final String TREE = 'd' * 40
    static final String EMPTY = 'e' * 40
    /** The one command that reads the branch and its register (design D1 of fix-torn-pair-read). */
    static final List<String> PAIR_READ = [
        'show-ref',
        TaskBranchRefs.head(TASK),
        FactoryRegisterRefs.of(TASK).name()
    ]

    @TempDir
    Path tempDir

    /** A healthy import up to its landing; {@code overrides} answer first, in the order given. */
    private static ScriptedGit git(Map<List<String>, GitCommandResult> overrides = [:]) {
        def git = new ScriptedGit()
        overrides.each { prefix, result -> git.answer(prefix, result) }
        git.holds(FactoryRegisterRefs.quarantine(TASK).name(), H)
                .answer(PAIR_READ, 0, "${T} ${PAIR_READ[2]}\n${T} ${PAIR_READ[1]}\n")
                .answer(['merge-base', '--is-ancestor'], 1)
                .answer(['merge-base'], 0, B + '\n')
                .answer(['log'], 0)
                .answer(['hash-object'], 0, EMPTY + '\n')
                .answer([
                    '--attr-source=' + EMPTY,
                    'merge-tree'
                ], 0, TREE + '\n')
                .answer(['diff-tree'], 0)
    }

    private SalvageOutcome importWith(ScriptedGit git) {
        SalvageImports.over(tempDir, git).importHarvested(TASK)
    }

    def "FR17: #what refuses the salvage, naming the step"() {
        when:
        importWith(git([(prefix): GitCommandResult.of(128, '', 'fatal: broken')]))

        then:
        def failure = thrown(GitSalvageFailedException)
        failure.message.contains(step)

        where:
        what | prefix | step
        'a branch read that fails' | PAIR_READ | 'refs/heads/' + TaskIdSanitizer.branchName(TASK)
        'a trailer read that fails' | [
            'log',
            '--no-color',
            '--format=%s*'
        ] | 'salvage trailer read'
        'a merge base that fails' | ['merge-base', H] | 'merge base'
        'a path listing that fails' | [
            'log',
            '--no-color',
            '--no-renames'
        ] | 'salvage range'
        'an empty-tree read that fails' | ['hash-object'] | 'salvage merge'
        'a merge that fails' | ['--attr-source=*'] | 'salvage merge'
        'an owned-path check that fails' | ['diff-tree'] | 'salvage owned-path check'
    }

    // Design D7 of fix-torn-pair-read: a pair git refused to read is a failed step of the salvage.
    def "FR8, FR17: a pair git refused to read refuses the salvage in git's words, with the refusal as its cause"() {
        given:
        def git = git([(PAIR_READ): GitCommandResult.of(128, '', 'fatal: broken')])

        when:
        importWith(git)

        then:
        def failure = thrown(GitSalvageFailedException)
        failure.message.contains('(git show-ref ' + PAIR_READ[1] + ')')
        failure.message.contains('git show-ref exited 128')
        failure.message.contains('fatal: broken')
        (failure.cause as BranchTipUnavailableException).cutOff().empty
    }

    // Design D7 of fix-torn-pair-read: a cut-off read established nothing, on a later pass as on the first.
    def "NFR-R2: a pair whose reading was cut off on pass #pass leaves with the bare refusal and is not read again"() {
        given: 'a clone whose branch is not the tip the import read, so a pass that lands loses its compare-and-swap'
        def clone = initWorkingRepo(tempDir, 'clone')
        commit(clone, 'seed.txt', 'seed')
        gitOutput(clone, 'branch', TaskIdSanitizer.branchName(TASK))
        def scripted = git()
        def reads = 0
        def pairRead = PairReading.of(TASK)
        def cutOff = new OneStepAnswers(scripted, { List<String> argv ->
            pairRead.call(argv) && ++reads == pass
        }, GitCommandResult.of(0, '', '', Termination.INTERRUPTED))

        when:
        SalvageImports.over(clone, cutOff).importHarvested(TASK)

        then:
        def refusal = thrown(BranchTipUnavailableException)
        refusal.cutOff().get() == 'INTERRUPTED'
        reads == pass
        scripted.calls(['--attr-source=*']).size() == pass - 1

        where:
        pass << [1, 2]
    }

    // FR12 of fix-torn-pair-read: the refusal names the git command that ran.
    def "FR17: a merge base that is not one full object id refuses the salvage, naming the git command that ran"() {
        given:
        def git = git([(['merge-base', H]): GitCommandResult.of(0, 'c' * 7 + '\n', '')])

        when:
        importWith(git)

        then:
        def failure = thrown(BranchTipUnavailableException)
        failure.message.contains('could not read merge base: git merge-base exited 0')

        and: 'nothing is judged or merged on the strength of it'
        git.calls(['--attr-source=*']).isEmpty()
    }

    def "FR17: a merge whose result would change a factory-owned path is a boundary violation"() {
        when:
        importWith(git([(['diff-tree']): GitCommandResult.of(1, '', '')]))

        then:
        thrown(RoundBoundaryViolationException)
    }

    def "FR17: the owned paths are compared between the tip and the merged tree, under the ownership pathspec"() {
        given: 'a tip that does not resolve in the clone the commit is built in, so the landing stops at its check'
        def git = git()

        when:
        importWith(git)

        then:
        thrown(GitSalvageFailedException)
        git.calls(['diff-tree'])*.command().every {
            it == [
                'diff-tree',
                '--quiet',
                '-r',
                T,
                TREE,
                '--'
            ] + FactoryOwnedPaths.pathspec()
        }
    }

    def "FR17: a commit above the base #what"() {
        given:
        def git = git([([
                'log',
                '--no-color',
                '--format=%s*'
            ]): GitCommandResult.of(0, lines.join('\n') + '\n', '')])

        when:
        def outcome = null
        try {
            outcome = importWith(git)
        } catch (GitSalvageFailedException landing) {
            assert landing.message.contains('salvage landing')
        }

        then: 'an owed HEAD goes on to the merge; a named one stops before it'
        (outcome == SalvageOutcome.OWED_NOTHING) == owed
        git.calls(['--attr-source=*']).size() == (owed ? 0 : 1)

        where:
        what | lines | owed
        'that is the gnome\'s, naming the HEAD, owes it still' | ['gnome work\u001f' + H] | false
        'that is a salvage of another HEAD owes it still' | [
            ServiceCommitMessages.salvage() + '\u001f' + T
        ] | false
        'that is a salvage naming nothing owes it still' | [
            ServiceCommitMessages.salvage() + '\u001f'
        ] | false
        'that is a salvage naming the HEAD settles it' | [
            'gnome\u001f',
            ServiceCommitMessages.salvage() + '\u001f' + H
        ] | true
        'that is a salvage naming the HEAD among others settles it' | [
            ServiceCommitMessages.salvage() + '\u001f' + T + '\u001f' + H
        ] | true
    }

    def "NFR-R6: a branch another writer moves on every pass fails the landing after three passes"() {
        given: 'a clone whose branch is not the tip the import read, so every compare-and-swap is lost'
        def clone = initWorkingRepo(tempDir, 'clone')
        commit(clone, 'seed.txt', 'seed')
        gitOutput(clone, 'branch', TaskIdSanitizer.branchName(TASK))
        def git = git()

        when:
        SalvageImports.over(clone, git).importHarvested(TASK)

        then:
        def failure = thrown(GitSalvageFailedException)
        failure.message.contains('salvage landing')
        git.calls(['--attr-source=*']).size() == 3
    }

    def "FR17: the merge answers #what"() {
        given:
        def git = new ScriptedGit()
                .answer(['hash-object'], 0, EMPTY + '\n')
                .answer([
                    '--attr-source=' + EMPTY,
                    'merge-tree',
                    '--write-tree',
                    '--name-only',
                    '--no-messages',
                    '--merge-base=' + B,
                    T,
                    H
                ], answer)

        expect:
        verdict(new SalvageMerge(git, tempDir).merge(B, T, H)) == expected

        where:
        what | answer | expected
        'the merged tree' | GitCommandResult.of(0, TREE + '\n', '') | 'merged ' + TREE
        'the conflicted paths, once each' | GitCommandResult.of(1, TREE + '\na.txt\na.txt\nb.txt\n', '') | 'conflicted a.txt, b.txt'
        'a failure for any other exit' | GitCommandResult.of(2, '', 'bad') | 'failed'
        'a failure for a merge that did not exit' | GitCommandResult.of(0, TREE + '\n', '', Termination.INTERRUPTED) | 'failed'
    }

    private static String verdict(SalvageMerge.Result result) {
        switch (result) {
            case SalvageMerge.Result.Merged: return 'merged ' + (result as SalvageMerge.Result.Merged).tree()
            case SalvageMerge.Result.Conflicted: return 'conflicted ' + (result as SalvageMerge.Result.Conflicted).paths().forLog()
            default: return 'failed'
        }
    }
}
