package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper
import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.CheckResult
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.Verdict
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.Severity
import com.github.oinsio.gnomish.gitobjects.CommitIdentity
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR15 of fix-egress-denial-channel on the bare-object lifecycle writer of the container medium
 * ({@link GitObjectsTaskRepository} through {@code TaskLifecycleCommitWriter.putTaskAndState}): a
 * resumed commit renders {@code state.json} from the state the task run kept, which the write read
 * at the registered commit, so a recorded state whose check carries a denial keeps it, under the
 * check. A decision opens a visit with the stage's attempts reset, so it keeps no attempt to judge
 * (design D17 of model-task-run-aggregate).
 */
class GitObjectsCheckDenialsLifecycleSpec extends Specification implements BareGitRepoFixture {

    private static final BasePin PIN = new BasePin('base', BaseRefKind.BRANCH, BaseRule.EXPLICIT_ARGUMENT)
    private static final Denial CHECK_DENIAL = new Denial(
    new Finding('egress denied: paste.example.com:443', 'paste.example.com:443/upload', null),
    new DenialIdentity('0123456789abcdef0123456789abcdef', '4'))
    private static final Denial ROUND_DENIAL = Denial.unidentified(new Finding('egress denied: gnome.example:443', null, null))

    @TempDir
    Path tempDir

    Path bareDir
    GitObjectsTaskRepository repository

    def setup() {
        Path work = initWorkingRepo(tempDir, 'seed-work')
        Files.writeString(work.resolve('a.txt'), 'first')
        commitAll(work, 'init')
        bareDir = initBareRepo(tempDir, 'origin.git')
        addRemote(work, 'origin', bareDir.toString())
        gitOutput(work, 'push', 'origin', 'HEAD:refs/heads/base')
        def gitObjects = GitObjects.open(bareDir, Files.createDirectories(tempDir.resolve('index')))
        repository = new GitObjectsTaskRepository(gitObjects, new GitProcessRunner(), bareDir,
                new CommitIdentity('gnomish-factory', 'gnomish-factory@localhost'),
                Clock.fixed(Instant.ofEpochSecond(1_700_000_000L), ZoneOffset.UTC), ClaimEpochSource.NONE)
        repository.createTask(new TaskContext('PROJ-1', UntrustedText.tracker('Fix'), UntrustedText.tracker('Body'), []),
        TaskStart.commit(bareDir, 'refs/heads/base'), PIN, stateWithCheckDenial())
    }

    private static TaskState stateWithCheckDenial() {
        def check = new CheckResult(new CheckRef(0, UntrustedText.factory('command:fetch')),
                new Verdict.Fail([
                    new Finding('red', null, null)
                ]), Duration.ofMillis(5), Severity.BLOCKING, [CHECK_DENIAL])
        def record = AttemptRecords.of(0, AttemptRecord.Result.QUALITY_FAILURE, Instant.parse('2026-12-13T09:00:00Z'),
                [check], ExecutorUsage.none(), [ROUND_DENIAL], Stop.none())
        StartStates.at('implement').recordQualityFailure(record, ExecutorVersions.none())
    }

    private TaskState tipState() {
        StateJsonMapper.fromDto(StateJsonMapper.readDto(UntrustedText.branchDocument(
                        gitOutput(bareDir, 'show', 'refs/heads/gnomish/PROJ-1:.gnomish-task/state.json'))))
    }

    // FR15: the bare-object lifecycle writer keeps a check's denials under the check
    def "FR15: a bare-object #transition over a recorded state whose check carries a denial keeps it under the check"() {
        given: 'a parked task, so the resumed commit has an outcome to consume'
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Paused(StartStates.at('implement'), FinalContextFixture.ANY,
                'implement')), TrackerWrite.OWED))

        when:
        write(repository, stateWithCheckDenial())

        then:
        tipState().attempts().last().checkResults()*.denials() == [[CHECK_DENIAL]]
        tipState().attempts().last().denials() == [ROUND_DENIAL]

        where:
        transition | write
        'resumed commit' | { GitObjectsTaskRepository r, TaskState s ->
            r.apply('PROJ-1', new RunCommand.ReturnWithoutReply())
        }
    }
}
