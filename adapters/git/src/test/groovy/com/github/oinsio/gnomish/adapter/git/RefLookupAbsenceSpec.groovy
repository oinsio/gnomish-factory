package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException
import com.github.oinsio.gnomish.gitobjects.RefTables
import com.github.oinsio.gnomish.subprocess.Termination
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR12 of fix-torn-pair-read (design D11, "A store with no tables"): {@link RefLookup} answers
 * "absent" only when git reported the ref as missing and then found the {@code HEAD} of the main
 * worktree, which every store it can read holds. {@code MainWorktreeHeadSpec} pins that behaviour of
 * git, and {@code GitObjectsRefSpec} with {@code RefReadSpec} of {@code :gitobjects} run the same
 * cases on the other end of the pair.
 */
class RefLookupAbsenceSpec extends Specification implements RefStoreDamageFixture {

    static final String TASK = 'T-1'
    static final String REF = TaskBranchRefs.head(TASK)
    static final Path CLONE = Path.of('/clone')
    static final List<String> VERIFY = ['show-ref', '--verify', REF]
    static final List<String> ASK = ['show-ref', '--exists', REF]
    static final List<String> CONFIRM = [
        'show-ref',
        '--exists',
        'main-worktree/HEAD'
    ]
    static final GitCommandResult UNRESOLVED = GitCommandResult.of(128, '', 'fatal: not a valid ref')
    static final GitCommandResult MISSING = GitCommandResult.of(2, '', 'error: reference does not exist')
    static final List<String> READS = ['present', 'id', 'commit']

    @TempDir
    Path tempDir

    // Scenario: git/git-task-persistence / A ref store that cannot be opened hides no ref
    def "FR12: a branch that exists is unavailable to #read, never absent, when #kind, asked in a #place"() {
        given:
        def repo = initTaskWorkingRepo(tempDir, TASK)
        def asked = place == 'clone' ? repo : addWorktree(repo, tempDir.resolve('linked'), 'other')
        damage.call(repo.resolve('.git'))

        when:
        new RefLookup(new GitProcessRunner())."$read"(asked, REF)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains("could not read ${REF}: git show-ref exited 2 ")
        refused.message.contains('git reports the ref as missing, but main-worktree/HEAD cannot be read either')
        refused.cutOff().isEmpty()

        where:
        [kind, damage, place, read] << [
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
            ['clone', 'worktree'],
            READS
        ].combinations().collect { it.flatten() }
    }

    def "FR12: a repository with no commit yet holds no branch, and says so to #read"() {
        given:
        def repo = initWorkingRepo(tempDir, 'unborn')

        expect:
        new RefLookup(new GitProcessRunner())."$read"(repo, REF) == absent

        where:
        read | absent
        'present' | false
        'id' | Optional.empty()
        'commit' | Optional.empty()
    }

    def "NFR-P1: a missing ref costs #read one more process than the refusal, and it is the last one"() {
        given:
        def git = new ScriptedGit().misses(REF)

        when:
        def answer = new RefLookup(git)."$read"(CLONE, REF)

        then:
        answer == absent
        git.calls()*.argv == argvs
        git.calls()*.cwd.toSet() == [CLONE].toSet()

        where:
        read | absent | argvs
        'present' | false | [ASK, CONFIRM]
        'id' | Optional.empty() | [VERIFY, ASK, CONFIRM]
        'commit' | Optional.empty() | [VERIFY, ASK, CONFIRM]
    }

    def "NFR-P1: a ref that is present is asked for once, and nothing is confirmed"() {
        given:
        def git = new ScriptedGit().answer(ASK, 0)

        expect:
        new RefLookup(git).present(CLONE, REF)
        git.calls()*.argv == [ASK]
    }

    def "FR12: a missing ref whose confirmation exits #exit is unavailable to #read, with git's words"() {
        given:
        def git = new ScriptedGit()
                .answer(VERIFY, UNRESOLVED)
                .answer(ASK, MISSING)
                .answer(CONFIRM, exit, '', 'error: no store here')

        when:
        new RefLookup(git)."$read"(CLONE, REF)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains("could not read ${REF}: git show-ref exited ${exit} ")
        refused.message.contains('no store here')
        refused.cutOff().isEmpty()

        where:
        [read, exit] << [READS, [1, 2, 3, 128]].combinations()
    }

    // The cut-off confirmation carries the exit of a whole one, so only the termination tells them apart.
    def "FR12: a missing ref whose confirmation was cut off (#ended) is unavailable to #read and says how"() {
        given:
        def git = new ScriptedGit()
                .answer(VERIFY, UNRESOLVED)
                .answer(ASK, MISSING)
                .answer(CONFIRM, GitCommandResult.of(0, '', '', ended))

        when:
        new RefLookup(git)."$read"(CLONE, REF)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.cutOff().get() == ended.name()
        refused.message.contains(REF)

        where:
        [read, ended] << [
            READS,
            [
                Termination.TIMED_OUT,
                Termination.INTERRUPTED
            ]
        ].combinations()
    }
}
