package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException
import com.github.oinsio.gnomish.app.port.git.TaskListRow
import com.github.oinsio.gnomish.gitobjects.RefTables
import com.github.oinsio.gnomish.subprocess.Termination
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR12 of fix-torn-pair-read (design D11, "A listing of such a store is empty"): {@link
 * TaskBranchLister} believes that a clone holds no task branch only when git finds the {@code HEAD} of
 * the main worktree in the same place. {@code MainWorktreeHeadSpec} pins the behaviour of git.
 */
class EmptyBranchListingSpec extends Specification implements RefStoreDamageFixture, RegisteredBranchFixture {

    static final String TASK = 'T-1'
    static final String HEAD = TaskBranchRefs.head(TASK)
    static final String TRACKING = TaskBranchRefs.TRACKING_NAMESPACE + TASK
    static final Path CLONE = Path.of('/clone')
    static final List<String> LOCAL_LISTING = [
        'for-each-ref',
        '--format=%(refname)',
        'refs/heads/gnomish/*'
    ]
    static final List<String> TRACKING_LISTING = [
        'for-each-ref',
        '--format=%(refname)',
        'refs/remotes/origin/gnomish/*'
    ]
    static final List<String> CONFIRM = [
        'show-ref',
        '--exists',
        'main-worktree/HEAD'
    ]
    static final String UNREAD = 'could not read refs/heads/gnomish/* and refs/remotes/origin/gnomish/*'
    static final String UNCONFIRMED = 'git listed no ref, but main-worktree/HEAD cannot be read either'

    @TempDir
    Path tempDir

    // Scenario: git/git-task-persistence / A ref store that cannot be opened hides no ref
    def "FR12: the listing is unavailable, never empty, when #kind, asked in a #place"() {
        given:
        def repo = initTaskWorkingRepo(tempDir, TASK)
        registerTip(repo, TASK)
        def asked = place == 'clone' ? repo : addWorktree(repo, tempDir.resolve('linked'), 'other')
        assert list(asked).size() == 1
        damage.call(repo.resolve('.git'))

        when:
        list(asked)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains(UNREAD + ': git show-ref exited 2 ')
        refused.message.contains(UNCONFIRMED)
        refused.cutOff().isEmpty()

        where:
        [kind, damage, place] << [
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
            ['clone', 'worktree']
        ].combinations().collect { it.flatten() }
    }

    // A fetch gives such a store a new list of tables, so a tracking ref is listed and the local ones are not.
    def "FR12: a branch listed after the loss is an unread row, since its register cannot be told from a missing one"() {
        given:
        def repo = initTaskWorkingRepo(tempDir, TASK)
        registerTip(repo, TASK)
        def tip = currentHead(repo)
        RefTables.loseList(repo.resolve('.git'))
        gitOutput(repo, 'update-ref', TRACKING, tip)

        when:
        def rows = list(repo)

        then:
        rows*.class == [TaskListRow.Unread]
        (rows[0] as TaskListRow.Unread).refusal().reason().contains('main-worktree/HEAD cannot be read either')
    }

    def "FR12: a sound #kind with no task branch lists no task"() {
        expect:
        list(build.call(this)) == []

        where:
        kind | build
        'clone' | {
            it.withoutTaskBranch(it.initTaskWorkingRepo(it.tempDir, TASK))
        }
        'repository with no commit yet' | {
            it.initWorkingRepo(it.tempDir, 'unborn')
        }
    }

    def "NFR-P1: an empty listing of both namespaces is confirmed once, in the place it was made"() {
        given:
        def git = new ScriptedGit().answer(['for-each-ref'], 0).answer(CONFIRM, 0)

        when:
        def rows = new TaskBranchLister(git).list(CLONE)

        then:
        rows == []
        git.calls()*.argv == [
            LOCAL_LISTING,
            TRACKING_LISTING,
            CONFIRM
        ]
        git.calls()*.cwd.toSet() == [CLONE].toSet()
    }

    def "NFR-P1: a listing with one #kind branch asks for no confirmation"() {
        given:
        def git = new ScriptedGit()
                .answer(LOCAL_LISTING, 0, local)
                .answer(TRACKING_LISTING, 0, tracking)
                .answer([ShownPair.COMMAND], 128, '', 'fatal: bad ref')

        when:
        def rows = new TaskBranchLister(git).list(CLONE)

        then:
        rows.size() == 1
        git.calls(CONFIRM).empty

        where:
        kind | local | tracking
        'local' | HEAD + '\n' | ''
        'tracking' | '' | TRACKING + '\n'
    }

    // What the factory hands out is judged, not the raw text: a line it does not keep proves no branch.
    def "FR12: a listing whose confirmation exits #exit is unavailable, with git's words, when git printed '#printed'"() {
        given:
        def git = new ScriptedGit()
                .answer(['for-each-ref'], 0, printed)
                .answer(CONFIRM, exit, '', 'error: no store here')

        when:
        new TaskBranchLister(git).list(CLONE)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains("${UNREAD}: git show-ref exited ${exit} ")
        refused.message.contains(UNCONFIRMED + '. error: no store here')
        refused.cutOff().isEmpty()

        where:
        [printed, exit] << [
            ['', ' \n'],
            [1, 2, 128]
        ].combinations()
    }

    // The cut-off confirmation carries the exit of a whole one, so only the termination tells them apart.
    def "FR12: an empty listing whose confirmation was cut off (#ended) is unavailable and says how"() {
        given:
        def git = new ScriptedGit()
                .answer(['for-each-ref'], 0)
                .answer(CONFIRM, GitCommandResult.of(0, '', '', ended))

        when:
        new TaskBranchLister(git).list(CLONE)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.cutOff() == Optional.of(ended.name())

        where:
        ended << [
            Termination.TIMED_OUT,
            Termination.INTERRUPTED
        ]
    }

    private Path withoutTaskBranch(Path repo) {
        gitOutput(repo, 'checkout', '-q', '--detach')
        gitOutput(repo, 'update-ref', '-d', HEAD)
        repo
    }

    private static List list(Path repo) {
        new TaskBranchLister(new GitProcessRunner()).list(repo)
    }
}
