package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.gitobjects.RefTables
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * The behaviour of git that the confirmation of an absent ref relies on (FR12 of fix-torn-pair-read,
 * design D11, "A store with no tables"): every repository git can read holds {@code
 * main-worktree/HEAD}, and a store that lost its tables holds nothing at all, so a listing of it is
 * empty and exits 0. Only git is asked here. The readers that use the rule are specified in {@code
 * RefLookupSpec}, {@code GitObjectsRefSpec} and {@code EmptyBranchListingSpec}.
 */
class MainWorktreeHeadSpec extends Specification implements RefStoreDamageFixture {

    static final String TASK = 'T-1'
    static final String HEAD = TaskBranchRefs.head(TASK)
    static final String TRACKING = TaskBranchRefs.TRACKING_NAMESPACE + TASK
    static final String WITNESS = 'main-worktree/HEAD'
    static final List<String> PLACES = ['clone', 'worktree']

    @TempDir
    Path tempDir

    def "FR12: a repository git can read holds its main worktree's HEAD: #kind"() {
        given:
        def repo = build.call(this)

        expect:
        gitOutput(repo, 'rev-parse', '--show-ref-format') == format
        exists(repo, WITNESS) == 0
        exists(repo, 'refs/heads/no-such-branch') == 2

        where:
        kind | format | build
        'a clone' | 'reftable' | { it.initTaskWorkingRepo(it.tempDir, TASK) }
        'a linked worktree' | 'reftable' | {
            it.linked(it.initTaskWorkingRepo(it.tempDir, TASK))
        }
        'a detached HEAD' | 'reftable' | {
            it.detached(it.initTaskWorkingRepo(it.tempDir, TASK))
        }
        'a HEAD on a deleted branch' | 'reftable' | {
            it.unborn(it.initTaskWorkingRepo(it.tempDir, TASK))
        }
        'a fresh init' | 'reftable' | { it.fresh('reftable') }
        'a fresh bare init' | 'reftable' | { it.fresh('reftable', '--bare') }
        'a bare repository with refs' | 'reftable' | {
            it.addConvergedOrigin(it.initTaskWorkingRepo(it.tempDir, TASK), it.tempDir)
        }
        'a clone in the files format' | 'files' | {
            it.migrated(it.initTaskWorkingRepo(it.tempDir, TASK))
        }
        'a linked worktree in the files format' | 'files' | {
            it.linked(it.migrated(it.initTaskWorkingRepo(it.tempDir, TASK)))
        }
        'a fresh init in the files format' | 'files' | { it.fresh('files') }
        'a fresh bare init in the files format' | 'files' | {
            it.fresh('files', '--bare')
        }
    }

    def "FR12: git reports every ref as missing, its own HEAD included, when #kind, asked in a #place"() {
        given:
        def repo = initTaskWorkingRepo(tempDir, TASK)
        def asked = place == 'clone' ? repo : linked(repo)
        assert exists(asked, HEAD) == 0
        assert exists(asked, WITNESS) == 0
        assert listed(asked, TaskBranchRefs.HEAD_NAMESPACE) == HEAD

        when:
        damage.call(repo.resolve('.git'))

        then: 'the branch that exists is reported in the words of a missing one'
        exists(asked, HEAD) == 2
        exists(asked, WITNESS) == 2

        and: 'a listing of the branches prints nothing and exits 0, as if there were none'
        listed(asked, TaskBranchRefs.HEAD_NAMESPACE) == ''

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
            PLACES
        ].combinations().collect { it.flatten() }
    }

    // A fetch that ran before the read would give such a store a new list of tables. HEAD is not in it.
    def "FR12: a ref written into a store that lost its list of tables does not bring main-worktree/HEAD back"() {
        given:
        def repo = initTaskWorkingRepo(tempDir, TASK)
        def tip = currentHead(repo)
        RefTables.loseList(repo.resolve('.git'))

        when:
        gitOutput(repo, 'update-ref', TRACKING, tip)

        then:
        exists(repo, TRACKING) == 0
        exists(repo, HEAD) == 2
        exists(repo, WITNESS) == 2

        and: 'one namespace lists its new ref, and the other one still hides its branch'
        listed(repo, TaskBranchRefs.TRACKING_NAMESPACE) == TRACKING
        listed(repo, TaskBranchRefs.HEAD_NAMESPACE) == ''
    }

    // Why the witness is not the plain name: a linked worktree keeps a HEAD of its own elsewhere.
    def "FR12: the plain HEAD of a linked worktree still exists when its clone lost the list of tables"() {
        given:
        def repo = initTaskWorkingRepo(tempDir, TASK)
        def worktree = linked(repo)

        when:
        RefTables.loseList(repo.resolve('.git'))

        then:
        exists(worktree, 'HEAD') == 0
        exists(worktree, WITNESS) == 2
    }

    private int exists(Path repo, String ref) {
        gitExitCode(repo, 'show-ref', '--exists', ref)
    }

    /** What the listing of {@code TaskBranchLister} prints for {@code namespace}; it must exit 0. */
    private String listed(Path repo, String namespace) {
        gitOutput(repo, 'for-each-ref', '--format=%(refname)', namespace + '*')
    }

    private Path linked(Path repo) {
        def worktree = tempDir.resolve('linked')
        gitOutput(repo, 'worktree', 'add', '-q', '--detach', worktree.toString())
        worktree
    }

    private Path detached(Path repo) {
        gitOutput(repo, 'update-ref', '--no-deref', 'HEAD', currentHead(repo))
        repo
    }

    private Path unborn(Path repo) {
        gitOutput(repo, 'symbolic-ref', 'HEAD', 'refs/heads/gone')
        repo
    }

    private Path migrated(Path repo) {
        gitOutput(repo, 'refs', 'migrate', '--ref-format=files')
        repo
    }

    private Path fresh(String format, String... options) {
        def repo = tempDir.resolve('fresh')
        assert gitExitCode(tempDir, *([
            'init',
            '-q',
            '--ref-format=' + format
        ]+ options.toList() + repo.toString())) == 0
        repo
    }
}
