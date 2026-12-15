package com.github.oinsio.gnomish.sandbox.environment

import static com.github.oinsio.gnomish.sandbox.environment.GuardAddonHarness.REFUSAL_BODY
import static com.github.oinsio.gnomish.sandbox.environment.GuardAddonHarness.connect
import static com.github.oinsio.gnomish.sandbox.environment.GuardAddonHarness.records
import static com.github.oinsio.gnomish.sandbox.environment.GuardAddonHarness.request

import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * The guard addon refuses before it records, and a hook whose decision raises fails closed with a
 * {@code deny} record of kind {@code error} (design D8 of fix-egress-denial-channel; FR9, NFR-S3),
 * driven through the committed hook harness. A response set on the flow is what keeps mitmproxy
 * from opening the connection, so a 403 with no exception leaving the hook is "refused".
 */
class GuardAddonFailClosedSpec extends Specification {

    @TempDir
    Path tmp

    List<Map> run(List<Map> steps) {
        new GuardAddonHarness(tmp).run(steps, ['allowed.example'])
    }

    // FR9, NFR-S3, D8: a decision that raises is a refusal, with a deny record of kind error
    // Scenario: sandbox/sandbox-egress / A failing hook refuses
    def "FR9: a flow whose host cannot be read is refused on both hooks and recorded as an error"() {
        when:
        def answers = run([
            connect('allowed.example') + [raiseOnHost: true],
            request('allowed.example', 'GET', '/x') + [raiseOnHost: true]
        ])
        def read = records(answers)

        then: 'the client receives the guard refusal, and no exception leaves the hook'
        answers*.status == [403, 403]
        answers*.body == [REFUSAL_BODY, REFUSAL_BODY]
        answers*.raised == [null, null]

        and: 'each failure is a deny record of kind error, naming no host it could not read'
        read*.getClass() == [
            GuardRecord.Deny,
            GuardRecord.Deny
        ]
        read.collect {
            (it as GuardRecord.Deny).finding().details()
        } == ['kind=error', 'kind=error']
        (read[0] as GuardRecord.Deny).finding().message() == 'egress denied: <unreadable>:443'
        (read[1] as GuardRecord.Deny).finding().message() == 'egress denied: <unreadable>:80'
        read*.seq() == [1L, 2L]
    }

    // FR9, D8: a failing hook whose record cannot be written either still refuses
    def "FR9: a failing hook refuses even when its error record cannot be written"() {
        when:
        def answers = run([
            connect('allowed.example') + [raiseOnHost: true, failingStderr: true]
        ])

        then:
        answers*.status == [403]
        answers*.body == [REFUSAL_BODY]
        answers*.raised == [null]
    }

    // NFR-S3, D8: the refusal is set before the write, and a failed write is swallowed
    // Scenario: sandbox/sandbox-egress / The refusal does not depend on the record
    def "NFR-S3: a denial whose record cannot be written is refused all the same, and its number is spent"() {
        when:
        def answers = run([
            connect('denied.example') + [failingStderr: true],
            request('denied.example', 'POST', '/y') + [failingStderr: true],
            connect('later.example')
        ])

        then: 'both clients whose records failed receive the guard refusal, and no exception leaves the hook'
        answers[0..1]*.status == [403, 403]
        answers[0..1]*.body == [REFUSAL_BODY, REFUSAL_BODY]
        answers[0..1]*.raised == [null, null]
        answers[0..1]*.stderr == ['', '']

        and: 'they did not fall into the error path, and the next record shows the gap the reader counts'
        def read = records(answers)
        read*.getClass() == [GuardRecord.Deny]
        (read[0] as GuardRecord.Deny).finding().details() == 'kind=connect'
        read*.seq() == [3L]
    }
}
