package com.github.oinsio.gnomish.adapter.tracker.github

import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.app.port.tracker.ConditionReading
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * The record line of a condition issue (task 7.3, FR5, NFR-S1 of add-subscription-limit-gate): what
 * {@link GithubConditionRecord} renders it reads back field for field, the human text below it is
 * left alone, unknown fields are ignored, and a body a human edited into anything else is listed as
 * unreadable rather than thrown.
 */
class GithubConditionRecordSpec extends Specification {

    private static final Instant AT = Instant.parse('2026-12-09T10:00:00Z')
    private static final String LINE = '<!-- gnomish-condition {"executor":"claude","account":"default",' +
    '"reason":"quota","scope":["opus"],"resetsAt":"2026-12-09T15:00:00Z","strikes":1,' +
    '"recordedBy":"gnomish-factory-x7k2q1","recordedAt":"2026-12-09T10:00:00Z"} -->'

    private static ConditionRecord record(Map overrides = [:]) {
        Map fields = [executor: 'claude', account: 'default', reason: 'quota', scope: new ModelScope(['opus']),
            resetsAt: Instant.parse('2026-12-09T15:00:00Z'), strikes: 1, recordedBy: 'gnomish-factory-x7k2q1',
            recordedAt: AT] + overrides
        new ConditionRecord(new ConditionKey(fields.executor, fields.account), fields.reason, fields.scope,
                fields.resetsAt, fields.strikes, fields.recordedBy, fields.recordedAt)
    }

    private static ConditionReading read(String body) {
        GithubConditionRecord.read(UntrustedText.tracker(body))
    }

    // FR5, NFR-S1: every field, every scope shape, a missing reset time — what is written is read
    def "FR5: a rendered record reads back as written, #shape"() {
        when:
        def body = GithubConditionRecord.render(written, 'Close this issue to end the hold.')

        then:
        read(body) == new ConditionReading.Written(written)
        body.endsWith('\nClose this issue to end the hold.')

        where:
        shape | written
        'one family and a reset time' | record()
        'every model' | record(scope: ModelScope.ALL)
        'several families' | record(scope: new ModelScope(['opus', 'claude-sonnet-5.5']))
        'no reset time' | record(resetsAt: null)
        'credit, no strikes' | record(reason: 'credit', strikes: 0)
        'a named account and executor' | record(executor: 'claude@built-in', account: 'team+b_2.x-y')
        'sub-second instants' | record(resetsAt: Instant.parse('2026-12-09T15:00:00.123456789Z'))
        'many strikes' | record(strikes: 2147483647)
    }

    def "FR5: the record line is the body's first line, in the documented shape"() {
        expect:
        GithubConditionRecord.render(record(), 'text') == LINE + '\ntext'
    }

    def "FR5: an instance id holding '>' cannot end the hidden comment early"() {
        given:
        def written = record(recordedBy: 'gnomish-->x')

        when:
        def body = GithubConditionRecord.render(written, 'text')

        then:
        !body.substring(0, body.indexOf(' -->')).contains('>')
        read(body) == new ConditionReading.Written(written)
    }

    // NFR-S1: the renderer refuses what the reader would list as unreadable
    def "NFR-S1: a record with #field outside the reader's grammar is refused at render"() {
        when:
        GithubConditionRecord.render(record((field): value), 'text')

        then:
        thrown(IllegalArgumentException)

        where:
        field | value
        'reason' | '`quota`'
        'scope' | new ModelScope(['opus\n'])
        'recordedBy' | 'a@b'
    }

    // NFR-S1: forward compatibility, and the edits a human's web form makes
    def "NFR-S1: #shape still reads"() {
        expect:
        read(body) == new ConditionReading.Written(record())

        where:
        shape | body
        'an unknown field' | LINE.replace('"strikes":1', '"strikes":1,"future":{"x":[1]}')
        'a CRLF line end' | LINE + '\r\nedited in the web form'
        'no human text' | LINE
        'surrounding spaces' | '  ' + LINE + '  \nx'
    }

    def "NFR-S1: a null reset time reads as none"() {
        expect:
        read(LINE.replace('"resetsAt":"2026-12-09T15:00:00Z"', '"resetsAt":null')) ==
                new ConditionReading.Written(record(resetsAt: null))
    }

    // NFR-S1: a body a human edited into anything else is listed as unreadable, never thrown
    def "NFR-S1: #shape is unreadable"() {
        expect:
        read(body) == new ConditionReading.Unreadable()

        where:
        shape | body
        'an empty body' | ''
        'prose only' | 'The provider is out of quota.'
        'the record on the second line' | 'x\n' + LINE
        'a blank first line' | '\n' + LINE
        'another prefix' | LINE.replace('gnomish-condition', 'gnomish')
        'no closing marker' | LINE.replace(' -->', '')
        'malformed JSON' | LINE.replace('10:00:00Z"} -->', '10:00:00Z" -->')
        'trailing tokens' | LINE.replace('} -->', '} {} -->')
        'a JSON array' | '<!-- gnomish-condition [1] -->'
        'an over-long line' | LINE.replace('"strikes":1', '"strikes":1,"pad":"' + 'p' * 4096 + '"')
        'no executor' | LINE.replace('"executor":"claude",', '')
        'no account' | LINE.replace('"account":"default",', '')
        'no reason' | LINE.replace('"reason":"quota",', '')
        'no scope' | LINE.replace('"scope":["opus"],', '')
        'a scope that is no array' | LINE.replace('["opus"]', '"opus"')
        'a family that is no string' | LINE.replace('["opus"]', '[1]')
        'a blank family' | LINE.replace('["opus"]', '[""]')
        'no strikes' | LINE.replace('"strikes":1,', '')
        'strikes as a string' | LINE.replace('"strikes":1', '"strikes":"1"')
        'fractional strikes' | LINE.replace('"strikes":1', '"strikes":1.5')
        'strikes beyond an int' | LINE.replace('"strikes":1', '"strikes":2147483648')
        'negative strikes' | LINE.replace('"strikes":1', '"strikes":-1')
        'no recordedBy' | LINE.replace('"recordedBy":"gnomish-factory-x7k2q1",', '')
        'no recordedAt' | LINE.replace(',"recordedAt":"2026-12-09T10:00:00Z"', '')
        'an executor with a space' | LINE.replace('"claude"', '"claude code"')
        'an account with a mention' | LINE.replace('"default"', '"@team"')
        'a reason with markup' | LINE.replace('"quota"', '"**quota**"')
        'an instance with a hash' | LINE.replace('gnomish-factory-x7k2q1', 'factory#1')
        'a reset time that is no instant' | LINE.replace('2026-12-09T15:00:00Z', 'tomorrow')
        'a reset time that is a number' | LINE.replace('"2026-12-09T15:00:00Z"', '1')
        'a recordedAt that is no instant' | LINE.replace('2026-12-09T10:00:00Z', 'now')
    }

    def "NFR-S1: a line of exactly the length bound is read, one beyond it is not"() {
        given:
        def padded = { int length ->
            def base = LINE.replace('"strikes":1', '"strikes":1,"pad":""')
            base.replace('"pad":""', '"pad":"' + 'p' * (length - base.length()) + '"')
        }

        expect:
        padded(GithubConditionRecord.MAX_LINE_CHARS).length() == GithubConditionRecord.MAX_LINE_CHARS
        read(padded(GithubConditionRecord.MAX_LINE_CHARS)) instanceof ConditionReading.Written
        read(padded(GithubConditionRecord.MAX_LINE_CHARS + 1)) == new ConditionReading.Unreadable()
    }
}
