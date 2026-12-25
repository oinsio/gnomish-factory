package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException
import com.github.oinsio.gnomish.gitobjects.RefTables
import com.github.oinsio.gnomish.subprocess.Termination
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR12 of fix-torn-pair-read (design D11): the read of {@code HEAD} answers the checked-out commit,
 * that no commit is checked out, or that it could not be read. {@code GitObjectsHeadSpec} of {@code
 * :gitobjects} runs the same cases on the other end of the pair. The repositories are real and on
 * the reftable backend. Answers that no real repository can be asked for are scripted over the
 * runner's port.
 */
class RefLookupHeadSpec extends Specification implements RefStoreDamageFixture {

    static final String TASK = 'T-1'
    static final String BRANCH = TaskBranchRefs.head(TASK)
    static final Path CLONE = Path.of('/clone')
    static final String ID = 'a' * 40
    static final List<String> SYMBOLIC = [
        'symbolic-ref',
        '--quiet',
        'HEAD'
    ]
    static final List<String> VERIFY = [
        'show-ref',
        '--verify',
        BRANCH
    ]
    static final List<String> ASK = [
        'show-ref',
        '--exists',
        BRANCH
    ]
    static final List<String> VERIFY_HEAD = [
        'show-ref',
        '--verify',
        'HEAD'
    ]
    static final List<String> CONFIRM = [
        'show-ref',
        '--exists',
        'main-worktree/HEAD'
    ]
    /** The two questions about {@code HEAD}: the commit it stands at, and the ref it names. */
    static final List<String> READS = ['head', 'headName']
    static final String NAMED = "${BRANCH}\n"
    static final String SHOWN = "${ID} ${BRANCH}\n"
    static final String SHOWN_HEAD = "${ID} HEAD\n"

    @TempDir
    Path tempDir

    def refs = new RefLookup(new GitProcessRunner())

    /** Plants {@code refs/tags/HEAD} on a commit of its own, which {@code git rev-parse HEAD} may answer. */
    private String tagCalledHead(Path repo) {
        def tagged = plumbCommit(repo, currentHead(repo), 'tagged')
        gitOutput(repo, 'update-ref', 'refs/tags/HEAD', tagged)
        tagged
    }

    def "FR12: HEAD on a branch is the commit that branch is at, in a clone and in a worktree of it"() {
        given:
        def repo = initTaskWorkingRepo(tempDir, TASK)
        def worktree = addWorktree(repo, tempDir.resolve('linked'), 'other')
        advanceBranch(repo, 'other', 'other')

        expect:
        refs.head(repo).get() == gitOutput(repo, 'rev-parse', BRANCH)
        refs.head(worktree).get() == gitOutput(repo, 'rev-parse', 'refs/heads/other')
        refs.head(repo) != refs.head(worktree)
    }

    // Scenario: git/git-task-persistence / A tag named HEAD does not stand in for a missing checkout
    def "FR12: a worktree whose branch was deleted has no commit checked out, whatever refs/tags/HEAD names"() {
        given:
        def repo = initTaskWorkingRepo(tempDir, 'OTHER')
        def worktree = addWorktree(repo, tempDir.resolve('linked'), 'gnomish/T-1')
        def tagged = tagCalledHead(repo)
        gitOutput(repo, 'update-ref', '-d', BRANCH)
        assert gitOutput(worktree, 'rev-parse', 'HEAD') == tagged: 'the tag does not stand in for HEAD to rev-parse'

        expect:
        refs.head(worktree) == Optional.empty()
    }

    def "FR12: a detached HEAD is the commit it holds, and a tag called HEAD changes nothing"() {
        given:
        def repo = initTaskWorkingRepo(tempDir, TASK)
        def held = plumbCommit(repo, currentHead(repo), 'held')
        def worktree = tempDir.resolve('linked')
        gitOutput(repo, 'worktree', 'add', '-q', '--detach', worktree.toString(), held)
        tagCalledHead(repo)

        expect:
        refs.head(worktree).get() == held
    }

    def "FR12: a repository with no commit yet has no commit checked out"() {
        given:
        def repo = initWorkingRepo(tempDir, 'unborn')

        expect:
        refs.head(repo) == Optional.empty()
    }

    def "FR12: HEAD on a ref outside refs/heads is read by that ref's full name"() {
        given:
        def repo = initTaskWorkingRepo(tempDir, TASK)
        def held = plumbCommit(repo, currentHead(repo), 'held')
        tagCalledHead(repo)
        gitOutput(repo, 'update-ref', 'refs/remotes/origin/x', held)

        when:
        gitOutput(repo, 'symbolic-ref', 'HEAD', 'refs/remotes/origin/x')

        then:
        refs.head(repo).get() == held

        when:
        gitOutput(repo, 'symbolic-ref', 'HEAD', 'refs/remotes/origin/gone')

        then:
        refs.head(repo) == Optional.empty()
    }

    // Scenario: git/git-task-persistence / A ref store that cannot be opened hides no ref
    def "FR12: a store cut in half is unavailable, never a repository with no commit"() {
        given:
        def repo = initTaskWorkingRepo(tempDir, TASK)
        cutRefTablesInHalf(repo)

        when:
        refs.head(repo)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains('HEAD: git symbolic-ref exited 128 ')
        refused.message.contains('No such ref: HEAD')
    }

    // Git takes such a store for an empty one, so symbolic-ref exits 1, as for a detached HEAD.
    // Scenario: git/git-task-persistence / A ref store that cannot be opened hides no ref
    def "FR12: a store git takes for an empty one is unavailable to #read when #kind"() {
        given:
        def repo = initTaskWorkingRepo(tempDir, TASK)
        damage.call(repo.resolve('.git'))
        assert gitExitCode(repo, 'symbolic-ref', '--quiet', 'HEAD') == 1

        when:
        refs."$read"(repo)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains('HEAD: git show-ref exited 128 ')
        refused.message.contains("fatal: 'HEAD' - not a valid ref")
        refused.cutOff().isEmpty()

        where:
        [kind, damage, read] << [
            [
                [
                    'the list of its tables is gone',
                    RefTables.&loseList
                ],
                [
                    'the list of its tables is empty',
                    RefTables.&emptyList
                ],
                [
                    'its directory is gone',
                    RefTables.&loseDirectory
                ]
            ],
            READS
        ].combinations().collect { it.flatten() }
    }

    // The worktree keeps its own HEAD outside the store, so git still names the branch and calls it missing.
    // Scenario: git/git-task-persistence / A ref store that cannot be opened hides no ref
    def "FR12: a worktree whose clone lost its store is unread, never without a checked-out commit, when #kind"() {
        given:
        def repo = initTaskWorkingRepo(tempDir, 'OTHER')
        def worktree = addWorktree(repo, tempDir.resolve('linked'), 'gnomish/T-1')
        damage.call(repo.resolve('.git'))
        assert gitOutput(worktree, 'symbolic-ref', '--quiet', 'HEAD') == BRANCH

        when:
        refs.head(worktree)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains("could not read ${BRANCH}: git show-ref exited 2 ")

        where:
        kind | damage
        'the list of its tables is gone' | RefTables.&loseList
        'the list of its tables is empty' | RefTables.&emptyList
        'its directory is gone' | RefTables.&loseDirectory
    }

    // `show-ref --verify` shows no id whose object the clone lacks, as for a branch in the next feature.
    def "FR12: a HEAD detached at a commit the clone does not hold is unavailable to #read"() {
        given:
        def repo = initTaskWorkingRepo(tempDir, TASK)
        def lost = plumbCommit(repo, currentHead(repo), 'lost')
        gitOutput(repo, 'update-ref', '--no-deref', 'HEAD', lost)
        Files.delete(repo.resolve('.git/objects').resolve(lost.take(2)).resolve(lost.drop(2)))

        when:
        refs."$read"(repo)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains('HEAD: git show-ref exited 128 ')

        where:
        read << READS
    }

    // The damaged block holds HEAD itself. The tag lies in a later one, where rev-parse finds it.
    def "FR12: a HEAD in a damaged block is unavailable, and a tag called HEAD does not answer for it"() {
        given:
        def repo = initTaskWorkingRepo(tempDir, TASK)
        def tagged = tagCalledHead(repo)
        damageRefBlockBefore(repo, BRANCH, 0)
        assert gitOutput(repo, 'rev-parse', 'HEAD') == tagged: 'the tag does not stand in for HEAD to rev-parse'

        when:
        refs.head(repo)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains('HEAD: git symbolic-ref exited 128 ')
    }

    def "FR12: HEAD on a branch whose commit the clone lost is unavailable"() {
        given:
        def repo = initTaskWorkingRepo(tempDir, 'OTHER')
        loseCommitOf(repo, BRANCH)
        gitOutput(repo, 'symbolic-ref', 'HEAD', BRANCH)

        when:
        refs.head(repo)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains(BRANCH)
        refused.message.contains('the ref exists and does not resolve')
    }

    def "FR12: a directory that is no repository is unavailable"() {
        when:
        refs.head(Files.createDirectories(tempDir.resolve('plain')))

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains('HEAD: git symbolic-ref exited 128 ')
        refused.message.contains('not a git repository')
    }

    def "FR12: a HEAD that is #form is asked of git by exactly #argvs"() {
        given:
        def git = new ScriptedGit()
        script.call(git)

        when:
        def answer = new RefLookup(git).head(CLONE)

        then: 'no command is given the word HEAD where git searches other namespaces for it'
        answer == expected
        git.calls()*.argv == argvs
        git.calls()*.cwd.toSet() == [CLONE].toSet()

        where:
        form | expected | argvs | script
        'on a branch' | Optional.of(ID) | [SYMBOLIC, VERIFY] | { ScriptedGit g ->
            g.headNames(BRANCH).holds(BRANCH, ID)
        }
        'on a missing branch' | Optional.empty() | [
            SYMBOLIC,
            VERIFY,
            ASK,
            CONFIRM
        ] | { ScriptedGit g ->
            g.headNames(BRANCH).misses(BRANCH)
        }
        'detached' | Optional.of(ID) | [SYMBOLIC, VERIFY_HEAD] | { ScriptedGit g ->
            g.answer(SYMBOLIC, 1).answer(VERIFY_HEAD, 0, SHOWN_HEAD)
        }
    }

    def "FR12: the name a HEAD that is #form holds is asked of git by exactly #argvs"() {
        given:
        def git = new ScriptedGit()
        script.call(git)

        when:
        def answer = new RefLookup(git).headName(CLONE)

        then: 'a second process runs only to confirm a detached HEAD'
        answer == expected
        git.calls()*.argv == argvs

        where:
        form | expected | argvs | script
        'on a branch' | Optional.of(BRANCH) | [SYMBOLIC] | { ScriptedGit g ->
            g.headNames(BRANCH)
        }
        'detached' | Optional.empty() | [SYMBOLIC, VERIFY_HEAD] | { ScriptedGit g ->
            g.answer(SYMBOLIC, 1).answer(VERIFY_HEAD, 0, SHOWN_HEAD)
        }
    }

    def "FR12: an exit #exit of the question what HEAD names is unavailable, with git's words"() {
        given:
        def git = new ScriptedGit().answer(SYMBOLIC, exit, NAMED, 'error: store broken')

        when:
        new RefLookup(git).head(CLONE)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains("HEAD: git symbolic-ref exited ${exit} ")
        refused.message.contains('store broken')
        git.calls()*.argv == [SYMBOLIC]

        where:
        exit << [2, 3, 128]
    }

    def "FR12: a detached HEAD git does not show (exit #exit, '#printed') is unavailable to #read, never absent"() {
        given:
        def git = new ScriptedGit().answer(SYMBOLIC, 1).answer(VERIFY_HEAD, exit, printed, 'fatal: no such thing')

        when:
        new RefLookup(git)."$read"(CLONE)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains("HEAD: git show-ref exited ${exit} ")
        refused.message.contains('no such thing')
        git.calls()*.argv == [SYMBOLIC, VERIFY_HEAD]

        where:
        [exit, printed, read] << [
            [
                [128, ''],
                [2, SHOWN_HEAD],
                [0, ''],
                [0, "${ID}\n"],
                [0, SHOWN]
            ],
            READS
        ].combinations().collect { it.flatten() }
    }

    // The cut-off answers carry what a whole one would, so only the termination tells them apart.
    def "FR12: HEAD is unavailable to #read when its call number #calls was cut off (#ended)"() {
        given:
        def git = new ScriptedGit()
        script.call(git, GitCommandResult.of(exit, printed, '', ended))

        when:
        new RefLookup(git)."$read"(CLONE)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.cutOff().get() == ended.name()
        git.calls().size() == calls

        where:
        calls | ended | exit | printed | read | script
        1 | Termination.INTERRUPTED | 0 | NAMED | 'head' | { g, c ->
            g.answer(SYMBOLIC, c)
        }
        1 | Termination.TIMED_OUT | 1 | '' | 'head' | { g, c ->
            g.answer(SYMBOLIC, c)
        }
        2 | Termination.INTERRUPTED | 0 | SHOWN_HEAD | 'head' | { g, c ->
            g.answer(SYMBOLIC, 1).answer(VERIFY_HEAD, c)
        }
        2 | Termination.TIMED_OUT | 0 | SHOWN_HEAD | 'headName' | { g, c ->
            g.answer(SYMBOLIC, 1).answer(VERIFY_HEAD, c)
        }
        2 | Termination.INTERRUPTED | 0 | SHOWN | 'head' | { g, c ->
            g.headNames(BRANCH).answer(VERIFY, c)
        }
    }

    def "NFR-S1: a zero exit that named #kind is refused, and no ref is read"() {
        given:
        def git = new ScriptedGit().answer(SYMBOLIC, 0, printed)

        when:
        new RefLookup(git).head(CLONE)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains('HEAD: git symbolic-ref exited 0 ')
        git.calls()*.argv == [SYMBOLIC]

        where:
        kind | printed
        'nothing' | ''
        'an empty line' | '\n'
        'a short name' | 'gnomish/T-1\n'
        'a cut name' | BRANCH
        'two names' | NAMED + NAMED
        'an option' | '--exists\n'
    }
}
