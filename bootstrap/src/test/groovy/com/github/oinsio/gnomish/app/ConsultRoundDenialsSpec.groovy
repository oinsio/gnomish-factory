package com.github.oinsio.gnomish.app

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.adapter.agent.RoundDenialRead
import com.github.oinsio.gnomish.adapter.agent.runner.AgentCheckBinding
import com.github.oinsio.gnomish.adapter.agent.runner.FakeDialect
import com.github.oinsio.gnomish.adapter.law.PipelineLaw
import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentSource
import com.github.oinsio.gnomish.app.port.check.FreshBoxSource
import com.github.oinsio.gnomish.app.workspace.fake.AttemptCommitWorkspaces
import com.github.oinsio.gnomish.domain.engine.ConsultOutcome
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.RecordedConsult
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.sandbox.environment.HostTaskExecutionEnvironment
import com.github.oinsio.gnomish.testfixtures.TestChildEnvironment
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Files
import java.time.Instant

/**
 * FR20, FR21, NFR-R1 of fix-egress-denial-channel (design D20): an arbiter consult's request ends
 * through the one owner of a try's end, {@link BoundTry}, so the guard of the consult's own judge box
 * is read before the box is released, and a read that throws fails no consult; the denials of every
 * try of the consult ride its outcome, and the record the asking round keeps of it. The consult runs the real
 * agent path ({@code claude}'s check half in fresh judge boxes); the box is a host environment whose
 * read of its guard the spec answers.
 */
class ConsultRoundDenialsSpec extends ConsultRoundSpecBase {

    /** What the box's guard read and the box's release did, in order. */
    final List<String> events = []

    /** The number of judge boxes built so far. */
    int built = 0

    /**
     * Boxes over a host environment whose guard read answers {@code read}, given the box's number from
     * one, and whose guard probe throws after the request in the boxes {@code deadAfter} names.
     */
    private FreshBoxSource boxes(List<Integer> deadAfter = [], Closure<List<Denial>> read) {
        [
            judgeBox: { String commit, List<String> egress ->
                int number = ++built
                def host = new HostTaskExecutionEnvironment(Files.createDirectories(root.resolve("box-${number}")),
                        new VirtualClock(), TestChildEnvironment.hostAllowlist(), consultLaunch)
                host.materialize('box', null)
                int probes = 0
                def box = new ReadAnswering(host, {
                    ->
                    events << 'read'
                    read.call(number)
                }, {
                    ->
                    if (++probes == 2 && number in deadAfter) {
                        throw new IllegalStateException('the guard of box ' + number + ' stopped')
                    }
                })
                new CheckEnvironmentSource.Acquired() {
                            TaskExecutionEnvironment environment() {
                                box
                            }

                            void close() {
                                events << 'released'
                                host.dispose()
                            }
                        }
            }
        ] as FreshBoxSource
    }

    private ConsultOutcome consult(FreshBoxSource boxes) {
        def dialect = new FakeDialect()
        consults(AgentCheckBinding.inFreshBoxes(runners(dialect), boxes), dialect, PipelineLaw.ofContent(['rules.md': RULES]))
        .consult(round(AttemptCommitWorkspaces.at('a' * 40)), REQUEST)
    }

    static final Denial REFUSED = new Denial(new Finding('egress denied: pypi.org', 'pypi.org', null), new DenialIdentity('start-1', '1'))

    private static RecordedConsult recorded(ConsultOutcome outcome) {
        RecordedConsult.of('claude', DecisionScope.TASK, Instant.parse('2026-12-13T10:00:00Z'), outcome)
    }

    // Scenario: sandbox/sandbox-egress / A consult's box is read before it is released
    // Scenario: sandbox/sandbox-egress / A refused consult shows its denial
    def "FR20, FR21: a consult's box whose guard holds a denial is read before it is released, and the consult carries the denial"() {
        when:
        def outcome = consult(boxes { int box -> [REFUSED] })

        then:
        outcome instanceof ConsultOutcome.Decided
        events == ['read', 'released']

        and: 'the outcome, and the record the asking round keeps of it, carry the denial'
        outcome.denials() == [REFUSED]
        recorded(outcome).denials() == [REFUSED]
    }

    // Scenario: sandbox/sandbox-egress / A retried consult keeps the denials of every try
    def "FR20, D14: a consult whose first box was refused a destination and lost its guard keeps that denial after the second box answers"() {
        when:
        def outcome = consult(boxes([1]) { int box ->
            box == 1 ? [REFUSED] : []
        })

        then: 'the first try failed on its environment and was issued again in a second box, each read before its release'
        built == 2
        events == [
            'read',
            'released',
            'read',
            'released'
        ]

        and: "the second try's answer stands, with the first try's denial"
        (outcome as ConsultOutcome.Decided).chosen().wording().forLog() == 'keep it'
        outcome.denials() == [REFUSED]
        recorded(outcome).denials() == [REFUSED]
    }

    // Scenario: sandbox/sandbox-egress / A consult on the host records no denial
    def "FR20: a consult with no box carries an empty denials list"() {
        given:
        def dialect = new FakeDialect()

        when:
        def outcome = consults(onHost(dialect), dialect, PipelineLaw.ofContent(['rules.md': RULES])).consult(round(copy()), REQUEST)

        then:
        outcome instanceof ConsultOutcome.Decided
        outcome.denials().isEmpty()
        recorded(outcome).denials().isEmpty()
    }

    // Scenario: sandbox/sandbox-egress / An unreadable consult guard fails no consult
    def "NFR-R1: a consult whose guard read throws stands, its box released, its record with no denial, one GF218 line naming the executor and the role"() {
        given:
        def logs = LogCaptureSupport.attach(RoundDenialRead, Level.DEBUG)

        when:
        def outcome = consult(boxes { int box ->
            throw new IllegalStateException('the guard log is gone')
        })

        then:
        (outcome as ConsultOutcome.Decided).chosen().wording().forLog() == 'keep it'
        events == ['read', 'released']
        outcome.denials().isEmpty()
        recorded(outcome).denials().isEmpty()
        logs.list.size() == 1
        logs.list[0].level == Level.WARN
        logs.list[0].formattedMessage.startsWith(OperatorEvent.CHECK_DENIALS_UNREADABLE.head())
        logs.list[0].formattedMessage.contains('role=decision executor=claude')
        logs.list[0].throwableProxy.message == 'the guard log is gone'

        cleanup:
        logs.detach()
    }

    /** A box that answers its guard read and its guard probe from the spec and delegates everything else. */
    static class ReadAnswering implements TaskExecutionEnvironment {

        @Delegate
        final TaskExecutionEnvironment inner
        final Closure<List<Denial>> read
        final Closure<Void> probe

        ReadAnswering(TaskExecutionEnvironment inner, Closure<List<Denial>> read, Closure<Void> probe) {
            this.inner = inner
            this.read = read
            this.probe = probe
        }

        @Override
        List<Denial> readDenials() {
            read.call()
        }

        @Override
        void probeGuard() {
            probe.call()
        }
    }
}
