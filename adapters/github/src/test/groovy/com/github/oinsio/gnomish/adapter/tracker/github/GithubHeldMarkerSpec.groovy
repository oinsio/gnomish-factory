package com.github.oinsio.gnomish.adapter.tracker.github

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * The held marker's codec (FR9, FR16, NFR-S1 of
 * add-subscription-limit-gate): a {@code held} marker carries its condition as the {@code executor},
 * {@code account} and {@code scope} fields of the hidden line (design D20), the first two held to the
 * condition token grammar and the scope written and read by the one owner of a scope's JSON form on
 * GitHub, {@code GithubConditionRecord}, on the way out and on the way back; a held marker naming no readable condition is dropped with the
 * dropped-marker warning. The held fact read from a thread is {@code GithubHeldFactSpec}'s.
 *
 * <p>Implements FR9, FR16 of add-subscription-limit-gate.
 */
class GithubHeldMarkerSpec extends Specification {

    private static final ConditionKey KEY = new ConditionKey('claude', 'default')
    private static final ConditionIdentity ALL = new ConditionIdentity(KEY, ModelScope.ALL)
    private static final ConditionIdentity FAMILY = new ConditionIdentity(KEY, new ModelScope(['fable', 'opus']))
    private static final Instant AT = Instant.parse('2026-12-09T10:00:00Z')

    private static String heldLine(String extra) {
        '<!-- gnomish {"kind":"held","instance":"gnomish-factory-x7k2q1","at":"2026-12-09T10:00:00Z",' +
                '"version":1' + extra + '} -->\nheld until 15:00'
    }

    // FR9, D20: the condition rides the hidden line as three fields — executor, account and the
    //     scope in the condition record's own JSON form — and the note is the human text
    def "a held marker renders its condition as executor, account and #label scope, and reads all back"() {
        when:
        def body = GithubMarker.render(
                GithubMarkerJson.fields(GithubMarkerKind.HELD, 'gnomish-factory-x7k2q1', AT, null, null, null, held),
                'held until 15:00')

        then:
        body == heldLine(',"executor":"claude","account":"default","scope":' + scope)
        def parsed = GithubMarker.parse(body).get()
        parsed.kind() == GithubMarkerKind.HELD
        parsed.held() == held
        parsed.humanText() == UntrustedText.tracker('held until 15:00')

        where:
        label | held | scope
        'all-model' | ALL | '[]'
        'family' | FAMILY | '["fable","opus"]'
    }

    // D20: the marker's scope and the condition record's are one JSON form, written by one function
    def "the held marker's scope is the form the condition record writes"() {
        expect:
        GithubMarkerJson.fields(GithubMarkerKind.HELD, 'gnomish-factory-x7k2q1', AT, null, null, null, FAMILY).scope() ==
                GithubConditionRecord.scopeJson(FAMILY.scope())
    }

    def "a marker of any other kind carries no condition fields"() {
        expect:
        !GithubMarker.render(GithubMarkerKind.NOTE, 'gnomish-factory-x7k2q1', AT, 'n').contains('executor')
        GithubMarker.parse(GithubMarker.render(GithubMarkerKind.NOTE, 'gnomish-factory-x7k2q1', AT, 'n')).get().held() == null
    }

    // FR9, NFR-S1: a held marker whose condition cannot be read is dropped from every fold, loudly
    def "a held marker naming no readable condition is dropped with a warning (#label)"() {
        given:
        def logs = LogCaptureSupport.attach(GithubMarker)

        when:
        def parsed = GithubMarker.parse(heldLine(extra as String))
        def events = List.copyOf(logs.list)
        logs.detach()

        then:
        parsed.isEmpty()
        def warnings = events.findAll { it.level == Level.WARN }
        warnings.size() == 1
        warnings[0].formattedMessage.startsWith(OperatorEvent.MARKER_COMMENT_DROPPED.head())
        warnings[0].formattedMessage.contains(reason as String)

        where:
        label | extra | reason
        'no condition' | '' | 'names no condition'
        'executor only' | ',"executor":"claude","scope":[]' | 'names no condition'
        'account only' | ',"account":"default","scope":[]' | 'names no condition'
        'no scope' | ',"executor":"claude","account":"default"' | 'names no condition'
        'forged executor' | ',"executor":"@everyone","account":"default","scope":[]' | 'not a value this version understands'
        'forged account' | ',"executor":"claude","account":"a b","scope":[]' | 'not a value this version understands'
        'forged family' | ',"executor":"claude","account":"default","scope":["@x"]' | 'not a value this version understands'
        'scope not an array' | ',"executor":"claude","account":"default","scope":"fable"' | 'not a value this version understands'
        'null scope' | ',"executor":"claude","account":"default","scope":null' | 'not a value this version understands'
    }
}
