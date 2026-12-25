package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException
import com.github.oinsio.gnomish.app.port.git.GitTaskRepositoryException
import com.github.oinsio.gnomish.gitobjects.ObjectId
import com.github.oinsio.gnomish.subprocess.Termination
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR2, FR7 of add-git-workflow (design D7); FR15 of add-base-ref-resolution: branch creation from
 * the caller's already-peeled law commit, never fetching, pulling, or resolving a base name. The
 * caller peels exactly once and hands the commit down, so this class has no name to look up.
 *
 * <p>FR12 of fix-torn-pair-read (design D11): a refused {@code git branch} means that the branch
 * exists only when git says that the branch exists.
 */
class TaskBranchCreatorSpec extends Specification implements RefStoreDamageFixture {

    static final String TASK = 'PROJ-8'
    static final String BRANCH = 'gnomish/PROJ-8'
    static final String HEAD = 'refs/heads/gnomish/PROJ-8'
    static final ObjectId LAW = ObjectId.of('0123456789abcdef0123456789abcdef01234567')

    @TempDir
    Path tempDir

    def runner = new GitProcessRunner()
    def creator = new TaskBranchCreator(runner)

    private String commitAndGetSha(Path repo, String fileName, String content) {
        new File(repo.toFile(), fileName).text = content
        runner.run(repo, 'add', fileName)
        runner.run(repo, '-c', 'user.email=a@b.c', '-c', 'user.name=a', 'commit', '-m', fileName)
        runner.run(repo, 'rev-parse', 'HEAD').stdout().forParsing().trim()
    }

    def "FR7: the branch is created at the commit it was handed"() {
        given:
        def repo = initWorkingRepo(tempDir)
        def head = commitAndGetSha(repo, 'a.txt', 'first')

        when:
        def result = creator.createBranch(repo, 'PROJ-1', ObjectId.of(head))

        then:
        result instanceof BranchCreationResult.Created
        (result as BranchCreationResult.Created).baseCommit() == head
    }

    // FR15: the start point is a commit, so an older one is used verbatim — no ref name is
    //     consulted, and nothing about the clone's current position enters the answer.
    def "FR15: an older commit is branched from verbatim, not the clone's HEAD"() {
        given:
        def repo = initWorkingRepo(tempDir)
        def older = commitAndGetSha(repo, 'a.txt', 'first')
        commitAndGetSha(repo, 'b.txt', 'second')

        when:
        def result = creator.createBranch(repo, 'PROJ-2', ObjectId.of(older))

        then:
        (result as BranchCreationResult.Created).baseCommit() == older
        runner.run(repo, 'rev-parse', 'gnomish/PROJ-2').stdout().forParsing().trim() == older
    }

    // FR15, NFR-S1: a local branch and a local tag both carrying the base's name are exactly what
    //     git's bare-name lookup would answer with. The commit input cannot see either of them.
    // Scenario: git/git-task-persistence / A stale local branch does not redirect the base
    def "FR15: a local branch and a local tag under the base's name cannot redirect the start point"() {
        given:
        def repo = initWorkingRepo(tempDir)
        def intended = commitAndGetSha(repo, 'a.txt', 'first')
        def decoy = commitAndGetSha(repo, 'b.txt', 'second')
        runner.run(repo, 'branch', 'release', decoy)
        runner.run(repo, 'tag', 'release', decoy)

        when:
        def result = creator.createBranch(repo, 'PROJ-6', ObjectId.of(intended))

        then:
        (result as BranchCreationResult.Created).baseCommit() == intended
        runner.run(repo, 'rev-parse', 'gnomish/PROJ-6').stdout().forParsing().trim() == intended
    }

    // Scenario: git/git-task-persistence / Unsafe characters sanitized deterministically
    def "FR2: branch name is sanitized via TaskIdSanitizer"() {
        given:
        def repo = initWorkingRepo(tempDir)
        def head = commitAndGetSha(repo, 'a.txt', 'first')

        when:
        creator.createBranch(repo, 'PROJ 42: fix/it', ObjectId.of(head))

        then:
        def listed = runner.run(repo, 'branch', '--list', 'gnomish/PROJ-42-fix-it')
        listed.stdout().forParsing().contains('gnomish/PROJ-42-fix-it')
    }

    def "FR7: branch-already-exists is reported as a deterministic result, not a crash"() {
        given:
        def repo = initWorkingRepo(tempDir)
        def head = commitAndGetSha(repo, 'a.txt', 'first')
        creator.createBranch(repo, 'PROJ-3', ObjectId.of(head))

        when:
        def result = creator.createBranch(repo, 'PROJ-3', ObjectId.of(head))

        then:
        noExceptionThrown()
        result instanceof BranchCreationResult.AlreadyExists
        (result as BranchCreationResult.AlreadyExists).branchName() == 'gnomish/PROJ-3'
    }

    // FR15: the clone was changed underneath the run — the object the caller peeled is simply not
    //     here. A deterministic result, never a fetch and never a fall back to a name.
    def "FR15: a start-point commit the clone does not hold is reported as a deterministic result"() {
        given:
        def repo = initWorkingRepo(tempDir)
        commitAndGetSha(repo, 'a.txt', 'first')
        def absent = ObjectId.of('0123456789abcdef0123456789abcdef01234567')

        when:
        def result = creator.createBranch(repo, 'PROJ-4', absent)

        then:
        noExceptionThrown()
        result instanceof BranchCreationResult.BaseCommitMissing
        (result as BranchCreationResult.BaseCommitMissing).baseCommit() == absent.hex()
    }

    // FR15: a tree object is a well-formed object name that is not a commit — the peel type alone
    //     cannot rule it out, so the existence check asks for a commit specifically.
    def "FR15: an object that is not a commit is refused rather than branched from"() {
        given:
        def repo = initWorkingRepo(tempDir)
        commitAndGetSha(repo, 'a.txt', 'first')
        def tree = ObjectId.of(runner.run(repo, 'rev-parse', 'HEAD^{tree}').stdout().forParsing().trim())

        when:
        def result = creator.createBranch(repo, 'PROJ-7', tree)

        then:
        result instanceof BranchCreationResult.BaseCommitMissing
    }

    def "FR7: creating the branch does not alter the clone's current branch, HEAD, or working tree"() {
        given:
        def repo = initWorkingRepo(tempDir)
        def head = commitAndGetSha(repo, 'a.txt', 'first')
        def branchBefore = runner.run(repo, 'rev-parse', '--abbrev-ref', 'HEAD').stdout().forParsing().trim()
        def headBefore = runner.run(repo, 'rev-parse', 'HEAD').stdout().forParsing().trim()

        when:
        creator.createBranch(repo, 'PROJ-5', ObjectId.of(head))

        then:
        def branchAfter = runner.run(repo, 'rev-parse', '--abbrev-ref', 'HEAD').stdout().forParsing().trim()
        def headAfter = runner.run(repo, 'rev-parse', 'HEAD').stdout().forParsing().trim()
        def status = runner.run(repo, 'status', '--porcelain')

        branchAfter == branchBefore
        headAfter == headBefore
        status.stdout().forParsing().trim().isEmpty()
    }

    // Scenario: git/git-task-persistence / A ref store that cannot be opened hides no ref
    def "FR12: a store that cannot be opened is refused, and the branch is not reported as existing"() {
        given:
        def repo = initWorkingRepo(tempDir)
        def head = commitAndGetSha(repo, 'a.txt', 'first')
        cutRefTablesInHalf(repo)

        when:
        creator.createBranch(repo, TASK, ObjectId.of(head))

        then: 'the refusal names the ref and the read git could not answer'
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains(HEAD)
        refused.message.contains('git show-ref exited 1')
    }

    // FR12: git keeps no ref below a name that is itself a ref, so a branch called `gnomish` makes
    //     every task branch impossible. The task's branch does not exist all the same.
    def "FR12: a refused creation of a branch that does not exist fails with git's own words"() {
        given:
        def repo = initWorkingRepo(tempDir)
        def head = commitAndGetSha(repo, 'a.txt', 'first')
        gitOutput(repo, 'branch', 'gnomish')

        when:
        creator.createBranch(repo, TASK, ObjectId.of(head))

        then: 'the ref in the way is named by git alone'
        def failed = thrown(GitTaskRepositoryException)
        failed.message.startsWith(
                "failed to record task started for taskId \"${TASK}\" (creating branch): the git branch exited 128: ")
        failed.message.contains("'refs/heads/gnomish'")
    }

    // Scenario: git/git-task-persistence / A tag of the same name does not stand in for a missing ref
    def "FR12: a tag called #tag does not make the branch exist, whether git accepts the creation or not"() {
        given:
        def repo = initWorkingRepo(tempDir)
        def head = commitAndGetSha(repo, 'a.txt', 'first')
        gitOutput(repo, 'tag', tag, plumbCommit(repo, head, 'tagged'))

        when:
        def result = creator.createBranch(repo, TASK, ObjectId.of(head))

        then: 'the branch is created on the commit it was handed'
        result == new BranchCreationResult.Created(BRANCH, head)
        gitOutput(repo, 'show-ref', '--verify', '--hash', HEAD) == head

        when: 'the same tag stands beside a creation git refuses'
        gitOutput(repo, 'update-ref', '-d', HEAD)
        gitOutput(repo, 'branch', 'gnomish')
        creator.createBranch(repo, TASK, ObjectId.of(head))

        then:
        thrown(GitTaskRepositoryException)

        where:
        tag << [BRANCH, HEAD]
    }

    // FR12: a branch whose commit is lost still holds its name, and git refuses to replace it.
    def "FR12: an existing branch is reported as existing even when its commit is missing"() {
        given:
        def repo = initWorkingRepo(tempDir)
        def head = commitAndGetSha(repo, 'a.txt', 'first')
        loseCommitOf(repo, HEAD)

        expect:
        creator.createBranch(repo, TASK, ObjectId.of(head)) == new BranchCreationResult.AlreadyExists(BRANCH)
    }

    // FR12: git may have made the branch before it was cut off, so neither its exit code nor the
    //     branch's presence says who made it. Nothing is asked and nothing is claimed.
    def "FR12: a creation that was cut off with exit #exitCode is neither created nor already existing (#termination)"() {
        given:
        def git = new ScriptedGit()
                .answer(['cat-file'], 0)
                .answer(['branch'], GitCommandResult.of(exitCode, '', '', termination))
                .holds(HEAD, LAW.hex())

        when:
        new TaskBranchCreator(git).createBranch(tempDir, TASK, LAW)

        then:
        def failed = thrown(GitTaskRepositoryException)
        failed.message.endsWith("(creating branch): the git branch ${ended}")
        git.calls(['show-ref']).isEmpty()

        where:
        exitCode | termination || ended
        143 | Termination.TIMED_OUT || 'timed out'
        130 | Termination.INTERRUPTED || 'was interrupted'
        0 | Termination.INTERRUPTED || 'was interrupted'
    }
}
