package com.github.oinsio.gnomish.gitobjects

import com.github.oinsio.gnomish.subprocess.ProcessLaunch
import com.github.oinsio.gnomish.subprocess.ProcessSupervisor
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR17 of harden-verification-integrity (design D21): the salvage commit is built on a tree the
 * factory already merged, with the register its only parent — so a request may name the tree its
 * commit starts from, and everything else about it (the parent, the compare-and-swap, the ref moved
 * alongside, the edits) stays as for a request on the parent's tree.
 */
class GitObjectsCommitOnTreeSpec extends Specification implements GitObjectsFixture {

    private static final String BRANCH = 'refs/heads/gnomish/t1'

    private static final String REGISTER = 'refs/gnomish-factory/t1'

    @TempDir
    Path tempDir

    def "FR17: a commit on a given tree carries that tree, with the parent its only parent"() {
        given: 'a tree that is not the parent\'s'
        def bare = seedBareRepo(tempDir, ['src/App.java': 'class App {}'])
        def git = openGitObjects(bare, tempDir)
        def base = git.resolveRef('refs/heads/base').get()
        def other = git.commit(FixtureCommits.request('refs/heads/other', Optional.empty(), base, [
            new TreeEdit.PutFile('merged.txt', 'merged'.bytes)
        ], metadata()))
        def exec = new GitExec(bare, 'git', new ProcessSupervisor(), ProcessLaunch.grouped())
        def otherTree = ObjectId.of(exec.run([
            'rev-parse',
            other.hex() + '^{tree}'
        ]).stdoutText().strip())

        when:
        def created = git.commit(new CommitRequest(BRANCH, Optional.empty(), base, [
            new TreeEdit.PutFile('edited.txt', 'edit'.bytes)
        ], metadata(), new CommitRequest.Alongside(REGISTER, Optional.empty())).onTree(otherTree))

        then: 'the tree is the given one with the edit over it, the parent the request\'s, the register moved too'
        new String(git.readBlob(created, 'merged.txt', 1024)) == 'merged'
        new String(git.readBlob(created, 'edited.txt', 1024)) == 'edit'
        git.resolveRef(created.hex() + '^1').get() == base
        git.resolveRef(created.hex() + '^2').isEmpty()
        git.resolveRef(REGISTER).get() == created
    }

    def "FR17: a missing starting tree is refused at construction"() {
        when:
        new CommitRequest(BRANCH, Optional.empty(), ObjectId.of('a' * 40), [], metadata(),
        new CommitRequest.Alongside(REGISTER, Optional.empty()), null)

        then:
        thrown(IllegalArgumentException)
    }
}
