package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.gitobjects.ObjectId
import com.github.oinsio.gnomish.gitobjects.TreeEdit
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR6 of fix-torn-pair-read (design D5): a lifecycle write returns the commit it wrote, so a caller
 * that reports the commit does not read the branch again to learn it. On a real clone.
 */
class TaskLifecycleCommitWriterSpec extends Specification implements BareGitRepoFixture {

    static final String TASK = 'T-1'
    static final String HEAD = TaskBranchRefs.head(TASK)
    static final String REGISTER = FactoryRegisterRefs.of(TASK).name()
    static final Instant NOW = Instant.parse('2026-12-22T00:00:00Z')

    @TempDir
    Path tempDir

    GitProcessRunner runner = new GitProcessRunner()

    Path repo

    GitObjects objects

    def setup() {
        repo = initTaskWorkingRepo(tempDir, TASK)
        objects = GitObjects.open(repo.resolve('.git'), tempDir.toAbsolutePath())
    }

    /** The register at the first commit, and one commit of the gnome above it. */
    private FactoryRegisterRead.RegisterReading pairWithARangeAbove() {
        assert runner.run(repo, 'update-ref', REGISTER, currentHead(repo)).exitCode() == 0
        commit(repo, 'b.txt', 'second')
        LifecycleRange.read(runner, repo, TASK, TaskLifecycleEvent.ADMITTED)
    }

    def "FR6: the returned id is the commit the branch and the register both name after a write of #event"() {
        given:
        def reading = pairWithARangeAbove()
        def judged = event == TaskLifecycleEvent.ABORTED
                ? JudgedRange.refused(reading)
                : new LifecycleRange(runner, repo).judged(TASK, event, reading).judged()
        def writer = new TaskLifecycleCommitWriter(
                objects, TaskLifecycleCommitWriter.FACTORY_IDENTITY, NOW, ClaimEpochSource.NONE)

        when:
        def written = writer.commit(TASK, [
            new TreeEdit.PutFile('c.txt', 'c'.bytes)
        ], event, new LifecycleRange.Closing(reading, judged))

        then: 'both refs name the returned commit, and it stands on the tip of the reading'
        written?.hex() == gitOutput(repo, 'rev-parse', HEAD)
        written.hex() == gitOutput(repo, 'rev-parse', REGISTER)
        gitOutput(repo, 'rev-parse', written.hex() + '^') == reading.tip()

        where:
        event << [
            TaskLifecycleEvent.COMPLETED,
            TaskLifecycleEvent.ADMITTED,
            TaskLifecycleEvent.ABORTED
        ]
    }

    def "FR6: the returned id of a branch's first closing commit is the commit both refs name"() {
        given: 'a task that has neither ref yet'
        def base = ObjectId.of(currentHead(repo))
        def writer = new TaskLifecycleCommitWriter(
                objects, TaskLifecycleCommitWriter.FACTORY_IDENTITY, NOW, ClaimEpochSource.NONE)

        when:
        def written = writer.create('T-2', base, [], TaskLifecycleEvent.STARTED)

        then:
        written?.hex() == gitOutput(repo, 'rev-parse', TaskBranchRefs.head('T-2'))
        written.hex() == gitOutput(repo, 'rev-parse', FactoryRegisterRefs.of('T-2').name())
    }
}
