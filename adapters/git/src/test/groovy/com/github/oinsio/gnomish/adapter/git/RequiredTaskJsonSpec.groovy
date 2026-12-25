package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.RegisteredCloneFixture
import com.github.oinsio.gnomish.app.port.git.GitTaskRepositoryException
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR2 of fix-envelope-medium, FR5 of harden-logging-observability: a required envelope read that
 * git refuses reports git's own reason, so an unborn {@code HEAD} or a broken object is not
 * reported to the operator as a plain "the tip carries no task.json".
 */
class RequiredTaskJsonSpec extends Specification implements BareGitRepoFixture, RegisteredBranchFixture {

    @TempDir
    Path tempDir

    def runner = new GitProcessRunner()
    Path cloneDir
    GitTaskRepository repository

    def setup() {
        cloneDir = initWorkingRepo(tempDir, 'clone')
        new File(cloneDir.toFile(), 'a.txt').text = 'first'
        runner.run(cloneDir, 'add', 'a.txt')
        runner.run(cloneDir, '-c', 'user.email=a@b.c', '-c', 'user.name=a', 'commit', '-m', 'init')
        repository = new GitTaskRepository(
                runner, RegisteredCloneFixture.registered(tempDir.resolve('home'), cloneDir), ClaimEpochSource.NONE, new VirtualClock())
    }

    def "a lifecycle rewrite on a tip with no envelope reports git's own diagnosis, not just its absence"() {
        given: 'a task branch whose tip was never given a .gnomish-task/ envelope'
        runner.run(cloneDir, 'branch', 'gnomish/PROJ-9', 'HEAD')
        runner.run(cloneDir, 'update-ref', 'refs/gnomish-factory/PROJ-9', 'HEAD')

        when:
        repository.apply('PROJ-9', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Completed(StartStates.at('implement'), FinalContextFixture.ANY)), TrackerWrite.OWED))

        then: 'the failure names the task, the path and the exit code'
        def e = thrown(GitTaskRepositoryException)
        e.message.contains('PROJ-9')
        e.message.contains('.gnomish-task/task.json')
        e.message.contains('git show exited 128')

        and: "git's own words survive into the operator's line: only they name the commit that was read"
        e.message.contains(registeredId(cloneDir, 'PROJ-9'))
    }

    // FR8 of fix-torn-pair-read (design D7): no registered commit, so nothing to restore and no
    //     document to rewrite. The write fails and leaves the branch where it was.
    def "FR8: #write on a branch with no register fails and lands nothing"() {
        given:
        runner.run(cloneDir, 'branch', 'gnomish/PROJ-9', 'HEAD')

        when:
        call(repository)

        then:
        def e = thrown(GitTaskRepositoryException)
        e.message.contains('PROJ-9')
        e.message.contains('the clone holds no factory register of the task')
        gitOutput(cloneDir, 'rev-parse', 'refs/heads/gnomish/PROJ-9') == currentHead(cloneDir)
        registeredId(cloneDir, 'PROJ-9') == null

        where:
        write | call
        'a lifecycle write' | {
            it.apply('PROJ-9', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Completed(StartStates.at('implement'), FinalContextFixture.ANY)), TrackerWrite.OWED))
        }
        'a terminal-write receipt' | { it.confirmTerminalWrite('PROJ-9') }
    }
}
