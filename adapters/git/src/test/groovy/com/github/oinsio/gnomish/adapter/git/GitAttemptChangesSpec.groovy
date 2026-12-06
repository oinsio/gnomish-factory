package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.agent.AnswerFileReading
import com.github.oinsio.gnomish.app.port.agent.RoundClose
import com.github.oinsio.gnomish.app.port.git.AttemptChanges
import com.github.oinsio.gnomish.app.port.git.AttemptRange
import com.github.oinsio.gnomish.app.port.git.CurrentRound
import com.github.oinsio.gnomish.app.port.git.PendingVerification
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.verification.ChangeKind
import com.github.oinsio.gnomish.domain.verification.ChangedPath
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.gitobjects.ObjectId
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR3, FR4, NFR-R2 of harden-verification-integrity (design D2 as amended 2026-12-04, D8 rows "Task
 * base read" and {@code AttemptChangesSource}): the run's attempt changes are read over the round
 * cell's closed round — its snapshot commit is the attempt, the task base is read from {@code
 * task.json} at that commit — on a real bare origin, in the clone of either branch medium: the host's
 * clone, whose linked worktree the snapshot is committed in, and a factory clone the attempt is
 * fetched into. A fresh round and a resumed one reach the same range by the same read of the cell; a
 * read that cannot be made is an answer, never an empty list.
 */
class GitAttemptChangesSpec extends Specification implements BareGitRepoFixture {

    static final String TASK = 'PROJ-1'
    static final String BRANCH = 'gnomish/' + TASK
    static final RoundToken TOKEN = RoundToken.of('0a1b2c')

    @TempDir
    Path tempDir

    final GitProcessRunner runner = new GitProcessRunner()
    Path clone
    Path worktree
    String base

    def setup() {
        clone = initWorkingRepo(tempDir, 'clone')
        commit(clone, 'seed.txt', 'seed\n')
        commit(clone, 'keep.txt', 'a\nb\n')
        base = gitOutput(clone, 'rev-parse', 'HEAD')
        def context = new TaskContext(TASK, UntrustedText.tracker('T'), UntrustedText.tracker('B'), [])
        new GitObjectsTaskRepository(GitObjects.open(clone.resolve('.git'), Files.createDirectories(tempDir.resolve('index'))),
                runner, clone, new VirtualClock(Instant.parse('2026-01-01T00:00:00Z')), ClaimEpochSource.NONE, DenialCursorSource.NONE)
                .createTask(context, TaskStart.commit(clone, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD),
                TaskState.atStageStart('build'))
        addConvergedOrigin(clone, tempDir)
        worktree = tempDir.resolve('worktree')
        gitOutput(clone, 'worktree', 'add', worktree.toString(), BRANCH)
    }

    /** The gnome's work, committed in the task worktree as the snapshot would carry it: the attempt commit. */
    private String attempt() {
        Files.writeString(worktree.resolve('keep.txt'), 'a\nc\nd\n')
        Files.writeString(worktree.resolve('output.txt'), 'done\n')
        Files.delete(worktree.resolve('seed.txt'))
        commitAll(worktree, 'gnome work')
        gitOutput(worktree, 'rev-parse', 'HEAD')
    }

    /** A factory clone of origin the attempt reaches by a fetch, as the harvest lands it in a container run. */
    private Path factoryClone(String attempt) {
        assert runner.run(worktree, 'push', 'origin', "HEAD:refs/heads/${BRANCH}").exitCode() == 0
        def origin = gitOutput(clone, 'remote', 'get-url', 'origin')
        def factory = seedClone(tempDir, origin, tempDir.resolve('factory'))
        assert fetchFromOrigin(factory, "refs/heads/${BRANCH}:refs/remotes/origin/${BRANCH}").exitCode() == 0
        assert gitOutput(factory, 'rev-parse', "refs/remotes/origin/${BRANCH}") == attempt
        factory
    }

    private static CurrentRound fresh(String attempt) {
        def cell = new CurrentRound()
        cell.open(TOKEN)
        cell.snapshotted(attempt, RoundClose.VERIFIABLE)
        cell
    }

    private static CurrentRound resumed(String attempt) {
        def cell = new CurrentRound()
        cell.restore(new PendingVerification(attempt, 'build', 0, TOKEN, RoundClose.VERIFIABLE, new AnswerFileReading.Absent(),
                attempt, [attempt]))
        cell
    }

    private Path cloneOf(String medium, String attempt) {
        medium == 'host' ? clone : factoryClone(attempt)
    }

    def "FR3, FR4: the attempt's changes over its range, on the #medium medium, #route"() {
        given:
        def attempt = attempt()
        def source = GitAttemptChanges.in(runner, cloneOf(medium, attempt)).changes(cell(attempt))

        when:
        def changes = source.current()

        then: 'the range runs from the recorded task base to the cell\'s attempt'
        changes instanceof AttemptChanges.Listed
        def listed = changes as AttemptChanges.Listed
        listed.range() == new AttemptRange(ObjectId.of(base), ObjectId.of(attempt))

        and: 'every changed path with its kind, the factory envelope left out of the paths and the count'
        listed.paths() as Set == [
            new ChangedPath('keep.txt', ChangeKind.MODIFIED),
            new ChangedPath('output.txt', ChangeKind.ADDED),
            new ChangedPath('seed.txt', ChangeKind.DELETED),
        ] as Set
        listed.changedLines() == 2 + 1 + 1 + 1

        and: 'nothing is cached: a second read equals the first'
        source.current() == changes

        where:
        medium | route | cell
        'host' | 'fresh' | { String a -> fresh(a) }
        'host' | 'after resume' | { String a -> resumed(a) }
        'container' | 'fresh' | { String a -> fresh(a) }
        'container' | 'after resume' | { String a -> resumed(a) }
    }

    def "FR3: the host decoration hands its clone, read through its own runner"() {
        given:
        def attempt = attempt()
        def hostRounds = new GitHostRounds(runner, new VirtualClock(), ClaimEpochSource.NONE)

        when:
        def changes = hostRounds.attemptClone(clone).changes(fresh(attempt)).current()

        then:
        changes instanceof AttemptChanges.Listed
        (changes as AttemptChanges.Listed).range() == new AttemptRange(ObjectId.of(base), ObjectId.of(attempt))
    }

    def "NFR-R2: a round with no attempt commit in the cell answers unreadable, never an empty list"() {
        given:
        def cell = new CurrentRound()
        cell.open(TOKEN)

        expect:
        GitAttemptChanges.in(runner, clone).changes(cell).current() instanceof AttemptChanges.Unreadable
    }

    def "NFR-R2: an attempt whose envelope carries no task.json answers unreadable"() {
        expect: 'the task base itself carries no envelope and is not the cleanup commit'
        def changes = GitAttemptChanges.in(runner, clone).changes(fresh(base)).current()
        changes instanceof AttemptChanges.Unreadable
        (changes as AttemptChanges.Unreadable).reason().contains(base)
    }

    def "NFR-R2: a malformed task.json answers unreadable: #why"() {
        given:
        Files.writeString(worktree.resolve('.gnomish-task/task.json'), content)
        commitAll(worktree, 'broken record')
        def attempt = gitOutput(worktree, 'rev-parse', 'HEAD')

        expect:
        GitAttemptChanges.in(runner, clone).changes(fresh(attempt)).current() instanceof AttemptChanges.Unreadable

        where:
        why | content
        'not JSON' | '{not json'
        'a base that is no object id' | taskJson('main')
        'an unsupported version' | taskJson('b' * 40).replace('"version":1', '"version":99')
        'a base git cannot read' | taskJson('0' * 40)
    }

    private static String taskJson(String baseCommit) {
        '{"version":1,"taskId":"PROJ-1","title":"T","body":"B","createdAt":"2026-07-18T09:00:00Z",' +
                '"baseCommit":"' + baseCommit + '","decisions":[]}'
    }
}
