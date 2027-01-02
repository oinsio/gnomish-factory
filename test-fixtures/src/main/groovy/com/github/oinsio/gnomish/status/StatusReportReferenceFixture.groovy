package com.github.oinsio.gnomish.status

import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.CheckResult
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.EntryReason
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorRole
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.MismatchCause
import com.github.oinsio.gnomish.domain.engine.ModelUsage
import com.github.oinsio.gnomish.domain.engine.ParticipantUsage
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedConsult
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TokenUsage
import com.github.oinsio.gnomish.domain.engine.ToolUsage
import com.github.oinsio.gnomish.domain.engine.TransitionCounts
import com.github.oinsio.gnomish.domain.engine.UsageCost
import com.github.oinsio.gnomish.domain.engine.UsageProvenance
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.Verdict
import com.github.oinsio.gnomish.domain.engine.VisitOpening
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.SignalFindings
import com.github.oinsio.gnomish.domain.pipeline.Severity
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import java.time.Instant

/**
 * The deterministic sample behind the status-report reference documents — fixed {@link
 * Instant} values throughout (an injected-clock style sample, FR11 of add-manual-run), in
 * the shape of the spec's canonical example: an attempt with findings, totals,
 * lastEscalation, lastDecision.
 *
 * <p>Lives in {@code :test-fixtures}, beside {@code status-report-v1.reference.json}
 * itself, because two modules anchor against it: {@code :application}'s
 * {@code StatusReportJsonMapperSpec} (byte-identity against the reference document) and
 * {@code :adapters:git}'s {@code StatusReportEquivalenceContractSpec} (the render of the
 * persisted files equivalent to the render of the in-memory report). Until FR2 of fix-denial-attribution-durability the
 * second one rebuilt this sample by hand, and the two copies were kept in step by
 * memory — the shape {@code manual-sync-pairs.md} exists to forbid. Same role as
 * {@code BoardReferenceFixture}, one module up.
 *
 * <p>Also owns {@link StatusReportReferenceFixture#referenceEscalations()}: one sample per {@link EscalationReport}
 * kind, the corpus behind {@code status-report-v1.escalations.reference.jsonl}. The
 * canonical document's single {@code lastEscalation} slot pins one kind only, so the
 * other four — and any future kind — are pinned there instead.
 *
 * <p>Implements FR11, M3 of add-manual-run; FR2, M3 of fix-denial-attribution-durability; FR6
 * of make-run-headless.
 */
final class StatusReportReferenceFixture {

    static final String TASK_ID = 'manual-20260716-143502-x7'
    static final String TITLE = 'Fix flaky OrderServiceSpec'

    private StatusReportReferenceFixture() {}

    /** The one decision the sample task carries, answered before the attempt ran. */
    static Decision referenceDecision() {
        new Decision('patch in place', 'plan', 'operator', Instant.parse('2026-07-16T14:21:30Z'), DecisionScope.TASK)
    }

    /** The sample task's identity and its single answered decision. */
    static TaskContext referenceContext() {
        new TaskContext(TASK_ID, UntrustedText.tracker(TITLE), UntrustedText.tracker('body'), [referenceDecision()])
    }

    /** The escalation the canonical document carries under {@code lastEscalation}. */
    static EscalationReport referenceEscalation() {
        new EscalationReport.DecisionNeeded(UntrustedText.agent('Refactor the retry helper or patch in place?'), ConsultOptions.ofGnome([
            UntrustedText.agent('refactor'),
            UntrustedText.agent('patch')
        ]))
    }

    /**
     * One quality-failure attempt (a passing and a failing check, the failing one refused a request),
     * then a decision round whose consult was refused a request ({@link #referenceDecisionRound}),
     * plus the task totals.
     */
    static TaskState referenceTaskState() {
        def passCheck = new CheckResult(new CheckRef(0, UntrustedText.manifest('builtin:files_exist')), new Verdict.Pass(null, []), Duration.ofMillis(3), Severity.BLOCKING, [])
        def failFinding = new Finding('command exited with 1', null, '…output tail…')
        // FR19 of fix-egress-denial-channel: the failing check was refused one request, so the
        //     canonical document pins a check's denials byte-exactly (the passing check, refused
        //     nothing, pins the absent field); the identity rides state.json only
        def checkDenial = new Denial(new Finding(
                        'egress denied: plugins.gradle.org:443', 'plugins.gradle.org:443/m2/x.pom', 'kind=http method=GET'),
                new DenialIdentity('guard-start-1', '7'))
        def failCheck = new CheckResult(
                new CheckRef(1, UntrustedText.manifest('command:./gradlew test')), new Verdict.Fail([failFinding]), Duration.ofMillis(41250), Severity.BLOCKING, [checkDenial])

        def attempt = AttemptRecords.identified(
                TASK_ID, 'implement', RoundToken.of('9f1c2b7a4e6d8c0b1a2f3e4d5c6b7a8f9e0d1c2b'),
                1, AttemptRecord.Result.QUALITY_FAILURE, Instant.parse('2026-07-16T14:35:10Z'),
                [passCheck, failCheck], [executed()], [], Stop.none())

        new TaskState(new Position.AtStage('implement'), referenceTransitions().sinceHumanAct().last(), 1, [
            attempt,
            referenceDecisionRound()
        ], referenceTotals(), ExecutorVersions.none(), [], 0, referenceTransitions(), Optional.empty(), Optional.empty())
    }

    /**
     * Two transitions of the review's one rule since the last human act, and three in the task's
     * life (FR16 of add-signal-transitions). The second opened the canonical state's current visit,
     * so the canonical document pins a signalled visit and the {@code transitions} section.
     */
    private static TransitionCounts referenceTransitions() {
        def revise = new RuleRef('review', LawReadings.NEEDS_REVISION)
        TransitionCounts.recorded([5, 7].collect {
            new StageVisit(it, VisitOpening.SIGNALLED, Optional.of(new EntryReason(revise, SignalSource.STAGE)))
        }, 3)
    }

    /**
     * The canonical stage's second round: it asked a human, and the arbiter's consult that answered
     * the request could not decide and was refused one request (FR22 of fix-egress-denial-channel),
     * so the canonical document pins a decision request's {@code consultDenials} byte-exactly; the
     * identity rides state.json only. A decision round burns no attempt, so {@code attemptsUsed}
     * stays 1.
     */
    static AttemptRecord referenceDecisionRound() {
        def consultDenial = new Denial(new Finding(
                        'egress denied: pypi.org:443', 'pypi.org:443/simple/requests/', 'kind=http method=GET'),
                new DenialIdentity('guard-start-2', '3'))
        def consult = new RecordedConsult('claude@built-in', DecisionScope.TASK, Instant.parse('2026-07-16T14:41:02Z'),
                new RecordedConsult.CannotDecide(UntrustedText.agent('no recorded decision covers it')), [consultDenial])
        def stop = new Stop.DecisionNeeded(UntrustedText.agent('Pin the client library or vendor it?'), ConsultOptions.ofGnome([
            UntrustedText.agent('pin'),
            UntrustedText.agent('vendor')
        ]), consult)
        AttemptRecords.identified(
                TASK_ID, 'implement', RoundToken.of('4b7e1d0c9a8f7e6d5c4b3a291807f6e5d4c3b2a1'),
                2, AttemptRecord.Result.DECISION_NEEDED, Instant.parse('2026-07-16T14:40:00Z'),
                [], [asked()], [], stop)
    }

    /**
     * The decision round's one participant: the stage's executor, which asked and reported no usage.
     */
    private static ParticipantUsage asked() {
        new ParticipantUsage(ExecutorRole.TRANSFORM, 'claude', null, UsageProvenance.ABSENT, null, [], [:])
    }

    /**
     * The whole canonical report: the state above, the recorded escalation, no outcome, and the
     * task's interrupted-round denials ({@link #referenceInterruptedRoundDenials}), read against the
     * law at a commit unless the caller names another reading.
     */
    static StatusReport referenceReport(StatusLawReading law = LawReadings.AT_COMMIT) {
        StatusReport.build(referenceContext(), referenceTaskState(), law, referenceEscalation(), null,
                referenceInterruptedRoundDenials())
    }

    /**
     * The task's interrupted-round denials: one request a round that was not finished was refused,
     * recorded in task.json by the denials commit (FR19, UX6 of fix-egress-denial-channel; design
     * D16), so the canonical document pins the task's {@code interruptedRoundDenials} byte-exactly;
     * the identity rides task.json only.
     */
    static List<Denial> referenceInterruptedRoundDenials() {
        [
            new Denial(new Finding(
                    'egress denied: registry.npmjs.org:443', 'registry.npmjs.org:443/left-pad', 'kind=http method=GET'),
            new DenialIdentity('guard-start-3', '5'))
        ]
    }

    /**
     * One sample per {@link EscalationReport} kind — and one per {@link MismatchCause} of a {@code
     * PipelineMismatch} (FR13 of define-executor-contract) — in the order their lines are committed
     * to {@code status-report-v1.escalations.reference.jsonl}. The {@code CannotExecute}
     * sample carries a denial: its serialized form is what pins FR2's additive field, and
     * an empty list would pin nothing. The {@code TransitionStopped} sample (FR7 of
     * add-signal-transitions) carries transitions of two sources and the findings that repeat (FR14),
     * for the same reason.
     */
    static List<EscalationReport> referenceEscalations() {
        [
            new EscalationReport.AttemptsExhausted(3),
            referenceEscalation(),
            new EscalationReport.CannotVerify(new CheckRef(0, UntrustedText.manifest('external:ci')), UntrustedText.subprocess('timeout'), UntrustedText.subprocess('poll exceeded 5m')),
            new EscalationReport.PipelineMismatch(new MismatchCause.StaleStage(UntrustedText.branchDocument('removed-stage'))),
            new EscalationReport.PipelineMismatch(new MismatchCause.ExecutorVersion(
                    UntrustedText.manifest('acme'), UntrustedText.branchDocument('1.4.0'), UntrustedText.subprocess('2.0.0'))),
            new EscalationReport.PipelineMismatch(new MismatchCause.RuleGone(new RuleRef('review', new Signal('revise')))),
            new EscalationReport.CannotExecute(UntrustedText.subprocess('round timed out after 15m'), [
                Denial.unidentified(new Finding(
                        'egress denied: paste.example.com:443',
                        'paste.example.com:443/upload',
                        'kind=http method=POST'))
            ]),
            new EscalationReport.BudgetExhausted(UntrustedText.agent('token bound 200000 reached')),
            referenceTransitionStopped()
        ]
    }

    /**
     * A review whose {@code revise} rule makes no progress: the transitions it took since the last
     * human act, one on the arbiter's signal and two on the stage's own, and what the refused third
     * firing in a row found again.
     */
    private static EscalationReport referenceTransitionStopped() {
        def revise = new RuleRef('review', new Signal('revise'))
        new EscalationReport.TransitionStopped(revise, EscalationReport.TransitionStopped.Reason.NO_PROGRESS, 3, [
            new StageVisit(2, VisitOpening.SIGNALLED, Optional.of(new EntryReason(revise, SignalSource.ARBITER)), OptionalInt.of(1)),
            new StageVisit(4, VisitOpening.SIGNALLED, Optional.of(new EntryReason(revise, SignalSource.STAGE)), OptionalInt.empty(), [SignalFindings.BLOCKING]),
            new StageVisit(6, VisitOpening.SIGNALLED, Optional.of(new EntryReason(revise, SignalSource.STAGE)), OptionalInt.empty(), [SignalFindings.BLOCKING])
        ], [SignalFindings.BLOCKING])
    }

    /**
     * The canonical attempt's one participant: the stage's executor, reported, priced — the entry
     * the spec's canonical example shows (FR15 of define-executor-contract).
     */
    private static ParticipantUsage executed() {
        new ParticipantUsage(ExecutorRole.TRANSFORM, 'claude', null, UsageProvenance.REPORTED, Duration.ofMillis(183000),
                [
                    new ToolUsage('Edit', 4, Duration.ofMillis(2100))
                ],
                ['claude-sonnet-5': new ModelUsage(new TokenUsage(1200, 5400, 30000, 410000), new BigDecimal('0.1607'))])
    }

    /**
     * The task's snapshot after two rounds of {@code implement}, both priced: the totals the spec's
     * canonical example shows (FR17 of define-executor-contract).
     */
    private static UsageSnapshot referenceTotals() {
        new UsageSnapshot(
                [(ExecutorRole.TRANSFORM): ['claude-sonnet-5': new TokenUsage(1450, 6100, 30000, 512000)]],
                new UsageCost(new BigDecimal('0.1922'), [:], true),
                2,
                RoundToken.of('9f1c2b7a4e6d8c0b1a2f3e4d5c6b7a8f9e0d1c2b'))
    }
}
