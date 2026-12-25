package com.github.oinsio.gnomish.adapter.law

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.LawBinding
import com.github.oinsio.gnomish.app.UsageException
import com.github.oinsio.gnomish.gitobjects.CommitRequest
import com.github.oinsio.gnomish.gitobjects.FixtureCommits
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.gitobjects.GitObjectsException
import com.github.oinsio.gnomish.gitobjects.GitObjectsFixture
import com.github.oinsio.gnomish.gitobjects.RefTables
import com.github.oinsio.gnomish.gitobjects.TreeEdit
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR11, M5, D12 of add-base-ref-resolution: the seam that turns the use-case layer's
 * {@link LawBinding} into an opened {@link LawSource}. Two things are pinned here and nowhere
 * else — which realization each shape opens, and that the revision is peeled exactly once into a
 * typed commit id, so the frozen law and the external-check pin guard name the same commit however
 * the repository's refs move afterwards.
 */
class LawSourcesSpec extends Specification implements GitObjectsFixture {

    private static final Map<String, String> TREE = [
        '.gnomish/instructions.md': 'Committed law.',
    ]

    private static final String NO_CHECKOUT =
    'working-tree law binding resolves no checkout; the external-check pin has no commit'

    @TempDir
    Path tempDir

    // FR11: a working-tree binding opens the working-tree realization at the binding's own law
    //     root, and reads a file that was never committed — the manual-run edit loop.
    // Scenario: pipeline/pipeline-config / Law has exactly two sources
    def "FR11: a working-tree binding reads uncommitted law from the repository's .gnomish directory"() {
        given:
        Path root = tempDir.resolve('clone')
        Files.createDirectories(root.resolve('.gnomish'))
        Files.writeString(root.resolve('.gnomish/instructions.md'), 'Uncommitted law.')
        def git = openGitObjects(checkedOutAtBase(seedBareRepo(tempDir, TREE)), tempDir)

        when:
        def bound = LawSources.open(LawBinding.workingTree(root), git)

        then:
        bound.source() instanceof WorkingTreeLawSource
        bound.source().read('instructions.md') == new LawSource.Text('Uncommitted law.')

        and: 'with no law commit resolved, the pin guard compares against the checkout, peeled once'
        bound.lawCommit() == git.resolveRef(GitObjects.HEAD).get()
    }

    // FR11, D12: an in-place workspace need not be a repository at all; the working tree is still
    //     law there, and the pin is simply absent — the guard fails a pinned check closed later.
    def "FR11: a working-tree binding over no repository reads its law and carries no pin"() {
        given:
        Path root = tempDir.resolve('workspace')
        Files.createDirectories(root.resolve('.gnomish'))
        Files.writeString(root.resolve('.gnomish/instructions.md'), 'Law without git.')
        def git = GitObjects.open(root.resolve('.git'), tempDir)

        when:
        def bound = LawSources.open(LawBinding.workingTree(root), git)

        then:
        bound.source().read('instructions.md') == new LawSource.Text('Law without git.')
        bound.lawCommit() == null
    }

    // FR11, M5: a revision binding reads out of git objects — the working tree plays no part — and
    //     hands back the very commit it read, so law and pin cannot drift apart.
    // Scenario: pipeline/pipeline-config / Law has exactly two sources
    def "FR11, M5: a revision binding reads committed law and pins the same commit"() {
        given: 'a bare repo whose law is committed, and a working tree saying something else'
        Path bare = seedBareRepo(tempDir, TREE)
        def git = openGitObjects(bare, tempDir)
        def sha = git.resolveRef('refs/heads/base').get()

        when:
        def bound = LawSources.open(LawBinding.atRevision(tempDir, 'refs/heads/base'), git)

        then:
        bound.source() instanceof GitObjectsLawSource
        bound.source().read('instructions.md') == new LawSource.Text('Committed law.')

        and: 'the pin is the peeled commit itself, not the ref name it was asked for'
        bound.lawCommit() == sha
    }

    // M5, D12: the revision is peeled once, at binding. Moving the clone's HEAD afterwards moves
    //     neither the law nor the pin — the double-resolve incident the typed id exists to prevent.
    // Scenario: pipeline/pipeline-config / Pin guard never re-resolves
    // Scenario: pipeline/pipeline-config / Law has exactly two sources
    def "M5, D12: moving the clone's HEAD after binding changes neither the law nor the pin"() {
        given: 'a clone checked out at the law commit'
        def git = openGitObjects(checkedOutAtBase(seedBareRepo(tempDir, TREE)), tempDir)
        def lawCommit = git.resolveRef(GitObjects.HEAD).get()
        def bound = LawSources.open(LawBinding.atRevision(tempDir, GitObjects.HEAD), git)

        when: 'HEAD moves on to a commit with different law'
        git.commit(FixtureCommits.request('refs/heads/base', Optional.of(lawCommit), lawCommit, [
            new TreeEdit.PutFile('.gnomish/instructions.md', 'Later law.'.getBytes(StandardCharsets.UTF_8))
        ], metadata()))
        assert git.resolveRef(GitObjects.HEAD).get() != lawCommit

        then: 'the bound law is still the commit that was peeled, and so is the pin'
        bound.source().read('instructions.md') == new LawSource.Text('Committed law.')
        bound.lawCommit() == lawCommit
    }

    // FR15, D12 (revised 2026-09-10): a commit binding is opened with NO resolution at all. Proven
    //     over a repository whose git directory has been made unreadable after the peel: a source
    //     that still ran a rev-parse would fail, and the law read itself still works because the
    //     objects were already located. The point is that a moved ref cannot answer a second
    //     lookup differently, because there is no second lookup.
    def "FR15: a commit binding opens the law with no resolution of its own"() {
        given: 'a repo whose base is peeled once'
        Path bare = seedBareRepo(tempDir, TREE)
        def git = openGitObjects(bare, tempDir)
        def lawCommit = git.resolveRef('refs/heads/base').get()

        when: 'the ref is then deleted outright — nothing is left for a resolution to find'
        gitOutput(bare, 'update-ref', '-d', 'refs/heads/base')
        def bound = LawSources.open(LawBinding.atCommit(tempDir, lawCommit), git)

        then:
        bound.source() instanceof GitObjectsLawSource
        bound.source().read('instructions.md') == new LawSource.Text('Committed law.')
        bound.lawCommit() == lawCommit
    }

    // FR11: a revision nothing resolves is an operator-visible refusal, never a silent fall back
    //     to the clone's checkout — that fall back is exactly what would hide an obsolete base.
    def "FR11: a revision that resolves to no commit refuses instead of falling back"() {
        given:
        def git = openGitObjects(seedBareRepo(tempDir, TREE), tempDir)

        when:
        LawSources.open(LawBinding.atRevision(tempDir, 'refs/heads/gone'), git)

        then:
        def e = thrown(UsageException)
        e.message.contains('refs/heads/gone')
        e.message.contains('cannot bind the pipeline law')
    }

    // FR12 of fix-torn-pair-read (design D11): a ref binding reads exactly the ref it names. `git
    //     rev-parse` searches other namespaces for a full name too, and would answer the tag's commit.
    def "FR12: a ref binding reads its own ref, and a tag called by that full name never stands in for it"() {
        given: 'the ref beside a tag that bears its full name and carries other law'
        Path bare = seedBareRepo(tempDir, TREE)
        def git = openGitObjects(bare, tempDir)
        def base = git.ref('refs/heads/base').get()
        git.commit(FixtureCommits.request('refs/tags/refs/heads/base', Optional.empty(), base, [
            new TreeEdit.PutFile('.gnomish/instructions.md', 'Law of the tag.'.getBytes(StandardCharsets.UTF_8))
        ], metadata()))

        when:
        def bound = LawSources.open(LawBinding.atRef(tempDir, 'refs/heads/base'), git)

        then:
        bound.source().read('instructions.md') == new LawSource.Text('Committed law.')
        bound.lawCommit() == base

        when: 'the ref is gone and only the tag is left'
        gitOutput(bare, 'update-ref', '-d', 'refs/heads/base')
        LawSources.open(LawBinding.atRef(tempDir, 'refs/heads/base'), git)

        then: 'the base resolves to no commit'
        def refused = thrown(UsageException)
        refused.message == "cannot bind the pipeline law: 'refs/heads/base' resolves to no commit in the factory" +
                " clone — the law of a task is read from its base's own commit, never from the clone's working tree"
    }

    // Scenario: git/git-task-persistence / A ref store that cannot be opened hides no ref
    def "FR12: a ref binding over a store git cannot open is refused with git's reason"() {
        given:
        Path bare = seedBareRepo(tempDir, TREE)
        def git = openGitObjects(bare, tempDir)
        RefTables.cutInHalf(bare)

        when:
        LawSources.open(LawBinding.atRef(tempDir, 'refs/heads/base'), git)

        then: 'it is not taken for a base that resolves to no commit'
        def refused = thrown(GitObjectsException)
        refused.message.startsWith('could not read refs/heads/base: git show-ref exited 1: ')
    }

    // Scenario: git/git-task-persistence / A tag named HEAD does not stand in for a missing checkout
    def "FR12: a working tree whose branch is gone carries no pin, and a tag called HEAD gives it none"() {
        given:
        Path bare = checkedOutAtBase(seedBareRepo(tempDir, TREE))
        def git = openGitObjects(bare, tempDir)
        gitOutput(bare, 'update-ref', 'refs/tags/HEAD', 'refs/heads/base')
        gitOutput(bare, 'update-ref', '-d', 'refs/heads/base')
        def logs = LogCaptureSupport.attach(LawSources, Level.DEBUG)

        when:
        def bound = LawSources.open(LawBinding.workingTree(tempDir), git)

        then:
        bound.source() instanceof WorkingTreeLawSource
        bound.lawCommit() == null
        logs.list*.level == [Level.DEBUG]
        logs.list*.formattedMessage == [NO_CHECKOUT]

        cleanup:
        logs.detach()
    }

    def "FR12: a working tree over #kind carries no pin, and says so at DEBUG"() {
        given:
        def logs = LogCaptureSupport.attach(LawSources, Level.DEBUG)

        when:
        def bound = LawSources.open(LawBinding.workingTree(tempDir), GitObjects.open(gitDir.call(this), tempDir))

        then:
        bound.lawCommit() == null
        logs.list*.level == [Level.DEBUG]
        logs.list*.formattedMessage == [NO_CHECKOUT]

        cleanup:
        logs.detach()

        where:
        kind | gitDir
        'a repository with no commit' | { s ->
            s.initBareRepo(s.tempDir, 'empty.git')
        }
        'a root with no git directory' | { s ->
            s.tempDir.resolve('workspace/.git')
        }
        'a root whose .git is a file, as in a linked worktree' | { s ->
            Files.writeString(s.tempDir.resolve('.git'), 'gitdir: elsewhere')
        }
    }

    // FR12 (design D11): the null pin says that no commit is checked out, which nobody established here.
    def "FR12: a working tree over a store git cannot read is refused with git's reason (#kind)"() {
        given:
        Path bare = checkedOutAtBase(seedBareRepo(tempDir, TREE))
        def git = openGitObjects(bare, tempDir)
        damage.call(bare)

        when:
        LawSources.open(LawBinding.workingTree(tempDir), git)

        then:
        def refused = thrown(GitObjectsException)
        refused.message.startsWith("could not read HEAD: git ${refusing} exited 128: ")

        where:
        kind | damage | refusing
        'it cannot be opened' | RefTables.&cutInHalf | 'symbolic-ref'
        'git takes it for an empty one' | RefTables.&loseList | 'show-ref'
    }

    // Scenario: git/git-task-persistence / A tag named HEAD does not stand in for a missing checkout
    def "FR12: the revision HEAD whose branch is gone resolves to no commit, and gives no law of a tag called HEAD"() {
        given: 'a tag called HEAD that carries other law'
        Path bare = checkedOutAtBase(seedBareRepo(tempDir, TREE))
        def git = openGitObjects(bare, tempDir)
        def base = git.ref('refs/heads/base').get()
        def tagged = git.commit(FixtureCommits.request('refs/tags/HEAD', Optional.empty(), base, [
            new TreeEdit.PutFile('.gnomish/instructions.md', 'Law of the tag.'.getBytes(StandardCharsets.UTF_8))
        ], metadata()))

        when:
        def bound = LawSources.open(LawBinding.atRevision(tempDir, GitObjects.HEAD), git)

        then: 'while the branch is there, it is the branch that is read'
        bound.lawCommit() == base
        bound.source().read('instructions.md') == new LawSource.Text('Committed law.')

        when: 'the branch is gone, and only the tag answers for the word'
        gitOutput(bare, 'update-ref', '-d', 'refs/heads/base')
        assert git.resolveRef(GitObjects.HEAD).get() == tagged
        LawSources.open(LawBinding.atRevision(tempDir, GitObjects.HEAD), git)

        then: 'the base resolves to no commit'
        def refused = thrown(UsageException)
        refused.message.startsWith("cannot bind the pipeline law: 'HEAD' resolves to no commit in the factory clone")
    }

    def "FR12: the revision HEAD over a store git cannot read is refused with git's reason (#kind)"() {
        given:
        Path bare = checkedOutAtBase(seedBareRepo(tempDir, TREE))
        def git = openGitObjects(bare, tempDir)
        damage.call(bare)

        when:
        LawSources.open(LawBinding.atRevision(tempDir, GitObjects.HEAD), git)

        then: 'it is not taken for a base that resolves to no commit'
        def refused = thrown(GitObjectsException)
        refused.message.startsWith("could not read HEAD: git ${refusing} exited 128: ")

        where:
        kind | damage | refusing
        'it cannot be opened' | RefTables.&cutInHalf | 'symbolic-ref'
        'git takes it for an empty one' | RefTables.&loseList | 'show-ref'
    }

    /** Points the bare repository's {@code HEAD} at {@code refs/heads/base}, as a clone's checkout would. */
    private Path checkedOutAtBase(Path bare) {
        gitOutput(bare, 'symbolic-ref', 'HEAD', 'refs/heads/base')
        bare
    }
}
