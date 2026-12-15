package com.github.oinsio.gnomish.sandbox.environment

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR6, FR7, NFR-P1 of fix-egress-denial-channel (design D6): after the guard refused the
 * denied-destination probe with its 403, the self-check reads the refusal's {@code selfcheck}
 * record back through {@link GuardRecords}, retrying on the readiness pause within its attempt
 * budget, and rejects the box as {@code denied-host} when no record arrives. On virtual time: the
 * pauses advance a {@link VirtualClock}, so the budget is asserted as elapsed time, not waited out.
 *
 * <p>Split from {@link EnvironmentSelfCheckSpec} (over the file-size cap), whose scripted
 * environment it reuses.
 */
class EnvironmentSelfCheckProbeRecordSpec extends Specification {

    static final List<String> LOGS = GuardCommands.guardLogs(BoxNames.name('k1'), GuardRecords.TAIL_LINES)

    @TempDir
    Path tempDir

    def clock = new VirtualClock()
    def time = VirtualTimeEquipment.on(clock)
    def docker = new RecordingDockerCli()
    def environment = new EnvironmentSelfCheckSpec.ScriptedEnvironment()

    /** Each read of the guard log, in order; the last answer repeats. */
    List<DockerResult> logAnswers = []

    def setup() {
        docker.onRun = { List<String> args ->
            if (args == LOGS) {
                return logAnswers.size() > 1 ? logAnswers.remove(0) : logAnswers[0]
            }
            if (args == GuardCommands.inspectGuardRunning(BoxNames.name('k1'))
                    || args == GuardCommands.inspectNetworkInternal(BoxNames.name('k1'))) {
                return DockerResult.of(0, 'true\n', '')
            }
            args == GuardCommands.inspectRuntime(BoxNames.name('k1')) ? DockerResult.of(0, 'runc\n', '') : DockerResult.of(0, '', '')
        }
        environment.onExec = { List<String> argv ->
            if (argv == ['id', '-u']) {
                return [0, '1000']
            }
            if (argv.contains('--noproxy')) {
                return [
                    7,
                    'curl: (7) Failed to connect'
                ]
            }
            argv.any {
                it.contains(EnvironmentSelfCheck.DENIED_PROBE_HOST)
            } ? [0, '403'] : [0, '']
        }
    }

    private EnvironmentSelfCheck selfCheck() {
        def guard = new EgressGuard(
                docker, BoxNames.minted('k1'), 'mitmproxy/mitmproxy:12', [], tempDir.resolve('cfg'),
                StampFixture.tracked('proj-1'))
        new EnvironmentSelfCheck(environment, guard, docker, BoxNames.minted('k1'), 'runc', [], time.sleeper())
    }

    private static DockerResult records(List<String> lines) {
        DockerResult.of(0, '', GuardRecordLines.lines(lines))
    }

    private int logReads() {
        docker.runs.count { it == LOGS } as int
    }

    // Scenario: sandbox/sandbox-egress / A box whose probe record does not arrive is rejected
    def "FR6: a refusal whose selfcheck record never arrives rejects the box as denied-host after the budget"() {
        given: 'the guard refuses the probe, but its log holds only an ordinary denial'
        logAnswers << records([GuardRecordLines.deny(1)])

        when:
        selfCheck().verify()

        then: 'the failure names the denied-host probe and says no record was read back'
        def failure = thrown(SelfCheckFailedException)
        failure.probe() == 'denied-host'
        failure.message.contains('no selfcheck record')

        and: 'every read of the budget ran, one readiness pause between two reads'
        logReads() == EgressSelfCheckProbes.GUARD_READINESS_ATTEMPTS
        clock.instant() == Instant.EPOCH + EgressSelfCheckProbes.GUARD_READINESS_PAUSE
                .multipliedBy(EgressSelfCheckProbes.GUARD_READINESS_ATTEMPTS - 1)

        and: 'the check stopped there: the isolation probe never ran'
        !docker.runs.contains(GuardCommands.inspectNetworkInternal(BoxNames.name('k1')))
    }

    def "FR6: a refused log read rejects the box with docker's answer in the message"() {
        given:
        logAnswers << DockerResult.of(1, '', 'Error: No such container: gnomish-guard-k1-s1')

        when:
        selfCheck().verify()

        then:
        def failure = thrown(SelfCheckFailedException)
        failure.probe() == 'denied-host'
        failure.message.contains('No such container')
        logReads() == EgressSelfCheckProbes.GUARD_READINESS_ATTEMPTS
    }

    def "FR6: an unreachable runtime during the read-back is the runtime's failure, not a retried read"() {
        given:
        docker.onRun = { List<String> args ->
            throw new DockerUnavailableException('daemon gone', (Throwable) null)
        }

        when:
        new ProbeRecordReadBack(new GuardRecords(docker), BoxNames.minted('k1'), time.sleeper()).require()

        then:
        thrown(DockerUnavailableException)
        clock.instant() == Instant.EPOCH
    }

    // Scenario: sandbox/sandbox-egress / The probe record arrives and the box is accepted
    def "NFR-P1: the probe record read on the first read accepts the box with one bounded read"() {
        given:
        logAnswers << records([
            GuardRecordLines.line('selfcheck', [seq: 1])
        ])

        when:
        selfCheck().verify()

        then: 'one bounded read of the guard log, and no pause'
        noExceptionThrown()
        logReads() == 1
        LOGS.contains(Integer.toString(GuardRecords.TAIL_LINES))
        clock.instant() == Instant.EPOCH
    }

    def "FR6: a record that lags the 403 is waited for on the readiness pause"() {
        given: 'the first two reads find nothing, the third finds the record'
        logAnswers << records([]) << records([]) << records([
            GuardRecordLines.line('selfcheck', [seq: 1])
        ])
        def logs = LogCaptureSupport.attach(ProbeRecordReadBack, Level.DEBUG)

        when:
        selfCheck().verify()

        then: 'the diagnostic line counts the reads it took'
        noExceptionThrown()
        logReads() == 3
        clock.instant() == Instant.EPOCH + EgressSelfCheckProbes.GUARD_READINESS_PAUSE.multipliedBy(2)
        logs.list.any {
            it.level == Level.DEBUG && it.formattedMessage.contains('k1 after 3 read(s)')
        }

        cleanup:
        logs.detach()
    }
}
