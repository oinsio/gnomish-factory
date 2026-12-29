package com.github.oinsio.gnomish.status

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.spi.ILoggingEvent
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.ConsultOption
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.EngineEvent
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.RecordedConsult
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * The consult's line of {@link LoggingEventListener} (NFR-O1 of add-decision-arbiter; design D17 as
 * amended at task 8.3): one INFO line per {@link EngineEvent.ArbiterConsulted}, spelling the task,
 * the stage and the round as fields of the line, the verdict word per recorded outcome kind, and
 * the author and the request through the log plane's exit.
 */
class LoggingEventListenerConsultSpec extends Specification {

    private static final Instant AT = Instant.parse('2026-12-06T10:00:00Z')

    private static List<ILoggingEvent> logged(EngineEvent event) {
        LogCaptureSupport.capture(LoggingEventListener, Level.DEBUG) {
            new LoggingEventListener().onEvent(event)
        }
    }

    private static EngineEvent.ArbiterConsulted consulted(
            RecordedConsult.Outcome outcome, String author = 'arb', UntrustedText question = UntrustedText.agent('Q?')) {
        new EngineEvent.ArbiterConsulted(new AttemptKey('T-7', 'design', 3),
                new RecordedConsult(author, DecisionScope.TASK, AT, outcome, []), question)
    }

    def "NFR-O1: a consult whose recorded outcome is #word logs one INFO line with every field"() {
        when:
        def events = logged(consulted(outcome))

        then:
        events.size() == 1
        events[0].level == Level.INFO
        events[0].formattedMessage ==
                "arbiter consulted: task=T-7, stage=design, round=3, verdict=${word}, author=arb, request=Q?"

        where:
        word | outcome
        'decided' | new RecordedConsult.Decided(new ConsultOption.Gnome(UntrustedText.agent('keep it')), null)
        'cannot-decide' | new RecordedConsult.CannotDecide(UntrustedText.agent('no rule'))
        'cannot-consult' | new RecordedConsult.CannotConsult(UntrustedText.factory('transport error'))
    }

    // FR20 of fix-egress-denial-channel, D20: the consult's line reads the outcome's kind and texts, never its denials
    // Scenario: sandbox/sandbox-egress / A consult's denial changes no decision
    def "FR20: a consult's denial changes nothing in its log line"() {
        given:
        def outcome = new RecordedConsult.CannotDecide(UntrustedText.agent('no rule'))
        def refused = new Denial(new Finding('egress denied: pypi.org:443', 'pypi.org:443', null), new DenialIdentity('start-1', '1'))
        def key = new AttemptKey('T-7', 'design', 3)

        when:
        def with = logged(new EngineEvent.ArbiterConsulted(key, new RecordedConsult('arb', DecisionScope.TASK, AT, outcome, [refused]),
        UntrustedText.agent('Q?')))
        def without = logged(consulted(outcome))

        then:
        with*.formattedMessage == without*.formattedMessage
        with*.level == without*.level
        !with[0].formattedMessage.contains('pypi.org')
    }

    def "NFR-O1: the request leaves its carrier through the log exit, one line, bounded"() {
        given:
        def question = UntrustedText.agent('line one\nline two ' + 'q' * 2_000)

        when:
        def message = logged(consulted(new RecordedConsult.CannotDecide(UntrustedText.agent('why')), 'arb', question))[0]
                .formattedMessage

        then:
        !message.contains('\n')
        message.endsWith('request=' + question.excerpt(LoggingEventListener.REQUEST_EXCERPT_CHARS))
        LoggingEventListener.REQUEST_EXCERPT_CHARS == 512
        question.excerpt(LoggingEventListener.REQUEST_EXCERPT_CHARS).length() <= 512
    }

    def "NFR-O1, D17: the author leaves through the log exit, so a name with a line break and a control stays on one line"() {
        given:
        def author = 'arb\nverdict=decided\u001b[2J'

        when:
        def message = logged(consulted(new RecordedConsult.CannotDecide(UntrustedText.agent('why')), author))[0]
                .formattedMessage

        then:
        !message.contains('\n')
        !message.contains('\u001b')
        message.contains('author=' + UntrustedText.manifest(author).forLog() + ', request=')
    }
}
