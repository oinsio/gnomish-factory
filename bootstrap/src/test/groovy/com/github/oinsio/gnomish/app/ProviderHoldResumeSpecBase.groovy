package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.adapter.git.LocalBoxEnvironment
import com.github.oinsio.gnomish.adapter.git.RoundSubject
import com.github.oinsio.gnomish.adapter.law.PipelineLaw
import com.github.oinsio.gnomish.app.PendingRoundKills.Kill
import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentSource
import com.github.oinsio.gnomish.app.port.check.FreshBoxSource
import com.github.oinsio.gnomish.app.port.git.PendingVerification
import com.github.oinsio.gnomish.app.port.run.ProviderHoldRefusal
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener
import com.github.oinsio.gnomish.domain.engine.port.PendingTurn
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.DecisionsSection
import com.github.oinsio.gnomish.domain.pipeline.ExecutorDeclaration
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Sandbox
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.testfixtures.standin.StandIn
import java.nio.file.Files

/**
 * The fixture of {@link ProviderHoldResumeSpec} (NFR-R3 of add-subscription-limit-gate, design D3): one
 * stage {@code build} of three attempts, run by the law's scripted program ({@link
 * PendingRoundFlowSpecBase}), verified by {@code files-exist} and, when a feature sets one, a judge;
 * with an arbiter when a feature sets {@link #decisions}. The judge and the arbiter are the {@code
 * claude} entry over the fake agent, which plays {@link #scenario} — a quota hold until a feature names
 * the scenario of the pickup after the hold ended. A check's and a consult's box in a box run is a box
 * of its own on the commit it is asked for, as the container's fresh boxes are.
 */
abstract class ProviderHoldResumeSpecBase extends PendingRoundResumeSpecBase {

    static final String HELD = 'quota-all-models'

    /** The fake agent's scenario for the next instance: the judge and the arbiter play it. */
    String scenario = HELD
    VerifyCheck judge
    DecisionsSection decisions

    /** Every result the engine's stage port returned, live and resumed, across the instances, in order. */
    List<ExecutionResult> returned = []

    @Override
    protected FactoryProperties agentProperties() {
        FakeAgentSupport.propertiesFor(scenario)
    }

    @Override
    protected PipelineLaw law() {
        PipelineLaw.ofContent(['instructions.md': 'Do the thing.', 'criteria.md': 'The seed stays.',
            'rules.md': 'Prefer the refactor.'])
    }

    @Override
    protected FreshBoxSource freshBoxes() {
        { String commit, List<String> egress ->
            def box = new LocalBoxEnvironment(clone, Files.createTempDirectory(tempDir, 'fresh'))
            box.materialize(BRANCH, commit)
            new CheckEnvironmentSource.Acquired() {
                        TaskExecutionEnvironment environment() {
                            box
                        }

                        void close() {
                            box.dispose()
                        }
                    }
        } as FreshBoxSource
    }

    @Override
    protected PipelineDefinition pipeline() {
        def checks = [
            VerifyChecks.builtin('files', [files: ['seed.txt']])
        ] + (judge == null ? [] : [judge])
        def stage = new StageDefinition('build', 'purpose', [], [], new StageDefinition.Executor(ExecutorType.PROGRAM, '', [:],
        Sandbox.none(), 'acme'), 'instructions.md', checks, new AutonomyLimits(3), AdvancementMode.AUTO, false, decisions)
        new PipelineDefinition('1', new AutonomyLimits(3), [stage], null, [
            new ExecutorDeclaration('acme', ExecutorDeclaration.Type.PROGRAM, [link.toString()], [:], [], [])
        ])
    }

    /** The stage's arbiter, the {@code claude} entry, and a round that asks it the question the arbiter's scenario answers. */
    protected String asking() {
        decisions = new DecisionsSection(new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'arbiter-model', [:]), 'rules.md', 3,
        DecisionScope.TASK)
        // The options the fake arbiter's scenario chooses among (arbiter-select-first: refactor, patch).
        StandIn.data('executor-result#decision').trim().replace('gradle', 'refactor').replace('maven', 'patch')
    }

    /** One instance in {@code mode} over what its pickup recognised, which must end on the provider-hold refusal. */
    protected ProviderHoldRefusal held(String mode, String box, PendingVerification pending) {
        try {
            TaskOutcome outcome = instance(mode, new RecordingEventListener(), pending, box, watching())
            throw new AssertionError("the run under the hold ended on ${outcome} instead of the refusal")
        } catch (ProviderHoldRefusal refused) {
            refused
        }
    }

    /**
     * An instance that dies nowhere and records what the engine's stage port returned into {@link #returned};
     * the port's record question is forwarded, so a resumed verification is not asked of the gate.
     */
    protected Kill watching() {
        new Kill(port: { StageExecutor port ->
            [execute: { StageExecutor.Request request ->
                    def result = port.execute(request)
                    returned << result
                    result
                },
                poll: { StageExecutor.Request request, PendingTurn turn ->
                    port.poll(request, turn)
                },
                // A relay forwards the record question as it forwards execute (D19 of add-subscription-limit-gate).
                answersFromRecord: { StageExecutor.Request request ->
                    port.answersFromRecord(request)
                }] as StageExecutor
        })
    }

    static String hold() {
        StandIn.data('executor-result#quota-hold').trim()
    }

    /** The task branch's tip, its register and origin's tip. */
    protected List<String> branch() {
        [
            tip(),
            gitOutput(clone, 'rev-parse', REGISTER),
            originTip()
        ]
    }

    /** The state file at the register, by its blob: what a round's record would change. */
    protected String stateFile() {
        gitOutput(clone, 'rev-parse', REGISTER + ':.gnomish-task/state.json')
    }

    /**
     * What a pickup under a held stage round leaves, after the first left {@code frozen} (design D14): on the
     * host nothing moves; in a box exactly one local commit, the round's unverified snapshot on the round
     * token of the commit it opened on, whose only parent is the previous registered commit, with the same
     * tree, and the register on it. Origin moves on neither medium.
     */
    protected void heldStageMoved(String mode, List<String> frozen, String stage, int round) {
        assert originTip() == frozen[2]
        if (mode == 'host') {
            assert branch() == frozen
            return
        }
        assert gitOutput(clone, 'rev-parse', REGISTER) == tip()
        assert subjectsSince(frozen[0]) == [
            RoundSubject.unverifiedSnapshot(stage, round, RoundToken.of(frozen[1]))
        ]
        assert parents(tip()) == [frozen[1]]
        assert gitOutput(clone, 'rev-parse', tip() + '^{tree}') == gitOutput(clone, 'rev-parse', frozen[0] + '^{tree}')
    }
}
