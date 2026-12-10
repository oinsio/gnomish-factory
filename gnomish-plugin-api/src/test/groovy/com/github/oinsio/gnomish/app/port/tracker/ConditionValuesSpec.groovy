package com.github.oinsio.gnomish.app.port.tracker

import com.github.oinsio.gnomish.domain.engine.ModelScope
import java.time.Instant
import spock.lang.Specification

/**
 * The value types of a condition task on the tracker port (FR16 of add-subscription-limit-gate):
 * the key, the reference, the record as written, the reading of a record, the listed entry and the
 * human-readable text. The port carries them unchanged and judges none of them; these features pin
 * what each refuses at construction and that each is compared by content.
 */
class ConditionValuesSpec extends Specification {

    private static final ConditionKey KEY = new ConditionKey('claude', 'default')
    private static final Instant AT = Instant.parse('2026-12-09T10:00:00Z')

    // FR16: every component of the record round-trips as written, the absent reset instant included
    def "a record exposes every component as written"() {
        when:
        def record = new ConditionRecord(KEY, 'quota', new ModelScope(['opus']), resetsAt, 2, 'factory-abc123', AT)

        then:
        record.key() == KEY
        record.reason() == 'quota'
        record.scope() == new ModelScope(['opus'])
        record.resetsAt() == resetsAt
        record.strikes() == 2
        record.recordedBy() == 'factory-abc123'
        record.recordedAt() == AT

        where:
        resetsAt << [AT.plusSeconds(3600), null]
    }

    // FR5, FR11 (D20): a condition is one limit — its identity is the record's key and model scope,
    //     compared by content, so one key with two scopes names two conditions
    def "a record's identity is its key and its model scope"() {
        given:
        def fable = new ConditionRecord(KEY, 'quota', new ModelScope(['fable']), AT, 1, 'factory-abc123', AT)
        def every = new ConditionRecord(KEY, 'credit', ModelScope.ALL, null, 0, 'factory-xyz789', AT)

        expect:
        fable.identity() == new ConditionIdentity(KEY, new ModelScope(['fable']))
        fable.identity().key() == KEY
        fable.identity().scope() == new ModelScope(['fable'])
        every.identity() == new ConditionIdentity(KEY, ModelScope.ALL)
        fable.identity() != every.identity()
        new ConditionIdentity(new ConditionKey('claude', 'work'), ModelScope.ALL) != every.identity()
    }

    // FR11: a first record counts no strike, so zero is accepted and only a negative count refused
    def "a record accepts zero strikes and refuses a negative count"() {
        expect:
        new ConditionRecord(KEY, 'credit', ModelScope.ALL, null, 0, 'factory-abc123', AT).strikes() == 0

        when:
        new ConditionRecord(KEY, 'credit', ModelScope.ALL, null, -1, 'factory-abc123', AT)

        then:
        def e = thrown(IllegalArgumentException)
        e.message.contains('strikes')
        e.message.contains('-1')
    }

    // FR16: a record with no reason or no writer names nothing a reader can act on
    def "a record refuses a blank #component"() {
        when:
        new ConditionRecord(KEY, reason, ModelScope.ALL, null, 0, recordedBy, AT)

        then:
        def e = thrown(IllegalArgumentException)
        e.message == "ConditionRecord.${component} must not be blank"

        where:
        component | reason | recordedBy
        'reason' | ' ' | 'factory-abc123'
        'recordedBy' | 'quota' | ''
    }

    // FR9, FR16: the key names one executor and one account, compared by content
    def "a key is compared by content"() {
        expect:
        new ConditionKey('claude', 'default') == KEY
        new ConditionKey('claude', 'work') != KEY
        new ConditionKey('codex', 'default') != KEY
    }

    // FR12, NFR-S1: both components are condition tokens; the refusal names the component, never
    //     the value, which may be tracker text
    def "a key refuses #component '#value', outside the condition token grammar"() {
        when:
        new ConditionKey(component == 'executor' ? value : 'claude', component == 'account' ? value : 'default')

        then:
        def e = thrown(IllegalArgumentException)
        e.message == "ConditionKey.${component} is not a condition token (${ConditionKey.tokenGrammar()})"
        !ConditionKey.isToken(value)

        where:
        component | value
        'executor' | ''
        'account' | ' '
        'executor' | 'claude code'
        'account' | '@everyone'
        'account' | '#1'
        'account' | '.team'
        'account' | 'team\n'
        'account' | 'a' * 129
        'account' | 'team/b'
    }

    // FR12: the grammar's edges — a leading letter or digit, the five marks after it, 128 characters
    def "'#value' is a condition token a key accepts"() {
        expect:
        ConditionKey.isToken(value)
        new ConditionKey(value, value).account() == value

        where:
        value << [
            'default',
            'claude@built-in',
            'team+b_2.x-y',
            '0',
            'Z',
            'a' * 128,
            'A.b_c@d+e-f'
        ]
    }

    // FR15, FR16: a condition task's identity is opaque and never blank
    def "a reference keeps its id and refuses a blank one"() {
        expect:
        new ConditionRef('github:owner/repo#7').id() == 'github:owner/repo#7'

        when:
        new ConditionRef(' ')

        then:
        def e = thrown(IllegalArgumentException)
        e.message == 'ConditionRef.id must not be blank'
    }

    // UX1: the title and the text a human reads are both required
    def "the text refuses a blank #component"() {
        expect:
        new ConditionText('held: claude', 'close this issue to end the hold').title() == 'held: claude'
        new ConditionText('held: claude', 'close this issue to end the hold').text() == 'close this issue to end the hold'

        when:
        new ConditionText(title, text)

        then:
        def e = thrown(IllegalArgumentException)
        e.message == "ConditionText.${component} must not be blank"

        where:
        component | title | text
        'title' | '' | 'close it'
        'text' | 'held: claude' | ' '
    }

    // FR16, NFR-S1: a listed entry carries its reading, readable or not, and the called-human fact
    def "a listed condition task carries its reading and its called-human fact"() {
        given:
        def ref = new ConditionRef('mem:condition-1')
        def record = new ConditionRecord(KEY, 'quota', ModelScope.ALL, AT, 0, 'factory-abc123', AT)

        when:
        def written = new ConditionTask(ref, new ConditionReading.Written(record), false)
        def unreadable = new ConditionTask(ref, new ConditionReading.Unreadable(), true)

        then:
        written.ref() == ref
        written.reading() == new ConditionReading.Written(record)
        !written.calledHuman()
        unreadable.reading() instanceof ConditionReading.Unreadable
        unreadable.calledHuman()
    }
}
