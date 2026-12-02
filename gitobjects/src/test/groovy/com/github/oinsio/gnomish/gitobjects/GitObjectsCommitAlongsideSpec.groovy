package com.github.oinsio.gnomish.gitobjects

import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR13 of tighten-spec-contract (design D13, amended 2026-10-13); FR19 of
 * harden-verification-integrity (design D23): a lifecycle commit and the factory register land in
 * one ref transaction, each under its own expected value — both refs name the new commit, or
 * neither moved — so no kill and no refused precondition can leave a factory closing commit above
 * the register, and no writer that lost its reading of the register can move it.
 */
class GitObjectsCommitAlongsideSpec extends Specification implements GitObjectsFixture {

    private static final String BRANCH = 'refs/heads/gnomish/t1'

    private static final String REGISTER = 'refs/gnomish-factory/t1'

    @TempDir
    Path tempDir

    // Scenario: git/git-task-persistence / The register follows every closing commit
    def "FR13: a created branch and its register name the new commit together"() {
        given:
        def bare = seedBareRepo(tempDir, ['src/App.java': 'class App {}'])
        def git = openGitObjects(bare, tempDir)
        def base = git.resolveRef('refs/heads/base').get()

        when:
        def created = git.commit(request(Optional.empty(), base, 'v1', Optional.empty()))

        then:
        git.resolveRef(BRANCH).get() == created
        git.resolveRef(REGISTER).get() == created
    }

    def "FR13: an advanced branch moves its register with it"() {
        given:
        def bare = seedBareRepo(tempDir, ['src/App.java': 'class App {}'])
        def git = openGitObjects(bare, tempDir)
        def base = git.resolveRef('refs/heads/base').get()
        def first = git.commit(request(Optional.empty(), base, 'v1', Optional.empty()))

        when:
        def second = git.commit(request(Optional.of(first), first, 'v2', Optional.of(first)))

        then:
        git.resolveRef(BRANCH).get() == second
        git.resolveRef(REGISTER).get() == second
    }

    def "FR13, FR19: a refused precondition moves neither ref — #why"() {
        given:
        def bare = seedBareRepo(tempDir, ['src/App.java': 'class App {}'])
        def git = openGitObjects(bare, tempDir)
        def base = git.resolveRef('refs/heads/base').get()
        def first = git.commit(request(Optional.empty(), base, 'v1', Optional.empty()))

        when:
        git.commit(request(tip.call(first, base), first, 'v2', register.call(first, base)))

        then:
        thrown(StaleTipException)
        git.resolveRef(BRANCH).get() == first
        git.resolveRef(REGISTER).get() == first

        where:
        why | tip | register
        'the tip moved' | { ObjectId f, ObjectId o ->
            Optional.of(o)
        } | { ObjectId f, ObjectId o ->
            Optional.of(f)
        }
        'the branch exists already' | { ObjectId f, ObjectId o ->
            Optional.empty()
        } | { ObjectId f, ObjectId o ->
            Optional.of(f)
        }
        'the register moved' | { ObjectId f, ObjectId o ->
            Optional.of(f)
        } | { ObjectId f, ObjectId o ->
            Optional.of(o)
        }
        'the register exists already' | { ObjectId f, ObjectId o ->
            Optional.of(f)
        } | { ObjectId f, ObjectId o ->
            Optional.empty()
        }
    }

    def "a blank or missing ref to move alongside is refused, and so is the branch itself"() {
        given:
        def base = ObjectId.of('a' * 40)

        when:
        new CommitRequest.Alongside(' ', Optional.empty())

        then:
        thrown(IllegalArgumentException)

        when:
        new CommitRequest.Alongside(REGISTER, null)

        then:
        thrown(IllegalArgumentException)

        when:
        new CommitRequest(BRANCH, Optional.empty(), base, [], metadata(), (CommitRequest.Alongside) null)

        then:
        thrown(IllegalArgumentException)

        when:
        new CommitRequest(BRANCH, Optional.empty(), base, [], metadata(),
        new CommitRequest.Alongside(BRANCH, Optional.empty()))

        then:
        thrown(IllegalArgumentException)
    }

    private CommitRequest request(
            Optional<ObjectId> expectedTip, ObjectId parent, String content, Optional<ObjectId> registered) {
        new CommitRequest(BRANCH, expectedTip, parent, [
            new TreeEdit.PutFile('.gnomish-task/task.json', content.bytes)
        ], metadata(), new CommitRequest.Alongside(REGISTER, registered))
    }
}
