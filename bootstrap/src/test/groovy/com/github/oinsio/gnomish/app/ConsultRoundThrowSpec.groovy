package com.github.oinsio.gnomish.app

import ch.qos.logback.classic.Level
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
 * FR23, NFR-R1 of fix-egress-denial-channel (design D21): an arbiter consult whose request throws
 * after its judge box was bound is a consult that could not be consulted, carrying the denials read
 * from that box before its release, and is not issued again; a throw of the binding itself comes before
 * any box and propagates. The consult runs the real agent path ({@code claude}'s check half in fresh
 * judge boxes) over a host environment whose guard read the spec answers.
 */
class ConsultRoundThrowSpec extends ConsultRoundSpecBase {

    static final Denial REFUSED = new Denial(new Finding('egress denied: pypi.org', 'pypi.org', null), new DenialIdentity('start-1', '1'))

    final List<String> events = []
    int built = 0

    /** Judge boxes whose guard read answers {@link #REFUSED}, each read and release recorded. */
    private FreshBoxSource boxes() {
        [
            judgeBox: { String commit, List<String> egress ->
                built++
                def host = new HostTaskExecutionEnvironment(Files.createDirectories(root.resolve("box-${built}")),
                        new VirtualClock(), TestChildEnvironment.hostAllowlist(), consultLaunch)
                host.materialize('box', null)
                def box = new ConsultRoundDenialsSpec.ReadAnswering(host, {
                    ->
                    events << 'read'
                    [REFUSED]
                }, { -> })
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

    // Scenario: sandbox/sandbox-egress / A consult whose request threw keeps its denials
    def "FR23: a consult whose request threw after a denial cannot consult, carries the denial in its record, and is issued once"() {
        given:
        def logs = LogCaptureSupport.attach(BoundTry, Level.DEBUG)
        launchFailure = new IllegalStateException('the launch broke')

        when:
        def outcome = consult(boxes())

        then:
        def cannot = outcome as ConsultOutcome.CannotConsult
        cannot.reason().forLog().startsWith('no-result: ')
        outcome.denials() == [REFUSED]
        RecordedConsult.of('claude', DecisionScope.TASK, Instant.parse('2026-12-13T10:00:00Z'), outcome).denials() == [REFUSED]
        built == 1
        events == ['read', 'released']

        and:
        logs.list.size() == 1
        logs.list[0].level == Level.ERROR
        logs.list[0].formattedMessage.startsWith(OperatorEvent.BOUND_TRY_THREW.head())
        logs.list[0].formattedMessage.contains('role=decision executor=claude')
        logs.list[0].throwableProxy.message == 'the launch broke'

        cleanup:
        logs.detach()
    }

    def "FR23: a throw of the consult's binding comes before any box and propagates"() {
        given:
        FreshBoxSource broken = [
            judgeBox: { String commit, List<String> egress ->
                new CheckEnvironmentSource.Acquired() {
                    TaskExecutionEnvironment environment() {
                        throw new IllegalStateException('the binding broke')
                    }

                    void close() {
                        events << 'released'
                    }
                }
            }
        ] as FreshBoxSource

        when:
        consult(broken)

        then:
        def thrown = thrown(IllegalStateException)
        thrown.message == 'the binding broke'
        !events.contains('read')
    }
}
