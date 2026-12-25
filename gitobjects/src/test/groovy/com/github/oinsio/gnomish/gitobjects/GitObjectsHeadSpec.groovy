package com.github.oinsio.gnomish.gitobjects

import com.github.oinsio.gnomish.subprocess.ProcessLaunch
import com.github.oinsio.gnomish.subprocess.ProcessSupervisor
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR12 of fix-torn-pair-read (design D11): {@link GitObjects#head} answers the checked-out commit,
 * that no commit is checked out, or that it could not be read. A real bare repository on the
 * reftable backend, under the cases that {@code RefLookupHeadSpec} of {@code :adapters:git} runs on
 * the other end of the pair. The answers no real repository gives are scripted in {@code
 * RefReadHeadSpec}.
 *
 * <p>No feature quotes git's words, because {@link GitExec} leaves git the operator's language.
 */
class GitObjectsHeadSpec extends Specification implements GitObjectsFixture {

    static final String BASE = 'refs/heads/base'
    static final String BRANCH = 'refs/heads/gnomish/T-1'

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
        gitOutput(bare, 'symbolic-ref', 'HEAD', BASE)
    }

    def "FR12: HEAD on a branch is the commit that branch is at"() {
        expect:
        git.head().get().hex() == base
    }

    // Scenario: git/git-task-persistence / A tag named HEAD does not stand in for a missing checkout
    def "FR12: HEAD on a deleted branch is no commit, whatever refs/tags/HEAD names"() {
        given:
        def tagged = tagCalledHead()
        gitOutput(bare, 'update-ref', '-d', BASE)
        assert gitOutput(bare, 'rev-parse', 'HEAD') == tagged: 'the tag does not stand in for HEAD to rev-parse'

        expect:
        git.head().isEmpty()
    }

    def "FR12: a detached HEAD is the commit it holds, and a tag called HEAD changes nothing"() {
        given:
        def held = childOfBase('held')
        tagCalledHead()
        gitOutput(bare, 'update-ref', '--no-deref', 'HEAD', held)

        expect:
        git.head().get().hex() == held
    }

    def "FR12: a repository with no commit yet has no commit checked out"() {
        given:
        def empty = initBareRepo(tempDir, 'empty.git')

        expect:
        openGitObjects(empty, tempDir).head().isEmpty()
    }

    def "FR12: HEAD on a ref outside refs/heads is read by that ref's full name"() {
        given:
        def held = childOfBase('held')
        tagCalledHead()
        gitOutput(bare, 'update-ref', 'refs/remotes/origin/x', held)

        when:
        gitOutput(bare, 'symbolic-ref', 'HEAD', 'refs/remotes/origin/x')

        then:
        git.head().get().hex() == held

        when:
        gitOutput(bare, 'symbolic-ref', 'HEAD', 'refs/remotes/origin/gone')

        then:
        git.head().isEmpty()
    }

    // Scenario: git/git-task-persistence / A ref store that cannot be opened hides no ref
    def "FR12: a store cut in half is unavailable with git's reason, never a repository with no commit"() {
        given:
        RefTables.cutInHalf(bare)

        when:
        git.head()

        then:
        def refused = thrown(GitObjectsException)
        refused.class == GitObjectsException
        refused.message =~ /^could not read HEAD: git symbolic-ref exited 128: \S/
    }

    // Git takes such a store for an empty one, so symbolic-ref exits 1, as for a detached HEAD.
    // Scenario: git/git-task-persistence / A ref store that cannot be opened hides no ref
    def "FR12: a store git takes for an empty one is unavailable, never a detached HEAD, when #kind"() {
        given:
        damage.call(bare)
        def asked = new GitExec(bare, 'git', new ProcessSupervisor(), ProcessLaunch.grouped())
                .run([
                    'symbolic-ref',
                    '--quiet',
                    'HEAD'
                ])
        assert asked.exitCode() == 1
        assert asked.stderr().empty

        when:
        git.head()

        then:
        def refused = thrown(GitObjectsException)
        refused.class == GitObjectsException
        refused.message =~ /^could not read HEAD: git show-ref exited 128: \S/

        where:
        kind | damage
        'the list of its tables is gone' | RefTables.&loseList
        'the list of its tables is empty' | RefTables.&emptyList
        'its directory is gone' | RefTables.&loseDirectory
    }

    def "FR12: a HEAD detached at a commit the repository does not hold is unavailable"() {
        given:
        def lost = childOfBase('lost')
        gitOutput(bare, 'update-ref', '--no-deref', 'HEAD', lost)
        Files.delete(bare.resolve('objects').resolve(lost.take(2)).resolve(lost.drop(2)))

        when:
        git.head()

        then:
        def refused = thrown(GitObjectsException)
        refused.message =~ /^could not read HEAD: git show-ref exited 128: \S/
    }

    def "FR12: HEAD on a branch whose commit the repository lost is unavailable"() {
        given:
        def lost = childOfBase('lost')
        gitOutput(bare, 'update-ref', BRANCH, lost)
        gitOutput(bare, 'symbolic-ref', 'HEAD', BRANCH)
        Files.delete(bare.resolve('objects').resolve(lost.take(2)).resolve(lost.drop(2)))

        when:
        git.head()

        then:
        def refused = thrown(GitObjectsException)
        refused.message.startsWith("could not read ${BRANCH}: ")
        refused.message.contains('the ref exists and does not resolve')
    }

    def "FR12: a directory that holds no repository is unavailable"() {
        when:
        openGitObjects(Files.createDirectories(tempDir.resolve('plain')), tempDir).head()

        then:
        def refused = thrown(GitObjectsException)
        refused.class == GitObjectsException
        refused.message.startsWith('could not read HEAD: git symbolic-ref exited 128: ')
    }

    private String tagCalledHead() {
        def tagged = childOfBase('tagged')
        gitOutput(bare, 'update-ref', 'refs/tags/HEAD', tagged)
        tagged
    }

    /** A commit of its own above the base, named by no ref. */
    private String childOfBase(String subject) {
        def written = new GitExec(bare, 'git', new ProcessSupervisor(), ProcessLaunch.grouped()).run(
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
}
