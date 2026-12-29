package com.github.oinsio.gnomish.adapter.briefing

import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.CheckResult
import com.github.oinsio.gnomish.domain.engine.ConsultOption
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.DecisionsInScope
import com.github.oinsio.gnomish.domain.engine.EntryDecision
import com.github.oinsio.gnomish.domain.engine.EntryExplanation
import com.github.oinsio.gnomish.domain.engine.EntryReason
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.Verdict
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.engine.port.Workspace
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.ArtifactInput
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.Severity
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import spock.lang.Specification

/**
 * FR14, D8 of add-agent-executor: {@link BriefingSections} renders each
 * briefing section in isolation from pre-read data only, with no file I/O, so the
 * judge's and the consult's prompts compose their own subset; the stage round's
 * whole briefing is rendered from its request.
 */
class BriefingSectionsSpec extends Specification {

    private static DecisionsInScope inScope(List<Decision> decisions) {
        DecisionsInScope.of(new TaskContext('task-1', UntrustedText.tracker(''), UntrustedText.tracker(''), decisions), 'build')
    }

    /** A round of the stage {@code build}; {@code entry} is why the task stands at it. */
    private static StageExecutor.Request round(TaskContext context, List<ArtifactInput> inputs, List<CheckResult> feedback,
            EntryExplanation entry = new EntryExplanation.NoReason()) {
        def stage = new StageDefinition('build', 'purpose', inputs, [], new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'm', [:]),
        'instructions.md', [], new AutonomyLimits(3), AdvancementMode.AUTO)
        new StageExecutor.Request(context, stage, new Workspace() {}, 0, feedback, entry)
    }

    def "renders the task goal with a non-empty body"() {
        given:
        def out = new StringBuilder()
        def context = new TaskContext('task-1', UntrustedText.tracker('Add login page'), UntrustedText.tracker('Implement OAuth login.'), [])

        when:
        BriefingSections.renderTaskGoal(out, context)

        then:
        out.toString() == "=== Task goal ===\nAdd login page\nImplement OAuth login.\n\n"
    }

    def "renders the task goal without a body line when body is empty"() {
        given:
        def out = new StringBuilder()
        def context = new TaskContext('task-1', UntrustedText.tracker('Title only'), UntrustedText.tracker(''), [])

        when:
        BriefingSections.renderTaskGoal(out, context)

        then:
        out.toString() == "=== Task goal ===\nTitle only\n\n"
    }

    def "renders input artifacts by kind and producer id"() {
        given:
        def out = new StringBuilder()
        List<ArtifactInput> inputs = [
            new ArtifactInput.Internal('design-doc'),
            new ArtifactInput.Source()
        ]

        when:
        BriefingSections.renderInputArtifacts(out, inputs)

        then:
        out.toString() == "=== Input artifacts ===\n" +
                "- internal: produced by design-doc\n" +
                "- source: arrives with the task's working copy\n\n"
    }

    def "renders (none) for empty input artifacts"() {
        given:
        def out = new StringBuilder()

        when:
        BriefingSections.renderInputArtifacts(out, [])

        then:
        out.toString() == "=== Input artifacts ===\n(none)\n\n"
    }

    def "renders prior-attempt feedback with findings for a failed check"() {
        given:
        def out = new StringBuilder()
        def feedback = [
            new CheckResult(new CheckRef(0, UntrustedText.manifest('command:./gradlew test')),
            new Verdict.Fail([
                new Finding('tests are red', 'BuildSpec.groovy', null)
            ]),
            Duration.ofSeconds(1), Severity.BLOCKING, [])
        ]

        when:
        BriefingSections.renderFeedback(out, feedback)

        then:
        out.toString() == "=== Prior-attempt feedback ===\n" +
                "- command:./gradlew test: failed\n    * tests are red\n\n"
    }

    def "renders a cannot-verify feedback result with its reason"() {
        given:
        def out = new StringBuilder()
        def feedback = [
            new CheckResult(new CheckRef(1, UntrustedText.manifest('external:ci')),
            new Verdict.CannotVerify(UntrustedText.subprocess('ci unreachable'), UntrustedText.subprocess('')), Duration.ofSeconds(2), Severity.BLOCKING, [])
        ]

        when:
        BriefingSections.renderFeedback(out, feedback)

        then:
        out.toString() == "=== Prior-attempt feedback ===\n- external:ci: cannot verify: ci unreachable\n\n"
    }

    def "renders (none) for empty feedback"() {
        given:
        def out = new StringBuilder()

        when:
        BriefingSections.renderFeedback(out, [])

        then:
        out.toString() == "=== Prior-attempt feedback ===\n(none)\n\n"
    }

    def "renders an attributed decision with its author"() {
        given:
        def out = new StringBuilder()
        def decisions = [
            new Decision('Use Google OAuth only', 'build', 'alice', null, DecisionScope.TASK)
        ]

        when:
        BriefingSections.renderDecisions(out, inScope(decisions))

        then:
        out.toString() == "=== Decisions ===\n- alice: Use Google OAuth only\n\n"
    }

    def "renders a null-author decision as unattributed"() {
        given:
        def out = new StringBuilder()
        def decisions = [
            new Decision('Ship it', 'build', null, null, DecisionScope.TASK)
        ]

        when:
        BriefingSections.renderDecisions(out, inScope(decisions))

        then:
        out.toString() == "=== Decisions ===\n- unattributed: Ship it\n\n"
    }

    def "renders (none) for empty decisions"() {
        given:
        def out = new StringBuilder()

        when:
        BriefingSections.renderDecisions(out, inScope([]))

        then:
        out.toString() == "=== Decisions ===\n(none)\n\n"
    }

    def "renders the control-file section with the given ref and pre-read content verbatim"() {
        given:
        def out = new StringBuilder()

        when:
        BriefingSections.renderControlFile(out, 'instructions.md', 'Follow the coding standard.')

        then:
        out.toString() == "=== Control file (instructions.md) ===\nFollow the coding standard.\n"
    }

    def "renders whatever placeholder string the caller hands in, without opinion"() {
        given:
        def out = new StringBuilder()

        when:
        BriefingSections.renderControlFile(out, 'missing.md', '(caller-chosen placeholder)')

        then:
        out.toString() == "=== Control file (missing.md) ===\n(caller-chosen placeholder)\n"
    }

    def "renderExecutorBriefing composes all five sections in order"() {
        given:
        def out = new StringBuilder()
        def context = new TaskContext('task-1', UntrustedText.tracker('Add login page'), UntrustedText.tracker('Implement OAuth login.'),
                [
                    new Decision('Use Google OAuth only', 'build', 'alice', null, DecisionScope.TASK)
                ])
        def inputs = [
            new ArtifactInput.Internal('design-doc')
        ]
        def feedback = [
            new CheckResult(new CheckRef(0, UntrustedText.manifest('command:./gradlew test')),
            new Verdict.Fail([
                new Finding('tests are red', 'BuildSpec.groovy', null)
            ]),
            Duration.ofSeconds(1), Severity.BLOCKING, [])
        ]

        when:
        BriefingSections.renderExecutorBriefing(
                out, round(context, inputs, feedback), 'Follow the coding standard.')
        def rendered = out.toString()

        then:
        rendered == "=== Task goal ===\nAdd login page\nImplement OAuth login.\n\n" +
                "=== Input artifacts ===\n- internal: produced by design-doc\n\n" +
                "=== Prior-attempt feedback ===\n- command:./gradlew test: failed\n    * tests are red\n\n" +
                "=== Decisions ===\n- alice: Use Google OAuth only\n\n" +
                "=== Control file (instructions.md) ===\nFollow the coding standard.\n"
    }

    // FR12 of add-signal-transitions: the reason follows the goal, and the rest of the briefing is unchanged
    def "renderExecutorBriefing tells why the task stands at the stage right after the goal, and changes nothing else"() {
        given:
        def context = new TaskContext('task-1', UntrustedText.tracker('Goal'), UntrustedText.tracker(''), [])
        def reason = new EntryExplanation.BySignal(
                new EntryReason(new RuleRef('review', new Signal('needs-revision')), SignalSource.STAGE), new EntryDecision.NotGiven(), [])
        def plain = new StringBuilder()
        def told = new StringBuilder()

        when:
        BriefingSections.renderExecutorBriefing(plain, round(context, [], []), 'Do it.')
        BriefingSections.renderExecutorBriefing(told, round(context, [], [], reason), 'Do it.')

        then:
        !plain.toString().contains('Why this stage runs')
        told.toString() == plain.toString().replace('=== Input artifacts ===', '=== Why this stage runs ===\n' +
                'A signal sent the task to this stage.\n- signal: needs-revision\n- source: stage\n- from stage: review\n\n' +
                '=== Input artifacts ===')
    }

    // FR9 of add-decision-arbiter: the executor briefing renders the decisions its stage keeps, not
    //     the task's raw list — a record scoped to another stage and a superseded record are left out
    def "FR9: renderExecutorBriefing renders only the decisions in scope for its stage"() {
        given:
        def out = new StringBuilder()
        def context = new TaskContext('task-1', UntrustedText.tracker('Goal'), UntrustedText.tracker(''), [
            new Decision('plan-only wording', 'plan', 'arbiter@built-in', null, DecisionScope.STAGE),
            new Decision('old choice', 'build', 'tracker', null, DecisionScope.TASK),
            new Decision('new choice', 'build', 'tracker', null, null, DecisionScope.TASK, 2)
        ])

        when:
        BriefingSections.renderExecutorBriefing(out, round(context, [], []), 'Do it.')

        then:
        out.toString().contains("=== Decisions ===\n- tracker: new choice\n\n")
        !out.toString().contains('plan-only wording')
        !out.toString().contains('old choice')
    }

    // FR9 of add-signal-transitions: the next round reads every option the decision was chosen from
    def "renders the options the law added after the gnome's under an answered question"() {
        given:
        def out = new StringBuilder()
        def asked = new EscalationReport.DecisionNeeded(UntrustedText.agent('Which?'), new ConsultOptions([UntrustedText.agent('patch')], [
            new ConsultOption.Law(UntrustedText.manifest('Return the plan'), new Signal('plan-invalid'))
        ]))

        when:
        BriefingSections.renderDecisions(out, DecisionsInScope.of(new TaskContext('t', UntrustedText.tracker('t'), UntrustedText.tracker('b'), [
            new Decision('Return the plan', 'build', 'claude', null, asked, DecisionScope.TASK)
        ]), 'build'))

        then:
        out.toString() == '=== Decisions ===\n- question: Which?\n  options:\n    * patch\n    * Return the plan\n  reply (claude): Return the plan\n\n'
    }
}
