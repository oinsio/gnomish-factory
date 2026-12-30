package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.PendingRoundKills.Kill
import com.github.oinsio.gnomish.app.PendingRoundKills.Killed
import com.github.oinsio.gnomish.domain.engine.*
import com.github.oinsio.gnomish.domain.engine.port.AttemptPersistence
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.pipeline.*
import com.github.oinsio.gnomish.testfixtures.standin.StandIn
import java.nio.file.Files

/**
 * The fixture of {@link TransitionCountIdentitySpec}'s flows whose signal a round gives (FR5, FR9 of
 * add-signal-transitions): the law is {@code build}, {@code middle}, {@code revise}, and both rules of
 * {@code build} lead past {@code middle}. The instances are {@link PendingRoundResumeSpecBase}'s; this
 * class adds the rounds' answers, the deaths around a transition's commit, and the way back to the start.
 */
abstract class SignalledFlowSpecBase extends ProviderHoldResumeSpecBase {

    static final RuleRef BY_STAGE = new RuleRef('build', new Signal('needs-revision'))
    static final RuleRef BY_ARBITER = new RuleRef('build', new Signal('needs-refactor'))

    /** The rounds of a flow: {@code build} signals, or asks and its arbiter does; {@code revise} completes. */
    protected void answers(SignalSource source) {
        scenario = 'arbiter-select-first'
        script([
            source == SignalSource.STAGE ? StandIn.data('executor-result#signal').trim() : asking(),
            completedAnswer()
        ])
    }

    /** The task as it was before any instance ran it, on the clone and at origin. */
    protected void startOver() {
        if (Files.exists(hostWorkingCopy())) {
            gitOutput(clone, 'worktree', 'remove', '--force', hostWorkingCopy().toString())
        }
        gitOutput(clone, 'update-ref', 'refs/heads/' + BRANCH, created)
        gitOutput(clone, 'update-ref', REGISTER, created)
        assert runner.run(clone, 'push', '--force', 'origin', "refs/heads/${BRANCH}:refs/heads/${BRANCH}",
        "${REGISTER}:${REGISTER}").exitCode() == 0
    }

    /** Dies once the first round's commit landed. */
    static Kill dyingAfterRound() {
        new Kill(persistence: { AttemptPersistence persistence ->
            [persistPending: { String taskId, TaskState state ->
                    persistence.persistPending(taskId, state)
                },
                persist: { String taskId, TaskState state, ToolTrace trace ->
                    persistence.persist(taskId, state, trace)
                    throw new Killed()
                }] as AttemptPersistence
        })
    }

    /** Dies as its {@code n}-th round starts. */
    static Kill dyingAtStart(int n) {
        int started = 0
        new Kill(port: { StageExecutor port ->
            [execute: { StageExecutor.Request request ->
                    if (++started == n) {
                        throw new Killed()
                    }
                    port.execute(request)
                },
                answersFromRecord: { StageExecutor.Request request ->
                    port.answersFromRecord(request)
                }] as StageExecutor
        })
    }

    @Override
    protected PipelineDefinition pipeline() {
        new PipelineDefinition('1', new AutonomyLimits(1), [
            stage('build', decisions, [
                new TransitionRule(BY_STAGE.signal(), 'revise', [SignalSource.STAGE] as Set, OptionalInt.empty(), Optional.empty()),
                new TransitionRule(BY_ARBITER.signal(), 'revise', [SignalSource.ARBITER] as Set, OptionalInt.empty(), Optional.of('refactor'))
            ]),
            stage('middle', null, []),
            stage('revise', null, [])
        ], null, [
            new ExecutorDeclaration('acme', ExecutorDeclaration.Type.PROGRAM, [link.toString()], [:], [], [])
        ])
    }

    private static StageDefinition stage(String name, DecisionsSection decisions, List<TransitionRule> rules) {
        new StageDefinition(name, 'purpose', [], [], new StageDefinition.Executor(ExecutorType.PROGRAM, '', [:], Sandbox.none(), 'acme'),
        'instructions.md', [], new AutonomyLimits(1), AdvancementMode.AUTO, false, decisions, rules, Optional.empty())
    }
}
