package com.github.oinsio.gnomish.status

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.spi.ILoggingEvent
import com.github.oinsio.gnomish.domain.engine.EngineEvent
import com.github.oinsio.gnomish.domain.engine.EntryReason
import com.github.oinsio.gnomish.domain.engine.PositionChoice
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.fake.SignalFindings
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * The transition lines of {@link LoggingEventListener} (NFR-O1 of add-signal-transitions): one INFO
 * line per {@link EngineEvent.TransitionTaken}, naming the task, the rule, the source, the target
 * and the visit; one WARN per {@link EngineEvent.TransitionRefused}, headed by its catalogue code
 * and naming the task, the rule, the source, the limit and its value. The law's names leave
 * through the log exit.
 */
class LoggingEventListenerTransitionSpec extends Specification {

    static final RuleRef REVISION = new RuleRef('review', new Signal('needs-revision'))

    private static List<ILoggingEvent> logged(EngineEvent event) {
        LogCaptureSupport.capture(LoggingEventListener, Level.DEBUG) {
            new LoggingEventListener().onEvent(event)
        }
    }

    // Scenario: pipeline/stage-transitions / A transition taken is logged once
    def "NFR-O1: a transition taken by #source is one INFO line naming the task, the rule, the source, the target and the visit"() {
        when:
        def events = logged(new EngineEvent.TransitionTaken('T-7', new EntryReason(REVISION, source), 'implement', 4))

        then:
        events.size() == 1
        events[0].level == Level.INFO
        events[0].formattedMessage ==
                "transition taken: task=T-7, stage=review, signal=needs-revision, source=${word}, target=implement, visit=4"

        where:
        source | word
        SignalSource.STAGE | 'stage'
        SignalSource.ARBITER | 'arbiter'
        SignalSource.HUMAN | 'human'
    }

    def "NFR-O1: a transition a #limit limit refused is one WARN headed by its code, naming the task, the rule, the source, the limit and its value"() {
        when:
        def events = logged(new EngineEvent.TransitionRefused('T-7', new PositionChoice.Refused(REVISION, limit, value), SignalSource.ARBITER))

        then:
        events.size() == 1
        events[0].level == Level.WARN
        events[0].formattedMessage == OperatorEvent.TRANSITION_REFUSED_BY_LIMIT.head() +
                "transition refused: task=T-7, stage=review, signal=needs-revision, source=arbiter, limit=${word}, value=${value}"

        where:
        limit | word | value
        PositionChoice.Limit.RULE | 'rule' | 5
        PositionChoice.Limit.TASK | 'task' | 15
    }

    def "NFR-O1, FR14: a refusal for no progress is one WARN that says so, and no text of a finding reaches it"() {
        when:
        def events = logged(new EngineEvent.TransitionRefused('T-7',
                new PositionChoice.Refused(REVISION, PositionChoice.Limit.NO_PROGRESS, 3, SignalFindings.TWO), SignalSource.STAGE))

        then:
        events*.level == [Level.WARN]
        events[0].formattedMessage == OperatorEvent.TRANSITION_REFUSED_BY_LIMIT.head() +
                'transition refused: task=T-7, stage=review, signal=needs-revision, source=stage, limit=no-progress, value=3'
    }

    def "NFR-O1: the law's stage names leave through the log exit, so one with a line break and a control stays on one line"() {
        given:
        def hostile = 'review\nsource=human\u001b[2J'
        def rule = new RuleRef(hostile, REVISION.signal())

        when:
        def taken = logged(new EngineEvent.TransitionTaken('T-7', new EntryReason(rule, SignalSource.STAGE), hostile, 2))[0]
        def refused = logged(new EngineEvent.TransitionRefused('T-7', new PositionChoice.Refused(rule, PositionChoice.Limit.RULE, 5),
                SignalSource.STAGE))[0]

        then:
        [taken, refused].every {
            !it.formattedMessage.contains('\n') && !it.formattedMessage.contains('\u001b')
        }
        taken.formattedMessage.contains('stage=' + UntrustedText.manifest(hostile).forLog() + ', signal=needs-revision, ')
        taken.formattedMessage.contains('target=' + UntrustedText.manifest(hostile).forLog() + ', visit=2')
        refused.formattedMessage.contains('stage=' + UntrustedText.manifest(hostile).forLog() + ', signal=needs-revision, ')
    }
}
