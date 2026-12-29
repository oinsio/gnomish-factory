package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.adapter.agent.ResumeVerificationStageExecutor
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.EnvironmentAttemptPersistence
import com.github.oinsio.gnomish.adapter.git.GitObjectsTaskRepository
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.adapter.git.LocalBoxEnvironment
import com.github.oinsio.gnomish.adapter.git.RoundBox
import com.github.oinsio.gnomish.adapter.git.SandboxRoundEnvironmentSource
import com.github.oinsio.gnomish.adapter.git.SnapshotTipCheck
import com.github.oinsio.gnomish.adapter.git.TaskStart
import com.github.oinsio.gnomish.adapter.law.PipelineLaw
import com.github.oinsio.gnomish.app.git.TaskIdSanitizer
import com.github.oinsio.gnomish.app.port.git.CurrentRound
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.Replies
import com.github.oinsio.gnomish.domain.engine.fake.RoundStates
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.sandbox.AdapterBinding
import com.github.oinsio.gnomish.sandbox.BindingNames
import com.github.oinsio.gnomish.sandbox.CapabilityPassport
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist
import com.github.oinsio.gnomish.testfixtures.TestLaws
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.Optional
import spock.lang.Specification
import spock.lang.TempDir

/**
 * Identity spec of design D10 of make-checkpoint-gate-durable (D7, row {@code RoundToken.of}): the
 * component specs each prove one link (mint, subject, parse, restore, carve-out); only a flow over a
 * bare origin and the real adapters proves the round token is one value through all of them.
 *
 * <p>The gnome is the fake agent's {@code decision-needed} scenario under the real the {@code claude} entry's stage half ({@link
 * ClaudeStageFixture}) and {@link SandboxRoundEnvironmentSource}; the box is {@link LocalBoxEnvironment}
 * (real clone, in-box commits, harvest — no daemon). Every frozen state is pushed to origin first,
 * and the pickup is another instance's fresh clone of it.
 *
 * <p>FR13, FR15, M5 of make-checkpoint-gate-durable.
 */
class RoundTokenIdentitySpec extends Specification implements BareGitRepoFixture {

    static final String TASK = FakeAgentSupport.defaultTaskContext().taskId()
    static final String BRANCH = TaskIdSanitizer.branchName(TASK)
    static final String REGISTER = 'refs/gnomish-factory/' + TaskIdSanitizer.sanitize(TASK)
    static final PipelineLaw LAW = PipelineLaw.ofContent(['instructions.md': 'Do the thing.'])

    @TempDir
    Path tempDir

    def runner = new GitProcessRunner()
    Path origin
    Path clone
    StageExecutor.Request request

    def setup() {
        clone = initWorkingRepo(tempDir, 'clone')
        commit(clone, 'seed.txt', 'seed')
        // Converged on purpose: the subject is the round's identity, not base resolution.
        origin = addConvergedOrigin(clone, tempDir)
        repositoryOver(clone).createTask(FakeAgentSupport.defaultTaskContext(), TaskStart.commit(clone, 'HEAD'),
                TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('build'))
        request = FakeAgentSupport.requestFor(Files.createDirectories(tempDir.resolve('workspace')))
    }

    // FR13, FR15, M5: the request's file name, the snapshot subject and the open tip are one token;
    //     after the answer the next round is handed a path the tip does not hold
    // Scenario: git/git-task-persistence / The request is named by its round
    def "live: a round that asked names one token three times, and the answered round's path is not reused"() {
        given: 'a round source over a box, sharing the run\'s round cell with the persistence'
        def rounds = new CurrentRound()
        def box = new LocalBoxEnvironment(clone, Files.createDirectories(tempDir.resolve('box')))
        def source = roundSource(box, rounds)
        String openedOn = tip(clone)

        when: 'the gnome asks, the round closes, and the engine persists it'
        def result = agentOver(source).execute(request)
        String snapshot = tip(clone)
        persistRound(box, clone, rounds)
        push(clone)

        then: 'the open tip, the snapshot subject and the request\'s file name are one value'
        result.answer() instanceof ExecutionResult.DecisionRequest
        gitOutput(clone, 'rev-parse', snapshot + '^') == openedOn
        subjectOf(origin, snapshot) == "gnomish: snapshot build#0 ${openedOn}".toString()
        requestsIn(origin, snapshot) == [requestPath(openedOn)]

        when: 'the operator answers — the stage restarts at attempt 0, the asking round\'s key'
        def repository = repositoryOver(clone)
        repository.apply(TASK, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(StartStates.at('build'), FinalContextFixture.ANY,
                new EscalationReport.DecisionNeeded(result.answer().question(), ConsultOptions.ofGnome(result.answer().options())))), TrackerWrite.OWED))
        repository.apply(TASK, Replies.returned(new Decision('refactor', null, null, null, DecisionScope.TASK), RuleFreeLaw.DEFINITION))
        push(clone)
        String answered = tip(origin)
        def next = source.openRound(request)

        then: 'the next round is handed its own token\'s path, which the tip does not hold, and reads nothing'
        next.answerFilePath().toString() == requestPath(answered)
        answered != openedOn
        gitExitCode(origin, 'cat-file', '-e', "${answered}:${next.answerFilePath()}") != 0
        next.environment().readFile(next.answerFilePath().toString(), 1).isEmpty()
    }

    // FR15, M5: a kill between the snapshot and the state commit — another instance's pickup
    //     restores the round from the snapshot's record, and its state commit lands on it
    // Scenario: git/git-task-persistence / A resumed round is checked against its recorded token
    def "resumed: the pickup's state commit lands, judged by the token the snapshot recorded"() {
        given: 'a round that asked, its snapshot pushed, killed before its state commit'
        def box = new LocalBoxEnvironment(clone, Files.createDirectories(tempDir.resolve('box')))
        String openedOn = tip(clone)
        agentOver(roundSource(box, new CurrentRound())).execute(request)
        String snapshot = tip(clone)
        // The snapshot reaches origin with its register, in one atomic push — as the attempt
        // delivery an external check asks for carries it (design D13 of tighten-spec-contract).
        assert runner.run(clone, 'push', '--atomic', 'origin', "refs/heads/${BRANCH}:refs/heads/${BRANCH}",
        "${REGISTER}:${REGISTER}").exitCode() == 0

        and: 'another instance clones origin; its run has a fresh cell and a fresh box'
        Path pickupClone = seedClone(tempDir, origin.toString(), tempDir.resolve('pickup'))
        // The task branch as a local ref, not checked out — harvest fast-forwards it, as in a factory
        // clone — and the register beside it, as the touchpoint fetch lands it.
        gitOutput(pickupClone, 'branch', BRANCH, "refs/remotes/origin/${BRANCH}")
        fetchFromOrigin(pickupClone, "${REGISTER}:${REGISTER}")
        def rounds = new CurrentRound()
        def pickupBox = new LocalBoxEnvironment(pickupClone, Files.createDirectories(tempDir.resolve('pickup-box')))
        pickupBox.materialize(BRANCH, null)
        def pending = new SnapshotTipCheck(runner, pickupClone).inspect(TASK).get()
        def noAgent = { StageExecutor.Request r ->
            throw new AssertionError('a pending verification runs no agent round')
        } as StageExecutor

        when: 'the pickup re-verifies without an agent round and persists, as the engine does'
        rounds.restore(pending)
        def result = new ResumeVerificationStageExecutor(noAgent, pending).execute(request)
        persistRound(pickupBox, pickupClone, rounds)

        then: 'the request is re-raised from the snapshot, and the state commit landed on the snapshot itself'
        result.answer() instanceof ExecutionResult.DecisionRequest
        String stateCommit = tip(pickupClone)
        subjectOf(pickupClone, stateCommit) == 'gnomish: round build#0'
        gitOutput(pickupClone, 'rev-parse', stateCommit + '^') == snapshot

        and: 'the round it judged is the recorded one: the open tip is the token, the snapshot the commit'
        pending.token().commit() == openedOn
        rounds.closed().token() == pending.token()
        rounds.closed().attemptCommit() == snapshot
        // the boundary passed with the request carved out under that token, still on the tip
        requestsIn(pickupClone, stateCommit) == [requestPath(openedOn)]
    }

    private SandboxRoundEnvironmentSource roundSource(LocalBoxEnvironment box, CurrentRound rounds) {
        def roundBox = new RoundBox({ RoundToken served ->
            box
        }, runner, clone, TASK, rounds)
        new SandboxRoundEnvironmentSource(roundBox, TestLaws.empty(), runner, clone, TASK, rounds, new VirtualClock())
    }

    private static StageExecutor agentOver(SandboxRoundEnvironmentSource source) {
        // Ahead of the fixed instant the local box stamps process starts with, so wall time is positive.
        ClaudeStageFixture.executor(FakeAgentSupport.propertiesFor('decision-needed'), new VirtualClock(LocalBoxEnvironment.EXEC_STAMP.plusSeconds(3600)), ChildEnvAllowlist.none(), LAW, source)
    }

    private void persistRound(LocalBoxEnvironment box, Path factoryClone, CurrentRound rounds) {
        new EnvironmentAttemptPersistence({
            -> Optional.of(box)
        }, runner, factoryClone, objectsOf(factoryClone), rounds, ClaimEpochSource.NONE, new VirtualClock())
        .persist(TASK, RoundStates.recorded(new ToolTrace(new AttemptKey(TASK, 'build', 0), []).key()), new ToolTrace(new AttemptKey(TASK, 'build', 0), []))
    }

    private GitObjectsTaskRepository repositoryOver(Path factoryClone) {
        new GitObjectsTaskRepository(objectsOf(factoryClone), new GitProcessRunner(), factoryClone, new VirtualClock(Instant.parse('2026-01-01T00:00:00Z')), ClaimEpochSource.NONE)
    }

    private GitObjects objectsOf(Path factoryClone) {
        GitObjects.open(factoryClone.resolve('.git'), Files.createTempDirectory(tempDir, 'index'))
    }

    private static String requestPath(String token) {
        ".gnomish-task/decisions/build-a0-${token}.json".toString()
    }

    private String tip(Path repo) {
        gitOutput(repo, 'rev-parse', 'refs/heads/' + BRANCH)
    }

    private void push(Path repo) {
        assert runner.run(repo, 'push', 'origin', "refs/heads/${BRANCH}:refs/heads/${BRANCH}").exitCode() == 0
    }

    private List<String> requestsIn(Path repo, String commit) {
        gitOutput(repo, 'ls-tree', '-r', '--name-only', commit, '--', '.gnomish-task/decisions/').readLines()
    }
}
