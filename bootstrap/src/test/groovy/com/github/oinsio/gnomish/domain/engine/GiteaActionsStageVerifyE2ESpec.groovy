package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.FixtureGitConfig
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.adapter.scm.actions.GithubActionsExecutor
import com.github.oinsio.gnomish.adapter.scm.actions.GithubWorkflowRuns
import com.github.oinsio.gnomish.app.CheckRound
import com.github.oinsio.gnomish.app.ThreadSleeper
import com.github.oinsio.gnomish.app.workspace.RecordedAttemptCommitWorkspace
import com.github.oinsio.gnomish.app.workspace.fake.ClosedRounds
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryAttemptPersistence
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.port.PendingTurn
import com.github.oinsio.gnomish.domain.engine.port.RoundIdentity
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.engine.port.VerifyChainEnd
import com.github.oinsio.gnomish.domain.engine.time.TimeEquipment
import com.github.oinsio.gnomish.domain.pipeline.BuiltInExecutors
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyingStages
import com.github.oinsio.gnomish.e2e.gitea.GiteaActionsRunnerFixture
import com.github.oinsio.gnomish.e2e.gitea.GiteaAvailability
import com.github.oinsio.gnomish.e2e.gitea.GiteaContainerFixture
import com.github.oinsio.gnomish.githubapi.GithubHttpClient
import com.github.oinsio.gnomish.githubapi.GithubTestEndpoints
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.InstantSource
import java.util.concurrent.TimeUnit
import spock.lang.*
import spock.util.concurrent.PollingConditions
/**
 * Task 7.2 (M1, G1, G4 of add-external-check-github-actions): the capstone live stage-level E2E.
 * Building on task 7.1's proven Gitea + {@code act_runner} fixture, this drives the real {@link
 * GithubWorkflowRuns} adapter, as the {@code github-actions} built-in's check round, <em>through
 * the engine's own verify orchestration</em> — the real {@link VerifyOrchestrator} + {@link
 * PendingPoll} with a production {@link InstantSource}/{@link ThreadSleeper}, exactly as the engine
 * wires them in production (task 4.2f of migrate-verify-to-executor-contract) — rather than calling
 * the adapter directly like 7.1 did. Two attempt commits are
 * pushed on distinct SHAs (the adapter matches runs by head SHA): a green workflow and a red one.
 *
 * <p>Green: the stage's external check verifies to a stage {@link Verdict.Pass}, no findings, with
 * zero manual steps. Red: the same verify path yields a {@link Verdict.Fail} whose findings — the
 * report the funnel produces — name the failed job and step and carry a log tail (FR6). Both
 * verdicts are produced by the engine's pending poll waiting on the real runner until the run
 * concludes; the {@code @Timeout} guards the whole spec.
 *
 * <p>Implements M1, G1, G4 of add-external-check-github-actions; the red findings assert FR6.
 */
@Timeout(value = 600, unit = TimeUnit.SECONDS)
@IgnoreIf(
value = {
    !GiteaAvailability.dockerAvailable()
},
reason = 'Docker daemon unreachable — see GiteaAvailability; Docker is a dev/CI prerequisite for the Gitea E2E layer (.claude/rules/testing.md)')
class GiteaActionsStageVerifyE2ESpec extends Specification implements BareGitRepoFixture {

    private static final String CHECK_ID = '.gitea/workflows/ci.yml'
    private static final TaskContext CONTEXT = new TaskContext('CI-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), [])
    private static final AttemptKey KEY = new AttemptKey('CI-1', 'verify', 0)

    private static final String GREEN_YAML = '''\
        name: ci
        on: [push]
        jobs:
          build:
            runs-on: ubuntu-latest
            steps:
              - run: echo ok
        '''.stripIndent()

    // A named job (build) and a named failing step (run-tests) so the red-case findings can be
    // asserted by name — FR6's "failed jobs/steps land in the report".
    private static final String RED_YAML = '''\
        name: ci
        on: [push]
        jobs:
          build:
            runs-on: ubuntu-latest
            steps:
              - name: run-tests
                run: exit 1
        '''.stripIndent()

    @Shared
    @AutoCleanup('stop')
    GiteaContainerFixture gitea = new GiteaContainerFixture(true)

    @Shared
    @AutoCleanup('stop')
    GiteaActionsRunnerFixture runner

    @Shared
    String greenSha

    @Shared
    String redSha

    @TempDir
    @Shared
    Path tempDir

    def setupSpec() {
        gitea.start()
        runner = new GiteaActionsRunnerFixture(gitea, gitea.createRunnerRegistrationToken())
        runner.start()

        Path work = initWorkingRepo(tempDir, 'ci-project')
        Files.createDirectories(work.resolve('.gitea/workflows'))
        def git = new GitProcessRunner()
        git.run(work, 'checkout', '-q', '-b', 'main')
        FixtureGitConfig.addRemote(work, 'origin', gitea.authenticatedCloneUrl())
        // Two attempt commits on a linear history: each push is a distinct head SHA, so the two
        // runs are keyed independently and the adapter matches each by its own commit (see 7.1).
        //
        // Gitea Actions auto-cancels an in-progress/queued run when a newer commit is pushed to the
        // same branch (go-gitea/gitea#25716). Pushing the red attempt while the green run is still
        // queued cancels green — concluding it 'cancelled', a non-success the adapter maps to a
        // stage Fail, flaking the green case (fast locally, reliably lost on a slower CI runner).
        // So wait for the green run to conclude before pushing red: a concluded run is never
        // auto-cancelled, so red's push then cancels nothing.
        greenSha = pushWorkflow(work, git, GREEN_YAML, 'green attempt commit')
        awaitGreenConcluded(greenSha)
        redSha = pushWorkflow(work, git, RED_YAML, 'red attempt commit')
    }

    // M1, G1, G4: the external CI check, driven through the engine's verify path against the live
    // green run, yields a stage Pass with no findings — fully automated, no manual steps.
    def "a stage whose external CI check concludes green verifies to a stage Pass"() {
        given: 'the stage verifies the attempt commit that carries the green workflow'
        def workspace = workspaceAt(greenSha)

        when: 'the engine runs the verify chain, its poll loop blocking on the real runner'
        def result = orchestrator().verify(VerifyingStages.of([check()]), CONTEXT, workspace, KEY, StartStates.at('build'), null)

        then: 'the single external check reached a stage Pass'
        result.results.size() == 1
        result.results[0].verdict instanceof Verdict.Pass
    }

    // M1, G1, G4, FR6: the same verify path against the live red run yields a stage Fail whose
    // findings — the report — name the failed job and step and carry a log tail.
    def "a stage whose external CI check concludes red fails with findings naming the job, step and a log tail"() {
        given: 'the stage verifies the attempt commit that carries the failing workflow'
        def workspace = workspaceAt(redSha)

        when: 'the engine runs the verify chain, its poll loop blocking on the real runner'
        def result = orchestrator().verify(VerifyingStages.of([check()]), CONTEXT, workspace, KEY, StartStates.at('build'), null)

        then: 'the single external check reached a stage Fail carrying findings'
        result.results.size() == 1
        def verdict = result.results[0].verdict
        verdict instanceof Verdict.Fail
        def findings = verdict.findings()
        !findings.isEmpty()

        and: 'a finding names the failed job and step (FR6)'
        def messages = findings*.message().join('\n')
        messages.contains('build')
        messages.contains('run-tests')

        and: 'a finding carries a non-empty log tail (FR6)'
        findings.any { it.details() != null && !it.details().isBlank() }
    }

    private VerifyOrchestrator orchestrator() {
        // real-time-wiring: a real Gitea Actions runner finishes on the wall clock, and the poll must
        //     really wait for it between polls; one equipment for the whole chain.
        def time = new TimeEquipment(InstantSource.system(), new ThreadSleeper())
        def clock = time.clock()
        def client = new GithubWorkflowRuns(new GithubHttpClient(GithubTestEndpoints.loopback(URI.create(gitea.apiBaseUrl())), gitea.adminToken()), GiteaContainerFixture.ADMIN_USER, GiteaContainerFixture.REPO_NAME, clock)
        // The check round of the github-actions built-in over the live client, through the wrapper
        //     and the one contract → domain mapping (task 4.2f of migrate-verify-to-executor-contract).
        def bind = { StageExecutor.Request request ->
            new CheckRound(new GithubActionsExecutor(client, request.check(), request.workspace()), null, request.check())
        }
        def rounds = new StageExecutor() {
                    @Override
                    ExecutionResult execute(StageExecutor.Request request) {
                        bind(request).execute(request)
                    }

                    @Override
                    ExecutionResult poll(StageExecutor.Request request, PendingTurn turn) {
                        bind(request).poll(request, turn)
                    }
                }
        def listener = new RecordingEventListener()
        def persistence = new InMemoryAttemptPersistence()
        def checkRounds = new CheckRounds(new EnginePorts(rounds, listener, persistence, time, RoundIdentity.inPlace()),
                new PendingPoll(rounds, persistence, time, listener))
        new VerifyOrchestrator(
                checkRounds,
                DescribedExecutors.none(),
                clock,
                listener,
                VerifyChainEnd.unscoped())
    }

    private static VerifyCheck.Executor check() {
        VerifyChecks.external(CHECK_ID, BuiltInExecutors.GITHUB_ACTIONS, Duration.ofSeconds(5), Duration.ofMinutes(8),
                VerifyCheck.TimeoutClass.QUALITY)
    }

    // Blocks until the green run for {@code sha} has concluded green, polling through the same
    // adapter the stage uses. Serializing the two pushes this way keeps Gitea's auto-cancellation
    // (see setupSpec) from ever reaching the green run. Host-mode `echo ok` concludes in about a
    // second once picked up; the generous timeout only absorbs runner registration and job pickup.
    private void awaitGreenConcluded(String sha) {
        def client = new GithubWorkflowRuns(new GithubHttpClient(GithubTestEndpoints.loopback(URI.create(gitea.apiBaseUrl())), gitea.adminToken()), GiteaContainerFixture.ADMIN_USER, GiteaContainerFixture.REPO_NAME, new VirtualClock())
        new PollingConditions(timeout: 300, initialDelay: 5, delay: 5).eventually {
            def status = client.runsOf(CHECK_ID, sha)
            assert status instanceof PollStatus.Pass: "green run not concluded green yet: ${status} — runner logs: ${runner.logs()}"
        }
    }

    private static String pushWorkflow(Path work, GitProcessRunner git, String yaml, String message) {
        Files.writeString(work.resolve(CHECK_ID), yaml)
        git.run(work, 'add', '.')
        git.run(work, '-c', 'user.email=e2e@example.invalid', '-c', 'user.name=e2e', 'commit', '-q', '-m', message)
        def sha = git.run(work, 'rev-parse', 'HEAD').stdout().forParsing().trim()
        def push = git.run(work, 'push', 'origin', 'main')
        assert push.exitCode() == 0: "push failed: ${push.stderr()}"
        sha
    }
    private static RecordedAttemptCommitWorkspace workspaceAt(String sha) {
        def ref = ClosedRounds.at(sha)
        new RecordedAttemptCommitWorkspace(ref)
    }
}
