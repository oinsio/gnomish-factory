package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.RegisteredCloneFixture
import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.git.OperatorAdmission
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleStore
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.*
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.PassPipelines
import com.github.oinsio.gnomish.domain.engine.fake.Replies
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

/**
 * One task branch in a real clone of a bare {@code origin}, on one medium — the host adapter
 * ({@link GitTaskRepository}, a task worktree) or the container adapter ({@link
 * GitObjectsTaskRepository}, bare objects) — and every lifecycle write the factory makes on it, each
 * through the real adapter's own entry point. {@link LifecycleAnchorIdentitySpec} names a write and
 * the state it needs by method name; the state methods bring the branch to where the write is legal,
 * the write methods make it once.
 */
class LifecycleEventWrites implements BareGitRepoFixture {

    static final String TASK = 'PROJ-1'
    static final String HEAD = 'refs/heads/gnomish/' + TASK
    static final BasePin PIN = new BasePin('base', BaseRefKind.BRANCH, BaseRule.EXPLICIT_ARGUMENT)
    static final Position.AwaitingApproval GATE = new Position.AwaitingApproval('implement')
    static final TaskState START = StartStates.at('implement')

    final Path clone
    final TaskLifecycleStore repository

    LifecycleEventWrites(Path tempDir, String medium) {
        Path seed = initWorkingRepo(tempDir, 'seed')
        Files.writeString(seed.resolve('a.txt'), 'first')
        commitAll(seed, 'init')
        Path origin = initBareRepo(tempDir, 'origin.git')
        addRemote(seed, 'origin', origin.toString())
        gitOutput(seed, 'push', 'origin', 'HEAD:refs/heads/base')
        clone = tempDir.resolve('factory-clone')
        seedClone(tempDir, origin.toString(), clone)
        repository = medium == 'host'
                ? new GitTaskRepository(new GitProcessRunner(), RegisteredCloneFixture.registered(tempDir.resolve('home'), clone),
                ClaimEpochSource.NONE, new VirtualClock())
                : new GitObjectsTaskRepository(
                GitObjects.open(clone.resolve('.git'), Files.createDirectories(tempDir.resolve('index'))),
                new GitProcessRunner(), clone, new VirtualClock(), ClaimEpochSource.NONE)
    }

    /** The subject of the commit at the task branch's tip. */
    String tipSubject() {
        gitOutput(clone, 'log', '-1', '--format=%s', HEAD)
    }

    // The states a write needs

    void nothing() {}

    void escalated() {
        create()
        escalate()
    }

    void completed() {
        create()
        complete()
    }

    void createGated() {
        create(gated())
    }

    void paused() {
        createGated()
        pause()
    }

    /** A parked tip with an operator's commit on top, the same tree, as a pushed foreign range lands. */
    void foreignRange() {
        escalated()
        def tip = gitOutput(clone, 'rev-parse', HEAD)
        def foreign = gitOutput(clone, '-c', 'user.name=operator', '-c', 'user.email=op@example.com',
                'commit-tree', '--no-gpg-sign', '-p', tip, '-m', 'operator work', "${tip}^{tree}")
        gitOutput(clone, 'update-ref', HEAD, foreign, tip)
    }

    // The writes, one lifecycle commit each

    void create(TaskState initial = START) {
        repository.createTask(new TaskContext(TASK, UntrustedText.tracker('t'), UntrustedText.tracker('b'), []),
        TaskStart.commit(clone, 'refs/remotes/origin/base'), PIN, initial)
    }

    void returnWithReply() {
        repository.apply(TASK, Replies.returned(new Decision('proceed', 'implement', 'operator', Instant.EPOCH, DecisionScope.TASK), RuleFreeLaw.DEFINITION))
    }

    void approve() {
        repository.apply(TASK, new RunCommand.Approve(GATE, PassPipelines.auto('implement', 'verify')))
    }

    void complete() {
        record(new TaskOutcome.Completed(START, FinalContextFixture.ANY))
    }

    void pause() {
        record(new TaskOutcome.Paused(gated(), FinalContextFixture.ANY, 'implement'))
    }

    void escalate() {
        record(new TaskOutcome.Escalated(START, FinalContextFixture.ANY, new EscalationReport.AttemptsExhausted(1)))
    }

    void abort() {
        record(new TaskOutcome.Aborted(START, FinalContextFixture.ANY, new AttemptKey(TASK, 'implement', 0),
                UntrustedText.subprocess('boom')))
    }

    void admit() {
        def admission = new GitOperatorAdmission(new GitProcessRunner(), new VirtualClock()).admit(clone, TASK)
        assert admission instanceof OperatorAdmission.Admitted
    }

    void finishCleanup() {
        repository.finishCleanup(TASK)
    }

    void confirmTerminalWrite() {
        repository.confirmTerminalWrite(TASK)
    }

    void appendDenials() {
        (repository as GitObjectsTaskRepository).append(TASK, [
            new Denial(new Finding('egress denied: paste.example.com:443', 'paste.example.com:443/upload', null),
            new DenialIdentity('0123456789abcdef0123456789abcdef', '7'))
        ])
    }

    private void record(TaskOutcome outcome) {
        repository.apply(TASK, new RunCommand.End(RecordedOutcome.of(outcome), TrackerWrite.OWED))
    }

    /** The state a passing {@code manual} round leaves: at the gate, its passing round recorded. */
    private static TaskState gated() {
        new TaskState(GATE, StageVisit.first(), 0, [
            AttemptRecords.of(0, AttemptRecord.Result.PASSED, Instant.EPOCH, [], ExecutorUsage.none(), [], Stop.none())
            .inVisit(StageVisit.first().number())
        ], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0)
    }
}
