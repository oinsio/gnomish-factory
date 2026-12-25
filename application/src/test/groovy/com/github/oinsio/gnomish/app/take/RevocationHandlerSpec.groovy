package com.github.oinsio.gnomish.app.take

import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.adapter.git.WorktreeSalvage
import com.github.oinsio.gnomish.app.TaskGitFixture
import com.github.oinsio.gnomish.app.port.git.GitSalvageFailedException
import com.github.oinsio.gnomish.app.port.git.TaskBranchGit
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR15, D2 of add-tracker-port: the revocation salvage protocol run once
 * RevocationDetectedException has propagated out of engine.run — salvage the interrupted round's
 * leftovers, best-effort push, post a "work stopped" note, release the claim, and never touch the
 * tracker's logical state via park/recordAbort/finish. WorktreeSalvage and the branch-push port are final
 * adapter classes (no mocking) so this spec drives them for real against a bare-git-repo fixture,
 * mirroring WorktreeSalvageSpec/BranchPushSpec, and mocks only the Tracker port.
 */
class RevocationHandlerSpec extends Specification implements BareGitRepoFixture {

    @TempDir
    Path tempDir

    private static final TaskRef REF = new TaskRef('PROJ-1')
    private static final TaskState STATE = StartStates.at('implement')
    private static final String BRANCH = 'gnomish/PROJ-1'

    def runner = new GitProcessRunner()
    Path repo
    Path bareRepo
    Tracker tracker = Mock()
    WorktreeSalvage worktreeSalvage
    TaskBranchGit branchPush
    RevocationHandler handler

    def setup() {
        repo = initTaskWorkingRepo(tempDir, 'PROJ-1')

        bareRepo = initBareRepo(tempDir, 'origin.git')
        addRemote(repo, 'origin', bareRepo.toString())
        runner.run(repo, 'push', 'origin', "${BRANCH}:${BRANCH}")

        worktreeSalvage = new WorktreeSalvage(runner, repo, ClaimEpochSource.NONE)
        def git = TaskGitFixture.real(runner)
        branchPush = git.branches()
        handler = new RevocationHandler(tracker, git.worktrees(), branchPush)
    }

    // Scenario: tracker/tracker-take / Revocation is a runner result, not an engine outcome
    def "handle salvages leftovers, pushes, posts a note, releases, and returns Revoked"() {
        given: 'an interrupted round left an uncommitted leftover in the worktree'
        Files.writeString(repo.resolve('leftover.txt'), 'half-done work')
        def tipBefore = currentHead(repo)

        when:
        def result = handler.handle(REF, 'PROJ-1', STATE, repo, 'task closed')

        then: 'the leftover was salvage-committed'
        currentHead(repo) != tipBefore
        runner.run(repo, 'log', '-1', '--format=%s').stdout().forParsing().trim() == 'gnomish: salvage'
        !worktreeSalvage.hasLeftovers()

        and: 'the branch was pushed to origin, up to the salvage commit, its factory register with it (FR13 of tighten-spec-contract)'
        runner.run(bareRepo, 'rev-parse', BRANCH).stdout().forParsing().trim() == currentHead(repo)
        runner.run(bareRepo, 'rev-parse', 'refs/gnomish-factory/PROJ-1').stdout().forParsing().trim() == currentHead(repo)

        and: 'a stop note is posted and the claim is released'
        1 * tracker.postNote(REF, { String note ->
            note.contains('task closed') && note.contains('salvage-committed')
        })
        1 * tracker.release(REF)

        and: 'state-changing tracker methods are never called'
        0 * tracker.park(*_)
        0 * tracker.recordAbort(*_)
        0 * tracker.finish(*_)

        and: 'the result carries the final state and the posted note'
        result instanceof TakeResult.Revoked
        result.finalState() == STATE
        result.note().contains('task closed')
    }

    def "handle is clean on an already-clean worktree: no salvage commit, still pushes and reports"() {
        given:
        def tipBefore = currentHead(repo)

        when:
        def result = handler.handle(REF, 'PROJ-1', STATE, repo, 'claim held by another instance')

        then: 'no salvage commit landed'
        currentHead(repo) == tipBefore

        and:
        1 * tracker.postNote(REF, _)
        1 * tracker.release(REF)
        result instanceof TakeResult.Revoked
    }

    def "a salvage failure propagates and the rest of the protocol never runs"() {
        given: 'a leftover, plus the git index lock already held by another process — salvage fails'
        Files.writeString(repo.resolve('leftover.txt'), 'stale')
        new File(repo.toFile(), '.git/index.lock').text = 'held by another process'

        when:
        handler.handle(REF, 'PROJ-1', STATE, repo, 'task closed')

        then:
        thrown(GitSalvageFailedException)
        0 * tracker.postNote(*_)
        0 * tracker.release(*_)
    }
}
