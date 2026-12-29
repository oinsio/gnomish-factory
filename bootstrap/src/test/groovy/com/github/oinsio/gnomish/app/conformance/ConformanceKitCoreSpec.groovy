package com.github.oinsio.gnomish.app.conformance

import static com.github.oinsio.gnomish.app.conformance.KitSubjectDouble.*

import com.github.oinsio.gnomish.domain.engine.port.Sleeper
import com.github.oinsio.gnomish.executorcontract.Capability
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import com.github.oinsio.gnomish.executorcontract.ProviderHold
import com.github.oinsio.gnomish.executorcontract.Role
import com.github.oinsio.gnomish.executorcontract.SettingsSchema
import com.github.oinsio.gnomish.executorcontract.Status
import com.github.oinsio.gnomish.pendingkey.PendingKey
import java.time.Duration
import spock.lang.Specification

/**
 * FR8, FR12, FR24 of define-executor-contract (design D2, D19): the kit's core against the
 * in-process {@link KitSubjectDouble} — which cases apply, what each request asks, and how the
 * describe and settings-schema cases read what describing the candidate yielded.
 */
class ConformanceKitCoreSpec extends Specification {

    private final Sleeper sleeper = { Duration d -> } as Sleeper

    private KitReport run(KitSubjectDouble subject, Map<String, Object> pending = [:], Map<String, Object> hold = [:]) {
        new ConformanceKit(pending, hold, sleeper).run(subject)
    }

    private static String asked(KitSubjectDouble subject) {
        subject.asked.collect {
            "${it.kase.word()}:${it.op}:${it.request.role().wire()}"
        }.join(' ')
    }

    def "FR12: a conforming subject passes every case; each case asks once, in its own role, workspace and settings"() {
        given:
        def subject = new KitSubjectDouble(described: signalling(), answer: { r, k ->
            r.settings().path('hold').asBoolean() ? held(InfrastructureReason.QUOTA, new ProviderHold(1_800_000_000L, ['opus']))
            : k == null && r.settings().path('defer').asBoolean() ? result(Status.PENDING, null, 'k1') : conforming(r)
        })

        when:
        def report = run(subject, [defer: true], [hold: true])

        then:
        report.failures() == 0 && report.verdicts().values().every {
            it instanceof CaseVerdict.Passed
        }
        asked(subject) == 'transform:start:transform verdict:start:verdict decision:start:decision unknown-role:start:effect ' +
                'oversized-output:start:transform stderr-noise:start:transform non-json-stdout:start:transform ' +
                'pending-poll:start:transform pending-poll:poll:transform pending-repoll:start:transform ' +
                'pending-repoll:poll:transform pending-repoll:poll:transform quota-hold:start:transform ' +
                'unknown-request-fields:start:transform ' +
                'malformed-answer:start:decision signal:start:transform'
        subject.asked.every {
            it.request.workspace().path() == (it.op == 'poll' ? "/w/poll/${it.kase.word()}" : "/w/${it.kase.word()}").toString()
        }
        subject.asked.collect {
            it.request.settings().toString()
        }.toSet() == [
            '{}',
            '{"defer":true}',
            '{"hold":true}'
        ] as Set
        subject.asked.findAll {
            it.request.settings().size() > 0
        }*.kase.unique() == [
            KitCase.PENDING_POLL,
            KitCase.PENDING_REPOLL,
            KitCase.QUOTA_HOLD
        ]
        subject.asked.find {
            it.kase == KitCase.QUOTA_HOLD
        }.request.settings().toString() == '{"hold":true}'
        subject.asked.findAll {
            it.op == 'poll'
        }*.key == [new PendingKey('k1')] * 3
        subject.asked.find {
            it.kase == KitCase.DECISION
        }.request.roleInputs().options() == CaseRequest.OPTIONS

        and: 'FR17 of add-signal-transitions: the signal case alone offers a signal, and it offers one'
        subject.asked.findAll {
            !it.request.roleInputs().signals().empty
        }.collect {
            [
                it.kase,
                it.request.roleInputs().signals()
            ]
        } == [
            [
                KitCase.SIGNAL,
                ['conformance-signal']
            ]
        ]
    }

    def "FR8, D19: off the wire exactly the four wire-only cases are not applicable"() {
        when:
        def report = run(new KitSubjectDouble(wire: false, described: signalling()), [:], [hold: true])

        then:
        report.verdicts().findAll {
            it.value instanceof CaseVerdict.NotApplicable
        }.keySet() == KitCase.values().findAll {
            it.wireOnly()
        } as Set
        report.lines().contains('n/a  stderr-noise: the case exists only on the wire, and this executor runs in process')
        KitCase.values().findAll {
            it.wireOnly()
        }*.word() == [
            'oversized-output',
            'stderr-noise',
            'non-json-stdout',
            'unknown-request-fields'
        ]
        KitCase.values().findAll {
            it.role() != null
        }*.word() == [
            'transform',
            'verdict',
            'decision',
            'malformed-answer',
            'signal'
        ]
    }

    // Scenario: executor/conformance-kit / An executor that declares no signals skips the signal case
    // Scenario: executor/conformance-kit / A verdict-only executor skips the signal case
    // FR17 of add-signal-transitions (design D24): the describe's word decides whether the case applies
    def "FR17: with roles #roles and capabilities #capabilities the signal case reports '#line', asking the candidate #requests times"() {
        given:
        def subject = new KitSubjectDouble(described: new KitSubject.Described(describeOf(roles, capabilities), null, [], []))

        when:
        def report = run(subject)

        then:
        report.verdicts()[KitCase.SIGNAL].line(KitCase.SIGNAL) == line
        subject.asked.count { it.kase == KitCase.SIGNAL } == requests

        where:
        roles | capabilities || requests | line
        LIVE | [Capability.SIGNALS] || 1 | 'pass signal'
        LIVE | [Capability.POLL] || 0 | 'n/a  signal: the describe declares no signals capability'
        [Role.TRANSFORM] | [] || 0 | 'n/a  signal: the describe declares no signals capability'
        [Role.VERDICT] | [] || 0 | 'n/a  signal: the describe declares no signals capability'
        [Role.VERDICT] | [Capability.SIGNALS] || 0 | 'n/a  signal: the describe lists no role transform'
    }

    // Scenario: executor/conformance-kit / An executor that declares signals and gives none fails the case
    // FR17 of add-signal-transitions: a candidate that ignores roleInputs.signals fails this case alone
    def "FR17: a subject that declares signals and completes with no answer fails the signal case, naming the missing answer"() {
        given:
        def subject = new KitSubjectDouble(described: signalling(), answer: { r, k ->
            r.role() == Role.TRANSFORM ? result(Status.COMPLETED) : conforming(r)
        })

        when:
        def report = run(subject)

        then:
        report.verdicts().findAll {
            it.value instanceof CaseVerdict.Failed
        }.keySet() - [
            KitCase.PENDING_POLL,
            KitCase.PENDING_REPOLL
        ] == [KitCase.SIGNAL] as Set
        report.lines().contains("FAIL signal: completed with no answer, although the request offered the signal 'conformance-signal' and asked for a 'signal' answer")
    }

    def "FR12: with roles #roles the undeclared-role case reports '#line'"() {
        given:
        def subject = new KitSubjectDouble(described: new KitSubject.Described(describeOf(roles, []), null, [], []),
        answer: { r, k -> completed ? result(Status.COMPLETED) : failed(null) })

        expect:
        run(subject).verdicts()[KitCase.UNKNOWN_ROLE].line(KitCase.UNKNOWN_ROLE) == line

        where:
        roles | completed || line
        LIVE + [Role.EFFECT] | true || 'n/a  unknown-role: the describe lists every role'
        [
            Role.EFFECT,
            Role.VERDICT,
            Role.DECISION
        ] | true || 'FAIL unknown-role: answered completed in role transform, which its describe does not list'
        LIVE | false || 'pass unknown-role'
    }

    def "FR12, FR23: a describe without a live role, or without poll, leaves its cases not applicable"() {
        when:
        def none = run(new KitSubjectDouble(described: new KitSubject.Described(describeOf([Role.EFFECT]), null, [], [])))
        def noPoll = run(new KitSubjectDouble(described: new KitSubject.Described(describeOf(LIVE, []), null, [], [])))

        then:
        none.lines().contains('n/a  oversized-output: the describe lists no role transform, verdict or decision')
        none.lines().contains('n/a  malformed-answer: the describe lists no role decision')
        none.lines().contains('n/a  pending-poll: the describe lists no role transform, verdict or decision')
        noPoll.lines().contains('n/a  pending-poll: the describe declares no poll capability')
        none.lines().contains('n/a  pending-repoll: the describe lists no role transform, verdict or decision')
        noPoll.lines().contains('n/a  pending-repoll: the describe declares no poll capability')
    }

    // Scenario: executor/conformance-kit / Quota-hold case needs the hold settings
    // FR3 of add-subscription-limit-gate: only the operator can name the settings under which a candidate
    //     reports a hold, so without them the case asks nothing
    def "FR3: without hold settings the quota-hold case is not applicable and sends no request"() {
        given:
        def subject = new KitSubjectDouble()

        when:
        def report = run(subject, [defer: true])

        then:
        report.verdicts()[KitCase.QUOTA_HOLD] == new CaseVerdict.NotApplicable('no hold settings were given')
        report.lines().contains('n/a  quota-hold: no hold settings were given')
        !subject.asked.any { it.kase == KitCase.QUOTA_HOLD }
    }

    // FR3 of add-subscription-limit-gate: the case is judged on the start's answer and the run's breaches
    def "FR3: the quota-hold case judges the start under the hold settings: #expected"() {
        given:
        def subject = new KitSubjectDouble(answer: { r, k -> answer })

        when:
        def verdict = run(subject, [:], [hold: true]).verdicts()[KitCase.QUOTA_HOLD]

        then:
        verdict.line(KitCase.QUOTA_HOLD) == expected

        where:
        answer || expected
        held(InfrastructureReason.QUOTA, new ProviderHold(1L, ['opus'])) || 'pass quota-hold'
        held(InfrastructureReason.DEADLINE) || 'FAIL quota-hold: a start under the hold settings answered failed/infrastructure: held with the reason deadline instead of failed/infrastructure with the reason quota'
    }

    def "FR12, FR24: a refused describe answer reaches no run; describe says '#describeLine', settings-schema '#settingsLine'"() {
        given:
        def subject = new KitSubjectDouble(described: new KitSubject.Described(null, document == null ? null : tree(document), breaches, refusals))

        when:
        def report = run(subject)

        then:
        report.verdicts()[KitCase.DESCRIBE].line(KitCase.DESCRIBE) == describeLine
        report.verdicts()[KitCase.SETTINGS_SCHEMA].line(KitCase.SETTINGS_SCHEMA) == settingsLine
        report.lines().contains('n/a  transform: the factory refused the describe answer, so no run reaches the candidate')
        subject.asked == []

        where:
        document | breaches | refusals || describeLine | settingsLine
        null | [] | [] || 'FAIL describe: the factory obtained no describe answer' | NO_DOCUMENT
        '[1]' | [breach()] | ['refused'] || 'FAIL describe: ' + breach().detail() | NO_DOCUMENT
        '{"settingsSchema":{}}' | [] | ['protocol 2'] || 'FAIL describe: protocol 2' | 'pass settings-schema'
        REMOTE | [] | ['cannot use it'] || 'pass describe' | 'FAIL settings-schema: cannot use it'
        REMOTE | [] | [] || 'pass describe' | 'FAIL settings-schema: the factory cannot use the settings schema: ' + unusable()
        REQUIRED | [] | [] || 'pass describe' | "FAIL settings-schema: the settings schema rejects the settings the kit sends (rule 'required'): " + rejected()
    }

    def "FR8, FR12: an accepted answer whose settings schema refuses the kit's settings reaches no run, as the preflight's refusal would"() {
        given:
        def subject = new KitSubjectDouble(described: new KitSubject.Described(describeOf(), tree(REQUIRED), [], []))

        when:
        def report = run(subject)

        then:
        report.verdicts()[KitCase.SETTINGS_SCHEMA] instanceof CaseVerdict.Failed
        report.verdicts()[KitCase.DESCRIBE] instanceof CaseVerdict.Passed
        report.lines().contains('n/a  transform: the settings schema refuses the settings the kit sends, so no run reaches the candidate')
        report.verdicts().findAll {
            !(it.key in [
                KitCase.DESCRIBE,
                KitCase.SETTINGS_SCHEMA
            ])
        }.values().every {
            it instanceof CaseVerdict.NotApplicable
        }
        subject.asked == []
    }

    def "FR24: a describe breach fails the describe case although the factory accepted the answer"() {
        when:
        def report = run(new KitSubjectDouble(described: new KitSubject.Described(describeOf(), tree('{"settingsSchema":{}}'), [breach()], [])))

        then:
        report.verdicts()[KitCase.DESCRIBE] == new CaseVerdict.Failed(breach().detail())
        report.verdicts()[KitCase.TRANSFORM] instanceof CaseVerdict.Passed
    }

    private static final String NO_DOCUMENT = 'n/a  settings-schema: the candidate wrote no describe document to read a settings schema from'
    private static final String REMOTE = '{"settingsSchema":{"$ref":"https://x.example/s.json"}}'
    private static final String REQUIRED = '{"settingsSchema":{"required":["n"]}}'

    private static String unusable() {
        SettingsSchema.judge(tree(REMOTE).path('settingsSchema'), [:]).reason().excerpt(300)
    }

    private static String rejected() {
        SettingsSchema.judge(tree(REQUIRED).path('settingsSchema'), [:]).violations().first().explanation().excerpt(300)
    }
}
