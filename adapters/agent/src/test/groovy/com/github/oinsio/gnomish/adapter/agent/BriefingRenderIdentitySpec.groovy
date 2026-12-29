package com.github.oinsio.gnomish.adapter.agent

import com.github.oinsio.gnomish.adapter.briefing.BriefingSections
import com.github.oinsio.gnomish.adapter.law.PipelineLaw
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.CheckResult
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.DecisionsInScope
import com.github.oinsio.gnomish.domain.engine.EntryExplanation
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.Verdict
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.pipeline.DecisionsSection
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.Severity
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck
import com.github.oinsio.gnomish.domain.verification.ProtectedChanges
import com.github.oinsio.gnomish.testfixtures.JudgeChecks
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Duration
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR4 of remove-interactive-console: the briefing sections are one shared renderer over pre-read
 * data, so the text a section renders is the same whichever adapter asks for it — the stage round
 * prompt, the judge prompt, or a spec calling {@link BriefingSections} directly.
 *
 * <p>FR9 of add-decision-arbiter (design D8 as amended 2026-12-07): every prompt that renders
 * decisions — the stage round's, a judge check's, a consult's — renders the ones {@link
 * DecisionsInScope} keeps for its stage, so a stage-scoped record of another stage and a superseded
 * record reach none of them, and the three render the kept records identically.
 */
class BriefingRenderIdentitySpec extends Specification {

    @TempDir
    Path workspaceDir

    static final PipelineLaw LAW = PipelineLaw.ofContent(['instructions.md': 'Do the thing.', 'criteria.md': 'Correct.'])
    static final TaskContext CONTEXT = new TaskContext('TASK-1', UntrustedText.tracker('Add login'),
    UntrustedText.tracker('Implement OAuth login.'), [
        new Decision('Use postgres', 'build', 'alice', null, DecisionScope.TASK)
    ])
    static final List<CheckResult> FEEDBACK = [
        new CheckResult(new CheckRef(0, UntrustedText.manifest('command:make check')),
        new Verdict.Fail([
            new Finding('tests are red', 'BuildSpec.groovy', null)
        ]), Duration.ZERO, Severity.BLOCKING, [])
    ]

    private static String section(Closure render) {
        def out = new StringBuilder()
        render(out)
        out.toString()
    }

    // FR4: the stage round prompt carries each section exactly as the shared renderer writes it
    // Scenario: executor/agent-executor / Extraction is invisible to the console
    def "FR4: the executor prompt and a direct render of #name over the same data agree"() {
        given:
        def first = FakeAgentSupport.requestFor(workspaceDir)
        def request = new StageExecutor.Request(CONTEXT, first.stage(), first.workspace(), 1, FEEDBACK, new EntryExplanation.NoReason())

        expect:
        new ExecutorPromptBuilder(LAW).build(request, ClaudeStages.answerInstruction()).contains(section(render))

        where:
        name | render
        'the task goal' | { StringBuilder out ->
            BriefingSections.renderTaskGoal(out, CONTEXT)
        }
        'the decisions' | { StringBuilder out ->
            BriefingSections.renderDecisions(out, DecisionsInScope.of(CONTEXT, 'build'))
        }
        'the feedback' | { StringBuilder out ->
            BriefingSections.renderFeedback(out, FEEDBACK)
        }
        'the control file' | { StringBuilder out ->
            BriefingSections.renderControlFile(out, 'instructions.md', 'Do the thing.')
        }
    }

    // FR4: the judge prompt's subset renders the same text for the same sections
    // Scenario: executor/agent-executor / Extraction is invisible to the console
    def "FR4: the judge prompt and a direct render of the task goal and decisions agree"() {
        when:
        def prompt = new JudgePromptBuilder(LAW).verdictInput(JudgeChecks.agent('criteria.md', 'claude-fake-judge-1').criteriaFile(), CONTEXT, 'build', new ProtectedChanges([]))

        then:
        prompt.contains(section { StringBuilder out ->
            BriefingSections.renderTaskGoal(out, CONTEXT)
        })
        prompt.contains(section { StringBuilder out ->
            BriefingSections.renderDecisions(out, DecisionsInScope.of(CONTEXT, 'build'))
        })
    }

    static final String LEAK = 'plan-only: name the module widget-core'
    static final String OVERRULED = 'keep the v1 endpoint'
    static final TaskContext SCOPED = new TaskContext('TASK-1', UntrustedText.tracker('Add login'),
    UntrustedText.tracker(''), [
        new Decision(LEAK, 'plan', 'claude@built-in', null, DecisionScope.STAGE),
        new Decision('build-only: inline the helper', 'build', 'claude@built-in', null, DecisionScope.STAGE),
        new Decision(OVERRULED, 'plan', 'tracker', null, DecisionScope.TASK),
        new Decision('drop the v1 endpoint', 'build', 'tracker', null, null, DecisionScope.TASK, 3),
        new Decision('Use postgres', null, 'operator', null, DecisionScope.TASK)
    ])
    static final DecisionsSection ARBITER = new DecisionsSection(
    new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'opus', [:]), 'rules.md', 3, DecisionScope.STAGE)
    static final PipelineLaw SCOPED_LAW = PipelineLaw.ofContent([
        'instructions.md': 'Do the thing.', 'criteria.md': 'Correct.', 'rules.md': 'Prefer less code.'])

    /** The three prompts of stage 'build' that render decisions, over one context. */
    private String prompt(String kind) {
        switch (kind) {
            case 'round':
                def first = FakeAgentSupport.requestFor(workspaceDir)
                return new ExecutorPromptBuilder(SCOPED_LAW).build(
                        new StageExecutor.Request(SCOPED, first.stage(), first.workspace(), 0, [], new EntryExplanation.NoReason()), ClaudeStages.answerInstruction())
            case 'judge':
                return new JudgePromptBuilder(SCOPED_LAW).verdictInput('criteria.md', SCOPED, 'build', new ProtectedChanges([]))
            default:
                return new DecisionPromptBuilder(SCOPED_LAW).decisionInput(ARBITER, SCOPED, 'build',
                new Stop.DecisionNeeded(UntrustedText.agent('Which?'), ConsultOptions.ofGnome([
                    UntrustedText.agent('a'),
                    UntrustedText.agent('b')
                ])))
        }
    }

    // FR9 of add-decision-arbiter: a stage-scoped record of an earlier stage reaches no prompt of a later stage
    // Scenario: pipeline/stage-engine / Out-of-scope decision not injected
    def "FR9: the #kind prompt of a later stage does not carry an earlier stage's stage-scoped decision"() {
        when:
        def text = prompt(kind)

        then: "the earlier stage's record is absent, the later stage's own one and the task-wide ones present"
        !text.contains(LEAK)
        text.contains('build-only: inline the helper')
        text.contains('Use postgres')

        where:
        kind << ['round', 'judge', 'consult']
    }

    // FR9 of add-decision-arbiter: a record a later record supersedes reaches no prompt; the
    //     superseding one does (the reply's producer of the number is task 5.4 of add-decision-arbiter)
    // Scenario: pipeline/stage-engine / Superseded decision excluded
    def "FR9: the #kind prompt carries the superseding record and not the one it supersedes"() {
        when:
        def text = prompt(kind)

        then:
        !text.contains(OVERRULED)
        text.contains('drop the v1 endpoint')

        where:
        kind << ['round', 'judge', 'consult']
    }

    // FR9 of add-decision-arbiter: the three prompts render the kept records through the one renderer,
    //     so each carries exactly the section DecisionsInScope keeps for the stage
    def "FR9: the #kind prompt carries the decisions section of the records in scope, verbatim"() {
        expect:
        prompt(kind).contains(section { StringBuilder out ->
            BriefingSections.renderDecisions(out, DecisionsInScope.of(SCOPED, 'build'))
        })

        where:
        kind << ['round', 'judge', 'consult']
    }
}
