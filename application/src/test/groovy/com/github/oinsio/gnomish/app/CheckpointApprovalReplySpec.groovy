package com.github.oinsio.gnomish.app

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.ResumedWriteRefusedException
import com.github.oinsio.gnomish.app.port.TaskRepository
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.HumanAuthor
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RecordedRuleCheck
import com.github.oinsio.gnomish.domain.engine.RunChange
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TaskRun
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule
import com.github.oinsio.gnomish.status.LoggingEventListener
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * A human's reply at a gate, as {@code CheckpointApproval} applies it (rows 21, 22 and 23 of
 * add-signal-transitions' state table; design D9, D12): one write that records the decision and opens
 * the gate, one transition line, and one warning for a refused signal line. The rows themselves are
 * the task run's, pinned by {@code GateReplySpec} of {@code :domain}; the flows over git are {@code
 * RunGateReplySpec} and {@code TakeGateReplySpec}.
 */
class CheckpointApprovalReplySpec extends Specification {

    private static final Instant AT = Instant.EPOCH.plusSeconds(60)
    private static final def LAW = CheckpointMechanicsFixtures.gatedPipeline(
    new TransitionRule(new Signal('needs-revision'), 'build', [SignalSource.HUMAN] as Set, OptionalInt.empty(), Optional.empty()))

    def "row 21: a plain reply by #operation is recorded by the write that approves the gate, as #author gave it"() {
        given:
        def repository = repositoryAt(CheckpointMechanicsFixtures.gatedAt('build'))

        when:
        def approved = operation == 'approve'
                ? applied(CheckpointApproval.approve(repository, repository.run, LAW, Optional.of(reply)))
                : CheckpointApproval.continuePause(repository, repository.run, LAW, Optional.of(reply)).run()

        then:
        repository.commits == 1
        approved == repository.run
        approved.state().position() == new Position.AtStage('test')
        approved.outcome() == null
        with(approved.context().decisions().last()) {
            body() == 'Looks good.'
            it.author() == author.token()
        }

        where:
        operation | reply | author
        'approve' | GateReply.fromTracker('Looks good.', AT) | HumanAuthor.TRACKER
        'continuePause' | GateReply.fromOperator('Looks good.', AT) | HumanAuthor.OPERATOR
    }

    // Scenario: pipeline/stage-transitions / A transition taken is logged once
    def "row 22: a reply that gives a signal moves the task by it and is one transition line, with the source human"() {
        given:
        def repository = repositoryAt(CheckpointMechanicsFixtures.gatedAt('build'))
        TaskRun approved = null

        when:
        def lines = LogCaptureSupport.capture(LoggingEventListener, Level.DEBUG) {
            approved = applied(CheckpointApproval.approve(repository, repository.run, LAW,
            Optional.of(GateReply.fromTracker('Signal: needs-revision\nAgain.', AT))))
        }

        then:
        approved.state().position() == new Position.AtStage('build')
        repository.commits == 1
        lines*.formattedMessage == [
            'transition taken: task=PROJ-1, stage=build, signal=needs-revision, source=human, target=build, visit=2'
        ]
    }

    // FR10, NFR-S2: the refusal names the line once in the log and once to the human, and writes nothing
    def "row 23: a reply whose signal line gives no signal writes nothing, with one GF228 warning that names the line"() {
        given:
        def repository = repositoryAt(CheckpointMechanicsFixtures.gatedAt('build'))
        def recorded = repository.run
        GateReplyRefusedException raised = null

        when:
        def lines = LogCaptureSupport.capture(CheckpointApproval, Level.WARN) {
            try {
                CheckpointApproval.approve(repository, recorded, LAW, Optional.of(GateReply.fromOperator(' signal: go-back \nplease', AT)))
            } catch (GateReplyRefusedException e) {
                raised = e
            }
        }

        then:
        repository.commits == 0
        repository.run.is(recorded)
        lines*.formattedMessage == [
            "[GF228] resume: the reply at the gate of task PROJ-1 opens with 'signal: go-back', which is not"
            + " 'Signal: <name>' naming a signal a human may give there, so the gate was not approved and nothing was written"
        ]

        and:
        raised.openingLine().forLog() == 'signal: go-back'
        raised.mismatch().isEmpty()
        raised.cause instanceof ResumedWriteRefusedException
        raised.message == "the reply at the gate of task \"PROJ-1\" opens with 'signal: go-back', which gives no signal"
        raised.asUsageError('PROJ-1').message == ("--decision opens with 'signal: go-back', which gives no signal a human"
                + ' may give at the checkpoint of task "PROJ-1": the checkpoint was not approved and nothing was written.'
                + " Correct the line, or give a text that does not begin with the word 'signal' to approve the checkpoint")
    }

    // Scenario: pipeline/stage-transitions / A reply's signal replaces a pending signal whose rule is gone
    def "row 22: a reply's signal is applied at a gate whose pending signal lost its rule, by one commit and one transition line"() {
        given:
        def repository = repositoryAt(CheckpointMechanicsFixtures.gatedWithSignal('build'))
        TaskRun approved = null

        when:
        def lines = LogCaptureSupport.capture(LoggingEventListener, Level.DEBUG) {
            approved = CheckpointApproval.continuePause(repository, repository.run, LAW,
            Optional.of(GateReply.fromOperator('Signal: needs-revision\nAgain.', AT))).run()
        }

        then:
        repository.commits == 1
        approved == repository.run
        approved.state().position() == new Position.AtStage('build')
        lines*.formattedMessage == [
            'transition taken: task=PROJ-1, stage=build, signal=needs-revision, source=human, target=build, visit=2'
        ]
    }

    // Row 23 with the pending rule gone: neither message may promise that a plain text approves
    def "a mistyped signal line at a gate whose pending signal lost its rule is refused and carries the mismatch"() {
        given:
        def gated = CheckpointMechanicsFixtures.gatedWithSignal('build')
        def repository = repositoryAt(gated)

        when:
        CheckpointApproval.approve(repository, repository.run, LAW, Optional.of(GateReply.fromOperator('signal: go-back', AT)))

        then:
        def raised = thrown(GateReplyRefusedException)
        repository.commits == 0
        raised.mismatch() == RecordedRuleCheck.missing(LAW, gated)
        raised.mismatch().isPresent()
        raised.asUsageError('PROJ-1').message == ("--decision opens with 'signal: go-back', which gives no signal a human"
                + ' may give at the checkpoint of task "PROJ-1": the checkpoint was not approved and nothing was written.'
                + ' Correct the line, or fix the pipeline first: it no longer holds what the checkpoint rests on, so a text'
                + ' without a signal does not approve it')
    }

    // FR10: nothing was recorded, so nothing is said of the record it would have been
    def "a reply a mismatch did not record reports no line of its own"() {
        given:
        def repository = repositoryAt(CheckpointMechanicsFixtures.gatedWithSignal('build'))

        expect:
        LogCaptureSupport.capture(ResumeDecisionCommit, Level.WARN) {
            CheckpointApproval.approve(repository, repository.run, LAW, Optional.of(GateReply.fromTracker('Supersedes: #7\nGo on.', AT)))
        }.isEmpty()
    }

    // FR10: a Supersedes line that names no earlier record costs the reference, never the reply
    def "a reply whose Supersedes line names no record approves the gate, and the line is reported after the write"() {
        given:
        def repository = repositoryAt(CheckpointMechanicsFixtures.gatedAt('build'))
        TaskRun approved = null

        when:
        def lines = LogCaptureSupport.capture(ResumeDecisionCommit, Level.WARN) {
            approved = applied(CheckpointApproval.approve(repository, repository.run, LAW,
            Optional.of(GateReply.fromTracker('Supersedes: #7\nGo on.', AT))))
        }

        then:
        repository.commits == 1
        approved.state().position() == new Position.AtStage('test')
        approved.context().decisions().last().body().contains('Go on.')
        lines.size() == 1
        lines.first().formattedMessage.startsWith('[GF202]')
        lines.first().formattedMessage.contains('Supersedes: #7')
    }

    // Row 21: a reply at a gate answers no question, so an escalation the tip still records is not answered by it
    def "a reply at a gate that records an earlier question is a decision that answers no question"() {
        given:
        def asked = new EscalationReport.DecisionNeeded(
                UntrustedText.agent('Which one?'),
                ConsultOptions.ofGnome([
                    UntrustedText.agent('refactor')
                ]))
        def repository = new RunRepositoryDouble(new TaskRun(CheckpointMechanicsFixtures.context(),
                CheckpointMechanicsFixtures.gatedAt('build'), new RecordedOutcome.Escalated(asked), asked, false))

        when:
        def approved = applied(CheckpointApproval.approve(repository, repository.run, LAW, Optional.of(GateReply.fromOperator('refactor', AT))))

        then:
        approved.context().decisions().last().answers() == null
    }

    // FR3, NFR-R2 of make-checkpoint-gate-durable: a moved tip is no word about the reply
    def "a refusal that is not about the reply's signal leaves as the write threw it, with no warning: #text"() {
        given:
        def refusal = new ResumedWriteRefusedException('PROJ-1')
        def repository = Stub(TaskRepository) {
            apply(*_) >> {
                throw refusal
            }
        }
        Exception raised = null

        when:
        def lines = LogCaptureSupport.capture(CheckpointApproval, Level.WARN) {
            try {
                CheckpointApproval.approve(repository, CheckpointMechanicsFixtures.runAt(CheckpointMechanicsFixtures.gatedAt('build')),
                        LAW, Optional.of(GateReply.fromTracker(text, AT)))
            } catch (ResumedWriteRefusedException e) {
                raised = e
            }
        }

        then:
        raised.is(refusal)
        lines.isEmpty()

        where:
        text << [
            'Looks good.',
            'Supersedes: #7\nGo on.',
            'Signal: needs-revision'
        ]
    }

    private static RunRepositoryDouble repositoryAt(gated) {
        new RunRepositoryDouble(CheckpointMechanicsFixtures.runAt(gated))
    }

    /** The run of an applied answer. */
    private static TaskRun applied(RunChange answer) {
        (answer as RunChange.Applied).run()
    }
}
