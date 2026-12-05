package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.adapter.git.LocalBoxEnvironment
import com.github.oinsio.gnomish.adapter.law.PipelineLaw
import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentSource
import com.github.oinsio.gnomish.app.port.check.FreshBoxSource
import com.github.oinsio.gnomish.app.port.run.SandboxRunSupport
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.port.PendingTurn
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.pipeline.*
import com.github.oinsio.gnomish.domain.verification.ProtectedGlob
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.sandbox.environment.HostTaskExecutionEnvironment
import com.github.oinsio.gnomish.subprocess.ProcessLaunch
import com.github.oinsio.gnomish.testfixtures.TestChildEnvironment
import com.github.oinsio.gnomish.testfixtures.standin.StandIn
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

/**
 * The fixture of {@link ProtectedChangesIdentitySpec} (FR4, NFR-O1 of harden-verification-integrity;
 * design D3, D8): one stage {@code build}, run by the law's program and verified by a {@code diff-scope}
 * check and a judge, over a law that protects {@code config/**} and {@code seed.txt} and a stage that
 * allows protected changes, so {@code diff-scope}'s findings are notes and both checks run. On the host
 * the gnome edits the task worktree before its round and the judge is the {@code claude} entry over the
 * fake agent, whose prompt is captured; in a box the gnome commits its edits as the box is created and the
 * judge is a law program in a fresh box at the attempt commit, which keeps the request it read. The run's
 * one {@code diff-scope} result is kept.
 */
abstract class ProtectedChangesFlowSpecBase extends PendingRoundFlowSpecBase {


    static final List<String> GLOBS = ['config/**', 'seed.txt']
    static final String JUDGE_PROGRAM = 'judge'
    static final List<String> EXPECTED = [
        'config/limits.yaml config/** added',
        'seed.txt seed.txt modified'
    ]

    Path judgeLink
    Path capture
    VerifyCheck judge
    List<ExecutionResult> diffScope = []

    def setup() {
        script([completedAnswer()])
        judgeLink = StandIn.recording(Files.createDirectories(tempDir.resolve('judge-bin')), 'verdict-request-kept')
        capture = Files.createDirectories(tempDir.resolve('capture')).resolve(FakeAgentSupport.JUDGE_SCENARIO + '.log')
    }

    @Override
    protected PipelineLaw law() {
        PipelineLaw.ofContent(['instructions.md': 'Do the thing.', 'criteria.md': 'Thresholds stay as the law set them.'])
    }

    @Override
    protected FactoryProperties agentProperties() {
        new FactoryProperties('factory-01', FakeAgentSupport.binaryCapturingStdin(FakeAgentSupport.JUDGE_SCENARIO, capture), null, null)
    }

    /** The gnome's edits: one protected file changed, one added under a protected directory, one free file. */
    static void edit(Path workingCopy) {
        Files.writeString(workingCopy.resolve('seed.txt'), 'raised\n')
        Files.createDirectories(workingCopy.resolve('config'))
        Files.writeString(workingCopy.resolve('config/limits.yaml'), 'max: 9\n')
        Files.writeString(workingCopy.resolve('notes.txt'), 'free\n')
    }

    /** A box whose gnome commits its edits as soon as the box is created, before its program runs. */
    @Override
    protected LocalBoxEnvironment box(Path root) {
        new LocalBoxEnvironment(clone, root) {
                    @Override
                    void materialize(String branch, String commitPin) {
                        super.materialize(branch, commitPin)
                        edit(workingCopy)
                        gitOutput(workingCopy, 'add', '-A')
                        gitOutput(workingCopy, '-c', 'commit.gpgSign=false', 'commit', '-q', '-m', 'gnome: raise the limits')
                    }
                }
    }

    /** A host environment over a clone of the factory clone at {@code commit}, as a box's working copy is. */
    TaskExecutionEnvironment cloneAt(String commit) {
        Path root = tempDir.resolve('fresh-' + UUID.randomUUID())
        seedClone(tempDir, clone.toString(), root, '-q', '--no-hardlinks')
        gitOutput(root, 'checkout', '-q', '--detach', commit)
        def host = new HostTaskExecutionEnvironment(root, new VirtualClock(), TestChildEnvironment.hostAllowlist(), ProcessLaunch.grouped())
        host.materialize(BRANCH, null)
        host
    }

    /** Fresh boxes at the attempt commit, as the container's are. */
    @Override
    protected FreshBoxSource freshBoxes() {
        { String attemptCommit, List<String> egress ->
            def box = cloneAt(attemptCommit)
            [environment: {
                    -> box
                }, close: {
                    -> box.dispose()
                }] as CheckEnvironmentSource.Acquired
        } as FreshBoxSource
    }

    /** A box run describes its programs in the task's first box: here a clone at the branch tip. */
    @Override
    protected DescribeMedium describeMedium(ManualRunAssembly assembly, Path lawRoot) {
        assembly.sandbox == null ? super.describeMedium(assembly, lawRoot)
                : new DescribeMedium.Box([firstBox: { law ->
                        cloneAt(tip())
                    }] as SandboxRunSupport, 'build')
    }

    @Override
    protected StageExecutor enginePort(ExecutorAdapterSelector.StageRounds stageRounds) {
        def worktree = tempDir.resolve('worktree')
        if (Files.isDirectory(worktree)) {
            edit(worktree)
        }
        def port = stageRounds.port()
        [
            execute: { StageExecutor.Request request ->
                def result = port.execute(request)
                if (request.check()?.executorName() == BuiltInExecutors.DIFF_SCOPE) {
                    diffScope << result
                }
                result
            },
            poll : { StageExecutor.Request request, PendingTurn turn ->
                port.poll(request, turn)
            }
        ] as StageExecutor
    }

    @Override
    protected PipelineDefinition pipeline() {
        def scope = new VerifyCheck.Executor(VerifyCheck.Token.EXECUTOR, BuiltInExecutors.DIFF_SCOPE, '', [:],
        Duration.ZERO, Duration.ZERO, VerifyCheck.TimeoutClass.QUALITY, [], Threshold.ERROR, [], Severity.DEFAULT)
        def stage = new StageDefinition('build', 'purpose', [], [], new StageDefinition.Executor(ExecutorType.PROGRAM, '', [:],
        Sandbox.none(), 'acme'), 'instructions.md', [scope, judge], new AutonomyLimits(1), AdvancementMode.AUTO, true)
        new PipelineDefinition('1', new AutonomyLimits(1), [stage], null, [
            new ExecutorDeclaration('acme', ExecutorDeclaration.Type.PROGRAM, [link.toString()], [:], [], []),
            new ExecutorDeclaration(JUDGE_PROGRAM, ExecutorDeclaration.Type.PROGRAM, [judgeLink.toString()], [:], [], [])
        ], GLOBS.collect {
            (ProtectedGlob.parse(it) as ProtectedGlob.Parsed.Accepted).glob()
        })
    }
}
