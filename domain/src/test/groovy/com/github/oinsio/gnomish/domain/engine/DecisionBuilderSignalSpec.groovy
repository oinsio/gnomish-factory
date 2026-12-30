package com.github.oinsio.gnomish.domain.engine

import static com.github.oinsio.gnomish.domain.engine.TransitionCountsSpec.LAW
import static com.github.oinsio.gnomish.domain.engine.TransitionCountsSpec.NEEDS_REVISION
import static com.github.oinsio.gnomish.domain.engine.TransitionCountsSpec.PLAN_INVALID
import static com.github.oinsio.gnomish.domain.engine.TransitionCountsSpec.at
import static com.github.oinsio.gnomish.domain.engine.TransitionCountsSpec.parked

import com.github.oinsio.gnomish.domain.engine.fake.Replies
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import java.time.Instant
import spock.lang.Specification

/**
 * The signal a human's reply gives (design D7, D9 of add-signal-transitions): {@link
 * DecisionBuilder#answering} reads the reply's first non-blank line through {@link SignalLine} and
 * the decision carries the signal exactly when the law holds a rule for the stage and that signal
 * that allows the source {@code human}. Any other line that begins with {@code signal} gives none and
 * is handed back to be reported.
 *
 * <p>Implements FR10, NFR-S2 of add-signal-transitions (task 7.3).
 */
class DecisionBuilderSignalSpec extends Specification {

    private static final Instant AT = Instant.parse('2026-12-27T10:00:00Z')
    private static final Position AT_REVIEW = new Position.AtStage('review')

    private static DecisionBuilder.Answer answer(String reply, Position position = AT_REVIEW, List<Decision> recorded = []) {
        DecisionBuilder.answering(LAW, position, null, recorded, reply, HumanAuthor.TRACKER, AT)
    }

    def "FR10: a reply whose first non-blank line is the line of a rule open to a human gives the signal: #why"() {
        when:
        def answer = answer(reply, position)

        then: 'the body is the whole reply, the line included, and nothing is reported'
        answer.decision().signal() == Optional.of(signal)
        answer.decision().body() == reply
        answer.decision().supersedes() == null
        answer.unhonoured() == Optional.empty()

        where:
        why | reply | position || signal
        'the line alone' | 'Signal: needs-revision' | AT_REVIEW || NEEDS_REVISION
        'text beneath it' | 'Signal: needs-revision\nThe tests are red.' | AT_REVIEW || NEEDS_REVISION
        'blanks around it' | '\n \t\r\n  Signal: needs-revision \t\r\nThe tests are red.' | AT_REVIEW || NEEDS_REVISION
        'at a gate' | 'Signal: plan-invalid' | new Position.AwaitingApproval('review-plan') || PLAN_INVALID
        'at a side stage' | 'Signal: again' | new Position.AtStage('revise-plan') || new Signal('again')
    }

    // Scenario: pipeline/stage-transitions / A mistyped signal at a park is an ordinary decision
    // Scenario: pipeline/stage-transitions / A signal the law does not give to a human is not followed
    def "FR10, NFR-S2: a reply opening with '#line' gives no signal, and the line is handed back: #why"() {
        given:
        def reply = "\n ${line} \r\nLook again.".toString()

        when:
        def answer = answer(reply, position)

        then:
        answer.decision().signal() == Optional.empty()
        answer.decision().supersedes() == null
        answer.decision().body() == reply
        answer.unhonoured() == Optional.of(new UnhonouredLine.OfSignal(line))

        where:
        why | line | position
        'no space after the colon' | 'signal:needs-revision' | AT_REVIEW
        'another letter case of the word' | 'signal: needs-revision' | AT_REVIEW
        'another letter case, whole word' | 'SIGNAL: needs-revision' | AT_REVIEW
        'two spaces' | 'Signal:  needs-revision' | AT_REVIEW
        'text after the name' | 'Signal: needs-revision please' | AT_REVIEW
        'no name' | 'Signal:' | AT_REVIEW
        'a name outside the grammar' | 'Signal: Needs_Revision' | AT_REVIEW
        'a name past the longest' | 'Signal: ' + 'a' * 65 | AT_REVIEW
        'a word that only begins so' | 'Signals look fine' | AT_REVIEW
        'the rule allows only the arbiter' | 'Signal: replan' | AT_REVIEW
        'the stage declares no such rule' | 'Signal: plan-invalid' | AT_REVIEW
        'the stage left the pipeline' | 'Signal: needs-revision' | new Position.AtStage('gone')
        'the pipeline has ended' | 'Signal: needs-revision' | new Position.PipelineEnd()
    }

    // NG3: one reply carries one directive line, the first non-blank one
    def "FR10: only the first non-blank line is read: #reply"() {
        when:
        def answer = answer(reply, AT_REVIEW, [
            new Decision('decision 1', 'review', 'alice', AT, DecisionScope.TASK)
        ])

        then:
        answer.decision().signal() == Optional.ofNullable(signal)
        answer.decision().supersedes() == supersedes
        answer.unhonoured() == unhonoured

        where:
        reply || signal | supersedes | unhonoured
        'Signal: needs-revision\nSupersedes: #1' || NEEDS_REVISION | null | Optional.empty()
        'Supersedes: #1\nSignal: needs-revision' || null | 1 | Optional.empty()
        'Supersedes: #9\nSignal: needs-revision' || null | null | Optional.of(new UnhonouredLine.OfSupersede('Supersedes: #9'))
        'signal needs-revision\nSupersedes: #1' || null | null | Optional.of(new UnhonouredLine.OfSignal('signal needs-revision'))
        'Go on.\nSignal: needs-revision' || null | null | Optional.empty()
        'The Signal: needs-revision' || null | null | Optional.empty()
    }

    // Scenario: pipeline/stage-transitions / A reply with a signal line moves a parked task
    def "FR10: a parked question answered by a signal line is answered, and the task moves to the rule's target"() {
        given: 'a park that asks, which a bare return leaves asked'
        def run = parked(at(AT_REVIEW))
        assert run.handle(new RunCommand.ReturnWithoutReply()) instanceof RunChange.StillAsked
        def decision = answer('Signal: needs-revision\nThe tests are red.').decision()

        when:
        def moved = (run.handle(Replies.returned(decision, LAW)) as RunChange.Applied).run()

        then:
        moved.outcome() == null
        moved.context().decisions() == [decision]
        moved.state().position() == new Position.AtStage('implement')
        moved.state().visit() == new StageVisit(5, VisitOpening.SIGNALLED,
                Optional.of(new EntryReason(new RuleRef('review', NEEDS_REVISION), SignalSource.HUMAN)), OptionalInt.of(1))
    }

    def "FR10: the line a report prints for a signal is read back as that signal"() {
        expect:
        SignalLine.read(SignalLine.spell(signal)) == new SignalLine.Names(signal, SignalLine.spell(signal))

        where:
        signal << [
            NEEDS_REVISION,
            new Signal('a'),
            new Signal('0'),
            new Signal('a' * 64)
        ]
    }
}
