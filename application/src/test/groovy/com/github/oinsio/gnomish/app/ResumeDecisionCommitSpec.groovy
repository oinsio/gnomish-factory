package com.github.oinsio.gnomish.app

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.SignalLine
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * {@link ResumeDecisionCommit}: the tracker reply both {@code take} media fold into a decision is
 * stamped with the park's stage — the stage the recorded position names — and the author
 * {@code tracker}, and is appended to a copy of the context.
 *
 * <p>A reply's {@code Supersedes: #<n>} line is judged against the decisions the resumed context
 * records, and a line naming none of them is one WARN naming the task and the number (D8, second
 * amendment of 2026-12-07, of add-decision-arbiter).
 *
 * <p>A reply's {@code Signal: <name>} line is judged against the law's rules for a human, and a line that
 * gives no signal is one WARN naming the task and the line (FR10, NFR-S2 of add-signal-transitions).
 *
 * <p>D12 of add-tracker-port; FR1 of make-checkpoint-gate-durable; FR18 of
 * supervise-daemon-loops-and-embed-dashboard; FR8, FR9 of add-decision-arbiter.
 */
class ResumeDecisionCommitSpec extends Specification {

    static final Instant AT = Instant.parse('2026-10-09T12:00:00Z')

    static final EscalationReport.DecisionNeeded ASKED = new EscalationReport.DecisionNeeded(
    UntrustedText.branchDocument('Refactor or patch?'),
    ConsultOptions.ofGnome([
        UntrustedText.branchDocument('refactor'),
        UntrustedText.branchDocument('patch')
    ]))

    static final TaskContext CONTEXT = new TaskContext('PROJ-1', UntrustedText.tracker('t'), UntrustedText.tracker('b'), [])

    /** build gives replan (the arbiter only) and rework (a human only), as the render's spec declares them. */
    static final PipelineDefinition SIGNALS = TransitionStoppedRenderSpec.LAW

    private static TaskContext recording(int count) {
        new TaskContext('PROJ-7', UntrustedText.tracker('t'), UntrustedText.tracker('b'), (1..<(count + 1)).collect {
            new Decision("decision ${it}", 'build', 'claude@built-in', AT, DecisionScope.STAGE)
        })
    }

    // FR1 of make-checkpoint-gate-durable: at a gate the decision belongs to the stage that passed;
    //     past the pipeline's end to no stage
    def "a reply at #position is stamped with stage #stage and the tracker author"() {
        when:
        def decision = ResumeDecisionCommit.answerFor(StartStates.inFirstVisit(position, 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none()), null, CONTEXT, 'go on', RuleFreeLaw.DEFINITION, AT).decision()

        then:
        decision.body() == 'go on'
        decision.stage() == stage
        decision.author() == 'tracker'
        decision.time() == AT // FR18 of supervise-daemon-loops-and-embed-dashboard: the caller's instant

        where:
        position | stage
        new Position.AtStage('build') | 'build'
        new Position.AwaitingApproval('release') | 'release'
        new Position.PipelineEnd() | null
    }

    // FR9 of extract-agent-round-runner: the question comes from the consumed outcome's report —
    //     a decision request only
    def "a reply consuming #consumed records question #question"() {
        when:
        def decision = ResumeDecisionCommit.answerFor(StartStates.at('build'), consumed, CONTEXT, 'refactor', RuleFreeLaw.DEFINITION, AT).decision()

        then:
        decision.answers()?.question()?.forLog() == question
        decision.answers()?.options()?.gnome()*.forLog() == options

        where:
        consumed || question | options
        new RecordedOutcome.Escalated(ASKED) || 'Refactor or patch?' | ['refactor', 'patch']
        new RecordedOutcome.Escalated(new EscalationReport.AttemptsExhausted(1)) || null | null
        new RecordedOutcome.Paused('build') || null | null
        null || null | null
    }

    // FR8, FR9 of add-decision-arbiter: the line is judged against the resumed context's decisions
    def "a reply naming record 3 of the three the context records supersedes it, and nothing is reported"() {
        given:
        def reply = 'Supersedes: #3\nPatch it after all.'
        Decision decision = null

        when:
        def logs = LogCaptureSupport.capture(ResumeDecisionCommit, Level.WARN) {
            decision = ResumeDecisionCommit.answerFor(StartStates.at('build'), null, recording(3), reply, RuleFreeLaw.DEFINITION, AT).decision()
        }

        then:
        decision.supersedes() == 3
        decision.body() == reply
        logs.isEmpty()
    }

    // Scenario: pipeline/decision-arbiter / A line naming no earlier record is reported
    // Scenario: pipeline/decision-arbiter / A mistyped line is reported
    def "a reply opening with #firstLine over three records is recorded overruling none, with one WARN naming the task and the line"() {
        given:
        def reply = firstLine + '\nPatch it after all.'
        Decision decision = null

        when:
        def logs = LogCaptureSupport.capture(ResumeDecisionCommit, Level.WARN) {
            decision = ResumeDecisionCommit.answerFor(StartStates.at('build'), null, recording(3), reply, RuleFreeLaw.DEFINITION, AT).decision()
        }

        then:
        decision.supersedes() == null
        decision.body() == reply
        logs.size() == 1
        logs[0].level == Level.WARN
        logs[0].formattedMessage.startsWith(OperatorEvent.SUPERSEDE_LINE_MISTYPED.head())
        logs[0].argumentArray.toList() == ['PROJ-7', logged]
        !(logs[0].argumentArray[1] as String).contains('\u001b')

        where:
        firstLine || logged
        'Supersedes: #7' || 'Supersedes: #7'
        'supersedes:#3' || 'supersedes:#3'
        'Supersedes:#1 \r' || 'Supersedes:#1'
        'Supersedes: #3 \u001b[31mred' || UntrustedText.tracker('Supersedes: #3 \u001b[31mred').forLog()
    }

    // D8 as amended 2026-12-07, task 5.4a: the line is tracker text, bounded and flattened at the log exit
    def "a mistyped line of any length leaves through the log exit, bounded as every tracker text"() {
        given:
        def line = 'supersedes ' + ('x' * 20_000)
        Decision decision = null

        when:
        def logs = LogCaptureSupport.capture(ResumeDecisionCommit, Level.WARN) {
            decision = ResumeDecisionCommit.answerFor(StartStates.at('build'), null, recording(3), line, RuleFreeLaw.DEFINITION, AT).decision()
        }

        then:
        decision.supersedes() == null
        logs.size() == 1
        logs[0].argumentArray[1] == UntrustedText.tracker(line).forLog()
        (logs[0].argumentArray[1] as String).length() <line.length()
    }

    // Scenario: pipeline/stage-transitions / A mistyped signal at a park is an ordinary decision
    // Scenario: pipeline/stage-transitions / A signal the law does not give to a human is not followed
    def "FR10, NFR-S2: a reply opening with #firstLine is recorded giving no signal, with one WARN naming the task and the line"() {
        given:
        def reply = firstLine + '\nLook again.'
        Decision decision = null

        when:
        def logs = LogCaptureSupport.capture(ResumeDecisionCommit, Level.WARN) {
            decision = ResumeDecisionCommit.answerFor(StartStates.at('build'), null, recording(3), reply, SIGNALS, AT).decision()
        }

        then:
        decision.signal() == Optional.empty()
        decision.supersedes() == null
        decision.body() == reply
        logs.size() == 1
        logs[0].level == Level.WARN
        logs[0].formattedMessage.startsWith(OperatorEvent.SIGNAL_LINE_UNHONOURED.head())
        logs[0].formattedMessage.contains("'${logged}'")
        logs[0].formattedMessage.contains(SignalLine.FORM)
        logs[0].argumentArray.toList() == [
            'PROJ-7',
            logged,
            SignalLine.FORM
        ]
        !logs[0].formattedMessage.contains('\u001b')

        where:
        firstLine || logged
        'signal:rework' || 'signal:rework'
        'Signal: rework \u001b[31mred' || UntrustedText.tracker('Signal: rework \u001b[31mred').forLog()
        'signal ' + 'x' * 20_000 || UntrustedText.tracker('signal ' + 'x' * 20_000).forLog()
        // the law's rule allows only the arbiter; no rule of the stage has the name
        'Signal: replan' || 'Signal: replan'
        'Signal: unknown' || 'Signal: unknown'
    }

    def "FR10: a reply opening with the line of a rule open to a human gives the signal, and nothing is reported"() {
        given:
        Decision decision = null

        when:
        def logs = LogCaptureSupport.capture(ResumeDecisionCommit, Level.WARN) {
            decision = ResumeDecisionCommit.answerFor(StartStates.at('build'), null, recording(3), 'Signal: rework\nLook again.', SIGNALS, AT).decision()
        }

        then:
        decision.signal() == Optional.of(new Signal('rework'))
        logs.isEmpty()
    }
}
