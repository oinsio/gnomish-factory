package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.console.DialogConsole
import com.github.oinsio.gnomish.app.port.console.fake.ScriptedConsoleIO
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.app.take.TakeOutcomeMapper
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.EscalationKind
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.MismatchCause
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import spock.lang.Specification

/**
 * Characterisation of "does this escalation ask a human" at the sites that answer it (task 2.3 of
 * model-task-run-aggregate; D8 as amended on 2026-12-18, FR9): {@code TakeOutcomeMapper.parkReason},
 * {@code TakeLoadedBranchRoutes.isEscalationDecision} and {@code EscalationResume.resume}. Each
 * feature runs one row per escalation kind; the rows are drawn from {@code EscalationReport}'s
 * permitted subclasses, so a seventh kind has no expected answer and fails every feature until it
 * is given one.
 *
 * <p>The sites answer two questions, and D8 gives each its owner. Which park reason an escalation
 * gets is the tracker protocol's rule, owned by {@code TakeOutcomeMapper.parkReason}: {@code
 * ESCALATION} for AttemptsExhausted, DecisionNeeded and BudgetExhausted, {@code INFRA} otherwise;
 * {@code isEscalationDecision} asks it. Whether a return with no reply may continue is the task
 * run's return rule ({@code TaskRun.handle}, with {@code TaskRun.replyRequired} as its test of a
 * question): every kind but DecisionNeeded resumes with the attempts reset and no decision, and a
 * question is asked again. {@code EscalationResume.resume} applies that return and keeps one rule of
 * {@code run} alone: PipelineMismatch is an internal error. {@code ReturnRuleParkReasonSpec}
 * asserts that the two owners cannot disagree unseen. The features pin each site as it is.
 */
class EscalationAsksHumanCharacterisationSpec extends Specification {

    /** One sample report per kind, keyed by the kind's word. */
    private static final Map<String, EscalationReport> SAMPLES = [
        new EscalationReport.AttemptsExhausted(3),
        new EscalationReport.DecisionNeeded(UntrustedText.agent('which database?'), [
            UntrustedText.agent('postgres'),
            UntrustedText.agent('sqlite')
        ]),
        new EscalationReport.CannotVerify(
        new CheckRef(0, UntrustedText.manifest('command:./gradlew test')),
        UntrustedText.subprocess('timeout'), UntrustedText.subprocess('trace')),
        new EscalationReport.CannotExecute(UntrustedText.subprocess('agent crashed'), []),
        new EscalationReport.PipelineMismatch(new MismatchCause.StaleStage(UntrustedText.branchDocument('stale-stage'))),
        new EscalationReport.BudgetExhausted(UntrustedText.agent('token bound 1000')),
        new EscalationReport.TransitionStopped(
        new RuleRef('review', new Signal('needs-revision')), EscalationReport.TransitionStopped.Reason.RULE_LIMIT, 5, []),
    ].collectEntries { [(EscalationKind.word(it)): it] }

    /** Every kind there is: one per permitted subclass of the sealed report. */
    private static final List<Class<?>> KINDS = EscalationReport.permittedSubclasses.toList()

    /** {@code TakeOutcomeMapper.parkReason}: ESCALATION asks a human, INFRA does not. */
    private static final Map<String, ParkReason> TAKE_PARK_REASON = [
        (EscalationKind.ATTEMPTS_EXHAUSTED): ParkReason.ESCALATION,
        (EscalationKind.DECISION_NEEDED) : ParkReason.ESCALATION,
        (EscalationKind.CANNOT_VERIFY) : ParkReason.INFRA,
        (EscalationKind.CANNOT_EXECUTE) : ParkReason.INFRA,
        (EscalationKind.PIPELINE_MISMATCH) : ParkReason.INFRA,
        (EscalationKind.BUDGET_EXHAUSTED) : ParkReason.ESCALATION,
        (EscalationKind.TRANSITION_STOPPED): ParkReason.ESCALATION,
    ]

    /** {@code TakeLoadedBranchRoutes.isEscalationDecision}: routed through the decision dialog. */
    private static final Map<String, Boolean> TAKE_DECISION_DIALOG = [
        (EscalationKind.ATTEMPTS_EXHAUSTED): true,
        (EscalationKind.DECISION_NEEDED) : true,
        (EscalationKind.CANNOT_VERIFY) : false,
        (EscalationKind.CANNOT_EXECUTE) : false,
        (EscalationKind.PIPELINE_MISMATCH) : false,
        (EscalationKind.BUDGET_EXHAUSTED) : true,
        (EscalationKind.TRANSITION_STOPPED): true,
    ]

    /**
     * {@code EscalationResume.decide} with no {@code --decision}: {@code asks} (refused with
     * {@code DecisionRequiredException}), {@code resumes} (attempts reset, no decision) or {@code
     * internal-error} ({@code InternalErrorException}).
     */
    private static final Map<String, String> RUN_RESUME_WITHOUT_DECISION = [
        (EscalationKind.ATTEMPTS_EXHAUSTED): 'resumes',
        (EscalationKind.DECISION_NEEDED) : 'asks',
        (EscalationKind.CANNOT_VERIFY) : 'resumes',
        (EscalationKind.CANNOT_EXECUTE) : 'resumes',
        (EscalationKind.PIPELINE_MISMATCH) : 'internal-error',
        (EscalationKind.BUDGET_EXHAUSTED) : 'resumes',
        (EscalationKind.TRANSITION_STOPPED): 'asks',
    ]

    private static final TaskContext CONTEXT =
    new TaskContext('manual-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), [])
    private static final TaskState BURNED =
    StartStates.inFirstVisit(new Position.AtStage('build'), 2, [], UsageSnapshot.EMPTY, ExecutorVersions.none())

    def "the samples hold one report per escalation kind, and none other"() {
        expect:
        SAMPLES.values()*.getClass() as Set == KINDS as Set
        SAMPLES.size() == KINDS.size()
    }

    def "TakeOutcomeMapper.parkReason answers #expected for #kind"() {
        given: 'a kind with a sample and a characterised answer'
        assert report != null
        assert expected != null

        expect:
        TakeOutcomeMapper.parkReason(report) == expected

        where:
        type << KINDS
        report = SAMPLES.values().find { it.getClass() == type }
        kind = report == null ? type.simpleName : EscalationKind.word(report)
        expected = TAKE_PARK_REASON[kind]
    }

    def "TakeLoadedBranchRoutes.isEscalationDecision answers #expected for #kind"() {
        given: 'a kind with a sample and a characterised answer'
        assert report != null
        assert expected != null

        expect:
        TakeLoadedBranchRoutes.isEscalationDecision(new RecordedOutcome.Escalated(report), report) == expected

        where:
        type << KINDS
        report = SAMPLES.values().find { it.getClass() == type }
        kind = report == null ? type.simpleName : EscalationKind.word(report)
        expected = TAKE_DECISION_DIALOG[kind]
    }

    def "EscalationResume.resume without a decision #expected for #kind"() {
        given: 'a kind with a sample and a characterised answer'
        assert report != null
        assert expected != null

        and: 'a resume whose console must never be read'
        def io = new ScriptedConsoleIO() {
                    @Override
                    String readLine() {
                        throw new AssertionError('EscalationResume read the console')
                    }
                }
        def resume = new EscalationResume(new DialogConsole(io),
                Clock.fixed(Instant.parse('2026-10-06T10:00:00Z'), ZoneOffset.UTC),
                new TerminalOutcomeRender.ReturnPath(Path.of('/work/clone'), 'manual-1'))

        and: 'the return is applied over a repository whose write asks the task run'
        def escalated = new TaskOutcome.Escalated(BURNED, CONTEXT, report)

        when:
        def answer = answerOf {
            resume.resume(RunRepositoryDouble.escalated(escalated), escalated, null, RuleFreeLaw.DEFINITION)
        }

        then:
        answer == expected

        where:
        type << KINDS
        report = SAMPLES.values().find { it.getClass() == type }
        kind = report == null ? type.simpleName : EscalationKind.word(report)
        expected = RUN_RESUME_WITHOUT_DECISION[kind]
    }

    private static String answerOf(Closure<RunnerOutcomeLoop.Resumption> decide) {
        try {
            def resumption = decide()
            assert resumption.state() == BURNED.resumed()
            assert resumption.context().decisions().isEmpty()
            return 'resumes'
        } catch (DecisionRequiredException ignored) {
            return 'asks'
        } catch (InternalErrorException ignored) {
            return 'internal-error'
        }
    }
}
