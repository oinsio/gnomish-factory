package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.VerdictAnswer
import com.github.oinsio.gnomish.domain.engine.port.PendingTurn
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.BuiltInExecutors
import com.github.oinsio.gnomish.domain.pipeline.ExecutorDeclaration
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Sandbox
import com.github.oinsio.gnomish.domain.pipeline.Severity
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.Threshold
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck
import com.github.oinsio.gnomish.domain.verification.ProtectedGlob
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

/**
 * The fixture of the {@code diff-scope} flow specs (FR3, NFR-R2 of harden-verification-integrity; design
 * D2 as amended 2026-12-04): one stage {@code build} run by the law's program and verified by one {@code
 * diff-scope} check, registered and bound as a run assembles it ({@link
 * ExecutorAdapterSelector#stageRounds}), over a git-mode host run on a real bare origin. A feature sets
 * the law's protected globs, the stage's {@code allows-protected}, the check's settings and the gnome's
 * edit, made in the task worktree before its round so the snapshot carries it; the run's one check round
 * result is kept for the feature to read.
 */
abstract class DiffScopeFlowSpecBase extends PendingRoundFlowSpecBase {

    List<String> globs = []
    boolean allowsProtected
    Map<String, Object> settings = [:]
    Closure<Void> edit = { Path worktree -> }
    List<ExecutionResult> checked = []

    def setup() {
        script([completedAnswer()])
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
                if (request.check() != null) {
                    checked << result
                }
                result
            },
            poll : { StageExecutor.Request request, PendingTurn turn ->
                port.poll(request, turn)
            }
        ] as StageExecutor
    }

    /** One stage {@code build}, run by the law's program and verified by one {@code diff-scope} check. */
    @Override
    protected PipelineDefinition pipeline() {
        def check = new VerifyCheck.Executor(VerifyCheck.Token.EXECUTOR, BuiltInExecutors.DIFF_SCOPE, '', settings,
                Duration.ZERO, Duration.ZERO, VerifyCheck.TimeoutClass.QUALITY, [], Threshold.ERROR, [], Severity.DEFAULT)
        def stage = new StageDefinition('build', 'purpose', [], [], new StageDefinition.Executor(ExecutorType.PROGRAM, '', [:],
        Sandbox.none(), 'acme'), 'instructions.md', [check], new AutonomyLimits(1), AdvancementMode.AUTO, allowsProtected)
        new PipelineDefinition('1', new AutonomyLimits(1), [stage], null, [
            new ExecutorDeclaration('acme', ExecutorDeclaration.Type.PROGRAM, [link.toString()], [:], [], [])
        ], globs.collect {
            (ProtectedGlob.parse(it) as ProtectedGlob.Parsed.Accepted).glob()
        })
    }

    /** The results of the one check round of the run. */
    protected List<VerdictAnswer.Result> results() {
        assert checked.size() == 1
        def reply = checked[0].answer() as ExecutionResult.VerdictReply
        (reply.answer() as VerdictAnswer.Sarif).results()
    }
}
