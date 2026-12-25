package com.github.oinsio.gnomish.gitobjects

import com.github.oinsio.gnomish.subprocess.ProcessLaunch
import com.github.oinsio.gnomish.subprocess.ProcessSupervisor
import com.github.oinsio.gnomish.subprocess.StdinSource
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR12 of fix-torn-pair-read (design D11): {@link GitObjects#ref} answers the commit of a ref, that
 * the ref is absent, or that it could not be read, and "absent" only after git reported the ref as
 * missing. A real bare repository on the reftable backend, under the damaged-store cases that
 * {@code RefLookupSpec} of {@code :adapters:git} runs on the other end of the pair. The answers no
 * real repository gives are scripted in {@code RefReadSpec}.
 *
 * <p>No feature quotes git's words, because {@link GitExec} leaves git the operator's language.
 */
class GitObjectsRefSpec extends Specification implements GitObjectsFixture {

    static final String BASE = 'refs/heads/base'
    static final String REF = 'refs/heads/gnomish/T-1'

    @TempDir
    Path tempDir

    Path bare
    GitObjects git
    String base

    def setup() {
        bare = seedBareRepo(tempDir, ['a.txt': 'content'])
        git = openGitObjects(bare, tempDir)
        base = gitOutput(bare, 'rev-parse', BASE)
        assert gitOutput(bare, 'rev-parse', '--show-ref-format') == 'reftable'
    }

    // Scenario: git/git-task-persistence / A missing ref is absent
    def "FR12: a ref that a sound store does not hold is absent, and one it holds is its commit"() {
        expect:
        git.ref(REF).isEmpty()
        git.ref(BASE).get().hex() == base
    }

    def "FR12: an annotated tag is read as the commit it peels to"() {
        given:
        gitOutput(bare, '-c', 'user.name=g', '-c', 'user.email=g@b.c', 'tag', '-a', '-m', 'release', 'v1', base)

        expect:
        gitOutput(bare, 'rev-parse', 'refs/tags/v1') != base
        git.ref('refs/tags/v1').get().hex() == base
    }

    // `git rev-parse` searches other namespaces for a full name too, and would answer the tag's id.
    // Scenario: git/git-task-persistence / A tag of the same name does not stand in for a missing ref
    def "FR12: a tag called by the full name of a missing ref does not stand in for it"() {
        given: 'the tag names a commit of its own'
        gitOutput(bare, 'tag', REF, childOfBase('tagged'))

        expect:
        git.ref(REF).isEmpty()

        when: 'the ref exists beside the tag'
        gitOutput(bare, 'update-ref', REF, base)

        then: 'its own commit is read'
        git.ref(REF).get().hex() == base
    }

    // Scenario: git/git-task-persistence / A ref store that cannot be opened hides no ref
    def "FR12: a store cut in half is unavailable with git's reason, for a ref it held and for one it did not"() {
        given:
        RefTables.cutInHalf(bare)

        when:
        git.ref(ref)

        then:
        def refused = thrown(GitObjectsException)
        refused.class == GitObjectsException
        (refused.message - "could not read ${ref}: git show-ref exited 1: ") =~ /^error: \S/

        where:
        ref << [BASE, REF]
    }

    // Git takes such a store for an empty one and calls every ref of it missing.
    // Scenario: git/git-task-persistence / A ref store that cannot be opened hides no ref
    def "FR12: a ref that exists is unavailable, never absent, when #kind, asked over the #place"() {
        given: 'a linked worktree has a git dir of its own, outside the store'
        gitOutput(bare, 'worktree', 'add', '-q', '--detach', tempDir.resolve('linked').toString(), base)
        def asked = place == 'repository' ? git : openGitObjects(bare.resolve('worktrees/linked'), tempDir)
        assert asked.ref(BASE).get().hex() == base
        assert asked.ref(REF).isEmpty()
        damage.call(bare)

        when:
        asked.ref(BASE)

        then:
        def refused = thrown(GitObjectsException)
        refused.class == GitObjectsException
        refused.message.startsWith("could not read ${BASE}: git show-ref exited 2: git reports the ref as missing, but main-worktree/HEAD cannot be read either")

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
            ['repository', 'worktree']
        ].combinations().collect { it.flatten() }
    }

    // A pass over the store stops at such a block without a message (the table of design D1).
    def "FR12: a ref behind a damaged block #block is read"() {
        given: 'refs that sort before the one asked for, enough to fill several blocks'
        gitOutput(bare, 'update-ref', REF, base)
        def filler = (1000..<1800).collect {
            "create refs/heads/gnomish/!${it} ${base}\n"
        }.join('')
        assert exec(ProcessLaunch.grouped()).run(['update-ref', '--stdin'], filler.bytes, [:], -1).exitCode() == 0
        gitOutput(bare, 'pack-refs', '--all')
        RefTables.damageBlock(bare, block)
        assert exec(ProcessLaunch.grouped()).run(['show-ref', REF]).exitCode() == 1: 'the damage does not stop a pass over the store'

        expect:
        git.ref(REF).get().hex() == base

        where:
        block << [0, 1]
    }

    // Scenario: git/git-task-persistence / A ref that exists and does not resolve is not absent
    def "FR12: a ref that names an object the repository does not hold is unavailable"() {
        given:
        def lost = childOfBase('lost')
        gitOutput(bare, 'update-ref', REF, lost)
        Files.delete(bare.resolve('objects').resolve(lost.take(2)).resolve(lost.drop(2)))

        when:
        git.ref(REF)

        then:
        def refused = thrown(GitObjectsException)
        refused.message.contains('the ref exists and does not resolve')
        refused.message.contains(lost)
    }

    def "FR12: a symbolic ref to nothing exists and is unavailable"() {
        given:
        gitOutput(bare, 'symbolic-ref', REF, 'refs/heads/nowhere')

        when:
        git.ref(REF)

        then:
        def refused = thrown(GitObjectsException)
        refused.message.contains('the ref exists and does not resolve')
    }

    def "FR12: a ref that names no commit is unavailable, with git's own words"() {
        given:
        gitOutput(bare, 'update-ref', 'refs/tags/tree', gitOutput(bare, 'rev-parse', BASE + '^{tree}'))

        when:
        git.ref('refs/tags/tree')

        then:
        def refused = thrown(GitObjectsException)
        refused.message =~ /^could not read refs\/tags\/tree: git rev-parse exited \d+: what it names does not peel to a commit\. \S/
    }

    // Scenario: git/git-task-persistence / A ref created during the read is read
    def "FR12: a ref created after the first read failed is read"() {
        given: 'a writer that creates the ref once the first git process has ended'
        int launched = 0
        ProcessLaunch racing = { ProcessBuilder builder, StdinSource stdin ->
            if (++launched == 2) {
                gitOutput(bare, 'update-ref', REF, base)
            }
            ProcessLaunch.grouped().start(builder, stdin)
        } as ProcessLaunch

        when:
        def answer = new GitObjects(exec(racing), indexDir(tempDir)).ref(REF)

        then:
        launched == 4
        answer.get().hex() == base
    }

    def "FR12: a directory that is no repository is unavailable"() {
        given:
        def plain = Files.createDirectories(tempDir.resolve('plain'))

        when:
        openGitObjects(plain, tempDir).ref(REF)

        then:
        def refused = thrown(GitObjectsException)
        refused.message.startsWith("could not read ${REF}: git show-ref exited 128: ")
        refused.message.contains(plain.toString())
    }

    /** A commit of its own above the base, named by no ref. */
    private String childOfBase(String subject) {
        def written = exec(ProcessLaunch.grouped()).run(
                [
                    'commit-tree',
                    base + '^{tree}',
                    '-p',
                    base
                ], subject.bytes,
                [GIT_AUTHOR_NAME: 'g', GIT_AUTHOR_EMAIL: 'g@b.c', GIT_COMMITTER_NAME: 'g', GIT_COMMITTER_EMAIL: 'g@b.c'], -1)
        assert written.exitCode() == 0: written.stderr()
        written.stdoutText().trim()
    }

    private GitExec exec(ProcessLaunch launch) {
        new GitExec(bare, 'git', new ProcessSupervisor(), launch)
    }
}
