package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.git.TaskIdSanitizer
import com.github.oinsio.gnomish.app.port.git.GitSalvageFailedException
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR18 of harden-verification-integrity (design D22 rules 2 and 3, D26): the salvage is a closing
 * commit over whatever range stands above the register. It reads the tip and the register as one
 * pair, lands only on a tip at or above its register, and judges the whole range above the register
 * as a gnome range before its commit moves the register over it. On a real factory clone, with a box
 * holding leftovers.
 */
class SalvageRangeSpec extends Specification implements BareGitRepoFixture {

    static final String TASK = 'RNG-1'
    static final String BRANCH = TaskIdSanitizer.branchName(TASK)
    static final String HEAD = 'refs/heads/' + BRANCH
    static final String REGISTER = 'refs/gnomish-factory/' + TASK

    @TempDir
    Path tempDir

    Path cloneDir

    /** A registered branch carrying a state file, and a box on it with leftovers. */
    private LocalBoxEnvironment boxWithLeftovers() {
        cloneDir = initWorkingRepo(tempDir, 'factory-clone')
        Files.createDirectories(cloneDir.resolve('.gnomish-task'))
        Files.writeString(cloneDir.resolve('.gnomish-task/state.json'), '{"round":0}')
        commitAll(cloneDir)
        gitOutput(cloneDir, 'branch', BRANCH)
        gitOutput(cloneDir, 'update-ref', REGISTER, HEAD)
        def box = new LocalBoxEnvironment(cloneDir, Files.createDirectories(tempDir.resolve('box')))
        box.materialize(BRANCH, null)
        new File(box.workingCopy.toFile(), 'work.txt').text = 'left behind'
        box
    }

    /** A commit on the task branch above the register, moved by no factory writer. */
    private String commitAbove(String path, String subject) {
        def git = new GitProcessRunner()
        Path work = tempDir.resolve('foreign-' + System.nanoTime())
        assert git.run(cloneDir, 'worktree', 'add', '--detach', work.toString(), HEAD).exitCode() == 0
        Files.createDirectories(work.resolve(path).parent)
        Files.writeString(work.resolve(path), 'foreign')
        assert git.run(work, 'add', '-A').exitCode() == 0
        assert git.run(work, '-c', 'user.email=a@b.c', '-c', 'user.name=a', 'commit', '-q', '-m', subject).exitCode() == 0
        def foreign = gitOutput(work, 'rev-parse', 'HEAD')
        assert git.run(cloneDir, 'worktree', 'remove', '--force', work.toString()).exitCode() == 0
        gitOutput(cloneDir, 'update-ref', HEAD, foreign)
        foreign
    }

    private SalvageOutcome salvage(LocalBoxEnvironment box) {
        new EnvironmentSalvage(box, ClaimEpochSource.NONE, SalvageImports.over(cloneDir)).salvageHarvested(TASK)
    }

    // Scenario: git/git-task-persistence / The range above the register is judged before the register moves over it
    def "FR18: a range above the register that breaks the gnome range rule takes no salvage — #why"() {
        given:
        def box = boxWithLeftovers()
        def registered = gitOutput(cloneDir, 'rev-parse', REGISTER)
        def foreign = commitAbove(path, subject)

        when:
        salvage(box)

        then: 'the boundary violation names the commit, as a range this clone did not admit'
        def violation = thrown(RoundBoundaryViolationException)
        violation.message.contains('not admitted by this clone')

        and: 'neither ref moved'
        gitOutput(cloneDir, 'rev-parse', HEAD) == foreign
        gitOutput(cloneDir, 'rev-parse', REGISTER) == registered

        where:
        why | path | subject
        'a factory-owned path changed' | '.gnomish-task/state.json' | 'gnome edits the record'
        'a service subject' | 'src/a.txt' | 'gnomish: task resumed'
    }

    def "FR18: a clean range above the register is judged and closed by the salvage"() {
        given:
        def box = boxWithLeftovers()
        def above = commitAbove('src/a.txt', 'gnome work')

        when:
        def outcome = salvage(box)

        then:
        outcome == SalvageOutcome.LANDED
        gitOutput(cloneDir, 'rev-parse', HEAD + '^') == above
        gitOutput(cloneDir, 'rev-parse', REGISTER) == gitOutput(cloneDir, 'rev-parse', HEAD)
    }

    // Scenario: git/git-task-persistence / A branch that left its register takes no salvage
    def "FR18: a pair that is not at or above its register takes no salvage, and the failure names it — #why"() {
        given:
        def box = boxWithLeftovers()
        def tipBefore = gitOutput(cloneDir, 'rev-parse', HEAD)
        breakPair.call(this)
        def registerBefore = gitExitCode(cloneDir, 'rev-parse', '--verify', '--quiet', REGISTER) == 0
                ? gitOutput(cloneDir, 'rev-parse', REGISTER) : null

        when:
        salvage(box)

        then:
        def failure = thrown(GitSalvageFailedException)
        failure.message.contains(tipBefore)
        failure.message.contains(relation)

        and: 'neither ref moved'
        gitOutput(cloneDir, 'rev-parse', HEAD) == tipBefore
        (gitExitCode(cloneDir, 'rev-parse', '--verify', '--quiet', REGISTER) == 0
                ? gitOutput(cloneDir, 'rev-parse', REGISTER) : null) == registerBefore

        where:
        why | relation | breakPair
        'the register is no ancestor of tip' | 'Diverged' | { SalvageRangeSpec spec ->
            spec.registerOffTheLine()
        }
        'the clone holds no register' | 'NoRegister' | { SalvageRangeSpec spec ->
            spec.gitOutput(spec.cloneDir, 'update-ref', '-d', REGISTER)
        }
    }

    /** Points the register at a commit off the branch's line. */
    void registerOffTheLine() {
        def tip = gitOutput(cloneDir, 'rev-parse', HEAD)
        def tree = gitOutput(cloneDir, 'rev-parse', tip + '^{tree}')
        def made = new GitProcessRunner().run(
                cloneDir, '-c', 'user.email=a@b.c', '-c', 'user.name=a', 'commit-tree', tree, '-m', 'off the line')
        assert made.exitCode() == 0
        def orphan = made.stdout().forParsing().strip()
        gitOutput(cloneDir, 'update-ref', REGISTER, orphan)
    }
}
