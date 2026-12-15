package com.github.oinsio.gnomish.sandbox.environment

import static com.github.oinsio.gnomish.sandbox.environment.GuardAddonHarness.REFUSAL_BODY
import static com.github.oinsio.gnomish.sandbox.environment.GuardAddonHarness.connect
import static com.github.oinsio.gnomish.sandbox.environment.GuardAddonHarness.records
import static com.github.oinsio.gnomish.sandbox.environment.GuardAddonHarness.request
import static com.github.oinsio.gnomish.sandbox.environment.GuardAddonHarness.restart

import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * The guard addon's own hooks, driven through the committed harness: the probe destination's first
 * denial per start is typed as the self-check's, and the denial cap with its overflow records at
 * powers of two (design D6, D7, D9 of fix-egress-denial-channel; FR5, FR8, NFR-S2, NFR-C1). Every
 * line the addon writes is read back by {@link GuardRecordParse}, so a field the reader would not
 * accept fails here.
 */
class GuardAddonHookSpec extends Specification {

    static final String PROBE = EgressSelfCheckProbes.DENIED_PROBE_HOST
    static final int CAP = EgressGuardConfig.DENIAL_CAP

    @TempDir
    Path tmp

    GuardAddonHarness harness() {
        new GuardAddonHarness(tmp)
    }

    // FR5, NFR-S2, D6: the self-check's probe is typed once; a later request there is a gnome's denial
    // Scenario: sandbox/sandbox-egress / A later request to the probe destination is an ordinary denial
    def "FR5: only the first denial of the probe destination in a start is the self-check's"() {
        when:
        def answers = harness().run([
            connect(PROBE),
            connect(PROBE),
            request(PROBE, 'POST', '/later')
        ])
        def read = records(answers)

        then: 'every request to the probe destination is refused'
        answers*.status == [403, 403, 403]

        and: 'the first is the self-check record, the later two are ordinary denials of that destination'
        read*.getClass() == [
            GuardRecord.SelfCheck,
            GuardRecord.Deny,
            GuardRecord.Deny
        ]
        (read[0] as GuardRecord.SelfCheck).host() == PROBE
        read[1..2].every {
            (it as GuardRecord.Deny).finding().message() == "egress denied: ${PROBE}:${it.is(read[1]) ? 443 : 80}"
        }
        (read[2] as GuardRecord.Deny).finding().details() == 'kind=http method=POST'
        read*.seq() == [1L, 2L, 3L]
    }

    // FR5, D6: the probe's typing is per start; a restarted guard types its own first probe
    // Scenario: sandbox/sandbox-egress / A restarted guard types its own first probe
    def "FR5: a fresh load of the addon types its own first denial of the probe destination"() {
        when:
        def read = records(harness().run([
            connect(PROBE),
            connect(PROBE),
            restart(),
            connect(PROBE),
            connect(PROBE)
        ]))

        then: 'each start writes a self-check record for its first probe, and a denial for the next'
        read*.getClass() == [
            GuardRecord.SelfCheck,
            GuardRecord.Deny,
            GuardRecord.SelfCheck,
            GuardRecord.Deny
        ]

        and: 'the second start has its own id and numbers its records from one'
        read[0].start() == read[1].start()
        read[2].start() == read[3].start()
        read[2].start() != read[0].start()
        read*.seq() == [1L, 2L, 1L, 2L]
    }

    // FR8, NFR-C1, D7: overflow records at powers of two only
    // Scenario: sandbox/sandbox-egress / Overflow records stay bounded
    def "FR8: ten thousand suppressed denials write the cap's denials and at most twenty overflow records"() {
        when:
        def read = records(harness().run((1..(CAP + 10_000)).collect {
            connect('storm.example')
        }))
        def denials = read.findAll { it instanceof GuardRecord.Deny }
        def overflows = read.findAll { it instanceof GuardRecord.Overflow }

        then: 'exactly the cap of denial records is written'
        denials.size() == CAP

        and: 'the overflow records are bounded, at doubling counts up to the largest power of two'
        overflows.size() <= 20
        overflows*.suppressed() == (0..13).collect { 1L << it }

        and: 'no other record is written and the numbering has no gap'
        read.size() == denials.size() + overflows.size()
        read*.seq() == (1L..(long) read.size()).toList()
    }

    // FR8, NFR-S2, D7: the cap bounds the records, never the refusal
    // Scenario: sandbox/sandbox-egress / A suppressed denial is still refused
    def "FR8: a denial past the cap gets the same refusal as one before it, on both hooks"() {
        given:
        def filling = (1..CAP).collect { connect('fill.example') }

        when:
        def answers = harness().run(filling + [
            connect('after.example'),
            request('after.example', 'GET', '/x')
        ])
        def before = answers[0]
        def after = answers[-2..-1]

        then: 'the client of a suppressed denial receives the guard refusal unchanged'
        after*.status == [403, 403]
        after*.body == [REFUSAL_BODY, REFUSAL_BODY]
        before.status == 403
        before.body == REFUSAL_BODY

        and: 'no denial record is written for them, only the overflow count'
        records([after[0]]).collect { it.getClass() } == [GuardRecord.Overflow]
        records([after[1]]).collect {
            (it as GuardRecord.Overflow).suppressed()
        } == [2L]
        after*.raised == [null, null]
    }

    // FR8, D7: the denials below the cap are written one by one; allowed traffic writes nothing
    def "FR8: below the cap each denial is a record, and an allowed destination is neither refused nor recorded"() {
        when:
        def answers = harness().run([
            connect('allowed.example'),
            request('allowed.example'),
            connect('denied.example')
        ], ['allowed.example'])

        then:
        answers*.status == [null, null, 403]
        answers[0..1]*.stderr == ['', '']
        records(answers)*.getClass() == [GuardRecord.Deny]
    }
}
