package com.github.oinsio.gnomish.adapter.git

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException
import com.github.oinsio.gnomish.subprocess.Termination
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR2, FR12 of fix-torn-pair-read (design D11): the read of one ref answers that the ref is
 * present, that it is absent, or that it could not be read, and "absent" only after git reported
 * the ref as missing. The repositories are real and on the reftable backend. Answers that no real
 * repository can be asked for are scripted over the runner's port.
 */
class RefLookupSpec extends Specification implements RefStoreDamageFixture {

    static final String TASK = 'T-1'
    static final String HEAD = TaskBranchRefs.head(TASK)
    static final String REF = FactoryRegisterRefs.of(TASK).name()
    static final Path CLONE = Path.of('/clone')
    static final String ID = 'a' * 40
    static final String SHOWN = "${ID} ${REF}\n"
    static final GitCommandResult HELD = GitCommandResult.of(0, SHOWN, '')
    static final GitCommandResult UNRESOLVED = GitCommandResult.of(128, '', 'fatal: not a valid ref')
    static final List<String> VERIFY = ['show-ref', '--verify', REF]
    static final List<String> ASK = ['show-ref', '--exists', REF]
    static final List<String> PEEL = [
        'rev-parse',
        '--verify',
        '--quiet',
        '--end-of-options',
        ID + '^{commit}'
    ]
    static final String PEELED = 'b' * 40
    static final GitCommandResult EXISTS = GitCommandResult.of(0, '', '')

    static final Map<String, Closure> READS = [
        present: { RefLookup refs, Path repo, String ref ->
            refs.present(repo, ref)
        },
        id: { RefLookup refs, Path repo, String ref -> refs.id(repo, ref) },
        commit: { RefLookup refs, Path repo, String ref ->
            refs.commit(repo, ref)
        }
    ]

    @TempDir
    Path tempDir

    // Scenario: git/git-task-persistence / A missing ref is absent
    def "FR12: a ref that a sound store does not hold is absent, asked in a #place"() {
        given:
        def repo = locate(place)
        def refs = new RefLookup(new GitProcessRunner())
        def logs = LogCaptureSupport.attach(GitProcessRunner)

        when:
        def answers = [
            refs.present(repo, REF),
            refs.id(repo, REF),
            refs.commit(repo, REF)
        ]
        def reported = logs.list.findAll {
            it.level.isGreaterOrEqual(Level.INFO)
        }

        then:
        answers == [
            false,
            Optional.empty(),
            Optional.empty()
        ]

        and: 'the error line git prints beside its exit 2 reaches no log'
        new GitProcessRunner().run(repo, 'show-ref', '--exists', REF).stderr().forParsing().contains('reference does not exist')
        reported.empty

        cleanup:
        logs.detach()

        where:
        place << [
            'clone',
            'worktree',
            'bare repository'
        ]
    }

    def "FR12: a ref that the store holds is present, asked in a #place"() {
        given:
        def repo = locate(place)
        def held = gitOutput(repo, 'rev-parse', HEAD)
        gitOutput(repo, 'update-ref', REF, held)
        def refs = new RefLookup(new GitProcessRunner())

        expect:
        gitOutput(repo, 'rev-parse', '--show-ref-format', '--is-bare-repository').readLines() ==
                [
                    'reftable',
                    "${place == 'bare repository'}".toString()
                ]
        refs.present(repo, REF)
        refs.id(repo, REF).get() == held
        refs.commit(repo, REF).get() == held

        where:
        place << [
            'clone',
            'worktree',
            'bare repository'
        ]
    }

    def "FR12: the id is what the ref holds, and the commit is what an annotated tag peels to"() {
        given:
        def repo = initTaskWorkingRepo(tempDir, TASK)
        gitOutput(repo, '-c', 'user.name=g', '-c', 'user.email=g@b.c', 'tag', '-a', '-m', 'release', 'v1')
        def refs = new RefLookup(new GitProcessRunner())

        expect:
        refs.id(repo, 'refs/tags/v1').get() == gitOutput(repo, 'rev-parse', 'refs/tags/v1')
        refs.commit(repo, 'refs/tags/v1').get() == currentHead(repo)
        refs.id(repo, 'refs/tags/v1') != refs.commit(repo, 'refs/tags/v1')
    }

    // `git rev-parse` searches other namespaces for a full name too, and would answer the tag's id.
    // Scenario: git/git-task-persistence / A tag of the same name does not stand in for a missing ref
    def "FR12: a tag called #ref does not stand in for that ref to #read"() {
        given: 'the ref is missing, and a tag on another commit carries its full name'
        def repo = initTaskWorkingRepo(tempDir, 'T-2')
        def tagged = plumbCommit(repo, currentHead(repo), 'tagged')
        gitOutput(repo, 'tag', ref, tagged)
        def refs = new RefLookup(new GitProcessRunner())

        expect:
        !refs.present(repo, ref)
        READS[read].call(refs, repo, ref) == Optional.empty()

        when: 'the ref exists beside the tag'
        def held = currentHead(repo)
        gitOutput(repo, 'update-ref', ref, held)

        then: 'its own commit is read'
        READS[read].call(refs, repo, ref).get() == held

        where:
        [read, ref] << [['id', 'commit'], [HEAD, REF]].combinations()
    }

    // Scenario: git/git-task-persistence / A ref store that cannot be opened hides no ref
    def "FR12: a store cut in half is unavailable to #read, never a task without a branch"() {
        given:
        def repo = initTaskWorkingRepo(tempDir, TASK)
        assert gitOutput(repo, 'rev-parse', '--show-ref-format') == 'reftable'
        cutRefTablesInHalf(repo)

        when:
        READS[read].call(new RefLookup(new GitProcessRunner()), repo, HEAD)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains(HEAD)
        refused.message.contains('git show-ref exited 1 ')
        refused.message.contains('failed to look up reference')

        where:
        read << READS.keySet()
    }

    // `show-ref <name>` stops its pass at such a block without a message (the table of design D1).
    def "FR12: a ref behind a damaged block #block is read"() {
        given:
        def repo = initTaskWorkingRepo(tempDir, TASK)
        def held = currentHead(repo)
        gitOutput(repo, 'update-ref', REF, held)
        damageRefBlockBefore(repo, REF, block)
        assert gitExitCode(repo, 'show-ref', REF) == 1: 'the damage does not stop a pass over the store'
        def refs = new RefLookup(new GitProcessRunner())

        expect:
        refs.present(repo, REF)
        refs.id(repo, REF).get() == held
        refs.commit(repo, REF).get() == held

        where:
        block << [0, 1]
    }

    // Scenario: git/git-task-persistence / A ref that exists and does not resolve is not absent
    def "FR12: a ref that names an object the clone does not hold is unavailable to #read"() {
        given:
        def repo = initTaskWorkingRepo(tempDir, TASK)
        loseCommitOf(repo, REF)
        def refs = new RefLookup(new GitProcessRunner())

        expect: 'the ref is there'
        refs.present(repo, REF)

        when:
        READS[read].call(refs, repo, REF)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains('the ref exists and does not resolve')
        refused.message.contains('bad ref ' + REF)

        where:
        read << ['id', 'commit']
    }

    def "FR12: a symbolic ref to nothing exists and is unavailable to #read"() {
        given:
        def repo = initTaskWorkingRepo(tempDir, TASK)
        gitOutput(repo, 'symbolic-ref', REF, 'refs/heads/nowhere')
        def refs = new RefLookup(new GitProcessRunner())

        expect:
        refs.present(repo, REF)

        when:
        READS[read].call(refs, repo, REF)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains('the ref exists and does not resolve')

        where:
        read << ['id', 'commit']
    }

    def "FR12: a ref that names no commit is unavailable to commit, with git's own words"() {
        given:
        def repo = initTaskWorkingRepo(tempDir, TASK)
        def tree = gitOutput(repo, 'rev-parse', 'HEAD^{tree}')
        gitOutput(repo, 'update-ref', REF, tree)
        def refs = new RefLookup(new GitProcessRunner())

        expect: 'the id is read, whatever object it names'
        refs.id(repo, REF).get() == tree

        when:
        refs.commit(repo, REF)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains('expected commit type')
    }

    // Scenario: git/git-task-persistence / A ref created during the read is read
    def "FR12: a ref created after the failed read of its #read is read"() {
        given:
        def repo = initTaskWorkingRepo(tempDir, TASK)
        def held = currentHead(repo)
        def racing = ActsAfterGitCall.first(new GitProcessRunner()) {
            gitOutput(repo, 'update-ref', REF, held)
        }

        when:
        def answer = READS[read].call(new RefLookup(racing), repo, REF)

        then:
        racing.hasActed()
        answer.get() == held

        where:
        read << ['id', 'commit']
    }

    def "FR12: a directory that is no repository is unavailable to #read"() {
        given:
        def plain = Files.createDirectories(tempDir.resolve('plain'))

        when:
        READS[read].call(new RefLookup(new GitProcessRunner()), plain, REF)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains('git show-ref exited 128 ')
        refused.message.contains('not a git repository')

        where:
        read << READS.keySet()
    }

    def "FR12: #read of a ref that resolves asks git exactly #argvs"() {
        given:
        def git = new ScriptedGit().answer(VERIFY, HELD).answer(['rev-parse'], 0, "${PEELED}\n")

        when:
        def answer = READS[read].call(new RefLookup(git), CLONE, REF)

        then: 'the peeling read is given the id, never the name'
        answer.get() == expected
        git.calls()*.argv == argvs
        git.calls()*.cwd.toSet() == [CLONE].toSet()

        where:
        read | expected | argvs
        'id' | ID | [VERIFY]
        'commit' | PEELED | [VERIFY, PEEL]
    }

    def "FR12: a ref that git first refused to show and then called existing is read once more"() {
        given:
        def git = new ScriptedGit().answers(VERIFY, UNRESOLVED, HELD).answer(ASK, EXISTS)

        when:
        def answer = new RefLookup(git).id(CLONE, REF)

        then:
        answer.get() == ID
        git.calls()*.argv == [VERIFY, ASK, VERIFY]
    }

    def "FR12: a ref that exists and still does not resolve is refused by #read after one repeat"() {
        given:
        def git = new ScriptedGit()
                .answers(VERIFY, UNRESOLVED, GitCommandResult.of(128, '', 'fatal: broken twice'))
                .answer(ASK, EXISTS)

        when:
        READS[read].call(new RefLookup(git), CLONE, REF)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains('git show-ref exited 128 ')
        refused.message.contains('the ref exists and does not resolve')
        refused.message.contains('broken twice')
        git.calls()*.argv == [VERIFY, ASK, VERIFY]

        where:
        read << ['id', 'commit']
    }

    def "FR12: an exit #exit of the existence question is unavailable to #read, with git's words"() {
        given:
        def git = new ScriptedGit().answer(VERIFY, UNRESOLVED).answer(ASK, exit, '', 'error: store broken')

        when:
        READS[read].call(new RefLookup(git), CLONE, REF)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains("git show-ref exited ${exit} ")
        refused.message.contains('store broken')

        where:
        [read, exit] << [READS.keySet(), [1, 3, 128]].combinations()
    }

    def "FR12: an id that does not peel is unavailable, and the ref is not read again: exit #exit"() {
        given:
        def git = new ScriptedGit().answer(VERIFY, HELD).answer(PEEL, exit, printed, 'error: no commit there')

        when:
        new RefLookup(git).commit(CLONE, REF)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains(REF)
        refused.message.contains("git rev-parse exited ${exit} ")
        refused.message.contains('no commit there')
        git.calls()*.argv == [VERIFY, PEEL]

        where:
        exit | printed
        1 | ''
        128 | ''
        0 | ''
        0 | ID.drop(1)
    }

    // The cut-off answers carry what a whole one would, so only the termination tells them apart.
    def "FR12: #read is unavailable when its call number #calls was cut off (#ended)"() {
        given:
        def cut = GitCommandResult.of(exit, printed, '', ended)
        def git = new ScriptedGit()
        script.call(git, cut)

        when:
        READS[read].call(new RefLookup(git), CLONE, REF)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains(ended.name())
        git.calls().size() == calls

        where:
        read | calls | ended | exit | printed | script
        'present' | 1 | Termination.INTERRUPTED | 2 | '' | { g, c ->
            g.answer(ASK, c)
        }
        'id' | 1 | Termination.INTERRUPTED | 0 | SHOWN | { g, c ->
            g.answer(VERIFY, c)
        }
        'id' | 2 | Termination.TIMED_OUT | 2 | '' | { g, c ->
            g.answer(VERIFY, UNRESOLVED).answer(ASK, c)
        }
        'id' | 3 | Termination.INTERRUPTED | 0 | SHOWN | { g, c ->
            g.answers(VERIFY, UNRESOLVED, c).answer(ASK, EXISTS)
        }
        'commit' | 1 | Termination.TIMED_OUT | 0 | SHOWN | { g, c ->
            g.answer(VERIFY, c)
        }
        'commit' | 2 | Termination.INTERRUPTED | 0 | ID | { g, c ->
            g.answer(VERIFY, HELD).answer(PEEL, c)
        }
    }

    def "NFR-S1: a zero exit that printed #kind is refused at the #reading reading"() {
        given:
        def malformed = GitCommandResult.of(0, printed, '')
        def git = new ScriptedGit()
                .answers(VERIFY, *(reading == 'first' ? [malformed] : [UNRESOLVED, malformed]))
                .answer(ASK, EXISTS)

        when:
        new RefLookup(git).id(CLONE, REF)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains('git show-ref exited 0 ')

        where:
        [reading, [kind, printed]] << [
            ['first', 'second'],
            [
                ['nothing', ''],
                ['a short id', SHOWN.drop(1)],
                ['an id alone', "${ID}\n"],
                [
                    'another name',
                    "${ID} refs/heads/other\n"
                ],
                [
                    'a name that only ends like it',
                    "${ID} refs/tags/${REF}\n"
                ],
                [
                    'a cut name',
                    SHOWN.take(SHOWN.size() - 2)
                ],
                ['two lines', SHOWN + SHOWN],
                [
                    'a line above it',
                    "warning\n${SHOWN}"
                ]
            ]
        ].combinations()
    }

    def "FR12: '#name' is no full ref name and is refused by #read before git is asked"() {
        given:
        def git = new ScriptedGit()

        when:
        READS[read].call(new RefLookup(git), CLONE, name)

        then:
        def refused = thrown(IllegalArgumentException)
        refused.message.contains(name)
        git.calls().empty

        where:
        [read, name] << [
            READS.keySet(),
            [
                'gnomish/T-1',
                'HEAD',
                'heads/refs/x',
                'refs',
                '-refs/x',
                ID
            ]
        ].combinations()
    }

    /** The clone itself, a linked worktree of it, or its bare origin. */
    private Path locate(String place) {
        def repo = initTaskWorkingRepo(tempDir, TASK)
        switch (place) {
            case 'worktree':
                def worktree = tempDir.resolve('linked')
                gitOutput(repo, 'worktree', 'add', '-q', '--detach', worktree.toString())
                return worktree
            case 'bare repository':
                return addConvergedOrigin(repo, tempDir)
            default:
                return repo
        }
    }
}
