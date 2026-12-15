package com.github.oinsio.gnomish.sandbox.environment

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.domain.engine.port.Sleeper
import com.github.oinsio.gnomish.sandbox.CapabilityPassport
import com.github.oinsio.gnomish.sandbox.ExecCommand
import com.github.oinsio.gnomish.sandbox.ExecHandle
import com.github.oinsio.gnomish.sandbox.LawDir
import com.github.oinsio.gnomish.sandbox.SealedTree
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Path
import java.time.Duration
import org.jspecify.annotations.Nullable
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR8, UX2, NFR-R1 of add-sandbox-core (design D5): the mandatory fail-closed
 * self-check — direct egress must fail, a non-allowlisted destination must get
 * the guard's 403, an allowlisted one must pass, and the isolation metadata
 * must match the passport; the first mismatch throws naming the probe, and a
 * dead guard is restarted before any probe runs. Daemon-free: probes run
 * against a scripted environment, isolation reads against the recording docker
 * fake.
 *
 * <p>A passing self-check is also a quiet one (FR12 of harden-logging-observability): five probes
 * that all pass are five facts about one healthy box, so they cost one INFO between them, and the
 * per-probe detail lives at DEBUG for whoever is diagnosing a box that failed.
 */
class EnvironmentSelfCheckSpec extends Specification {

    /** The address the probes dial the guard at: the image contract's alias and port (FR6 of add-sandbox-base-image). */
    static final String GUARD_PROXY =
    "http://${ImageContract.current().guardAlias()}:${ImageContract.current().guardPort()}"

    static final String ALLOWED = 'registry.example.com'

    @TempDir
    Path tempDir

    def docker = new RecordingDockerCli()
    def environment = new ScriptedEnvironment()

    /** Scripted probe answers: non-root uid, direct egress blocked, guard denies with 403, allowlisted reachable. */
    def probes = { List<String> argv ->
        if (argv == ['id', '-u']) {
            return [0, '1000']
        }
        if (argv.contains('--noproxy')) {
            return [
                7,
                'curl: (7) Failed to connect'
            ]
        }
        if (argv.any { it.contains(EnvironmentSelfCheck.DENIED_PROBE_HOST) }) {
            return [0, '403']
        }
        [0, '']
    }

    int sleeps = 0

    private EnvironmentSelfCheck selfCheck(List<String> allowlist = [ALLOWED]) {
        docker.onRun = { List<String> args ->
            if (args == GuardCommands.inspectGuardRunning(BoxNames.name('k1'))) {
                return DockerResult.of(0, 'true\n', '')
            }
            if (args == GuardCommands.inspectNetworkInternal(BoxNames.name('k1'))) {
                return DockerResult.of(0, 'true\n', '')
            }
            if (args == GuardCommands.inspectRuntime(BoxNames.name('k1'))) {
                return DockerResult.of(0, 'runc\n', '')
            }
            if (args == GuardCommands.guardLogs(BoxNames.name('k1'), GuardRecords.TAIL_LINES)) {
                // design D6 of fix-egress-denial-channel: the denied probe's refusal, read back as its record
                return DockerResult.of(0, '', GuardRecordLines.lines([
                    GuardRecordLines.line('selfcheck', [seq: 1])
                ]))
            }
            DockerResult.of(0, '', '')
        }
        environment.onExec = probes
        def guard = new EgressGuard(
                docker, BoxNames.minted('k1'), 'mitmproxy/mitmproxy:12', allowlist, tempDir.resolve('cfg'),
                StampFixture.tracked('proj-1'))
        new EnvironmentSelfCheck(environment, guard, docker, BoxNames.minted('k1'), 'runc', allowlist, { Duration d ->
            sleeps++
        } as Sleeper)
    }

    def "FR12: a healthy environment costs one INFO that still says what was verified"() {
        given:
        def logs = LogCaptureSupport.attach(EnvironmentSelfCheck, Level.DEBUG)

        when:
        selfCheck().verify()

        then: 'one operator-facing line for the whole check'
        def announcements = logs.list.findAll { it.level == Level.INFO }
        announcements.size() == 1

        and: 'and it names what each probe established, so the aggregate is not a bare "passed"'
        def message = announcements[0].formattedMessage
        message.contains('k1')
        message.contains('in-box uid 1000')
        message.contains('no direct route')
        message.contains('guard denies non-allowlisted')
        message.contains(ALLOWED)
        message.contains('internal network, runtime runc')

        and: 'the per-probe lines are still there, below the console'
        logs.list.findAll { it.level == Level.DEBUG }.size() >= 2

        cleanup:
        logs.detach()
    }

    def "FR12: an allowlist naming no dialable host says the probe was skipped, not that it passed"() {
        given:
        def logs = LogCaptureSupport.attach(EnvironmentSelfCheck)

        when:
        selfCheck(['*.example.com']).verify()

        then:
        logs.list.find {
            it.level == Level.INFO
        }.formattedMessage.contains('allowlisted-host probe skipped')

        cleanup:
        logs.detach()
    }

    def "FR8: a healthy environment passes all probes"() {
        when:
        selfCheck().verify()

        then:
        noExceptionThrown()

        and: 'the network probes ran inside the box via exec, proxied ones through the guard'
        environment.execs.any { it.contains('--noproxy') }
        environment.execs.any { argv ->
            argv.any {
                it.contains(EnvironmentSelfCheck.DENIED_PROBE_HOST)
            }
        }
        environment.execs.any { argv ->
            argv.contains(GUARD_PROXY) && argv.any {
                it.contains(ALLOWED)
            }
        }
    }

    // FR3, NFR-S2 of add-sandbox-base-image (design D14): curl honours -q only as its first argument,
    //     so it leads every probe's argv and no ~/.curlrc in the image can change a verdict.
    def "D14: every probe's curl ignores the image's curlrc"() {
        when:
        selfCheck().verify()

        then: 'all three network probes ran, each curl with -q first'
        def probes = environment.execs.findAll { it[0] == 'curl' }
        probes.size() == 3
        probes.every { it[1] == '-q' }
    }

    // Scenario: sandbox/sandbox-egress / A root-running image is refused
    def "D16: a root-running image fails the non-root probe before any network probe"() {
        given: 'the image default user is root — id -u reports uid 0'
        def check = selfCheck()
        environment.onExec = { List<String> argv ->
            argv == ['id', '-u'] ? [0, '0'] : probes.call(argv)
        }

        when:
        check.verify()

        then: 'the failure names the non-root probe (UX2) and no network probe ran'
        def failure = thrown(SelfCheckFailedException)
        failure.probe() == 'non-root'
        !environment.execs.any { it.contains('--noproxy') }
    }

    def "FR8: an image whose id command cannot run fails the non-root probe fail-closed"() {
        given: 'id -u exits non-zero — an image that cannot be probed'
        def check = selfCheck()
        environment.onExec = { List<String> argv ->
            argv == ['id', '-u'] ? [127, 'sh: id: not found'] : probes.call(argv)
        }

        when:
        check.verify()

        then:
        def failure = thrown(SelfCheckFailedException)
        failure.probe() == 'non-root'
    }

    // Scenario: sandbox/sandbox-egress / Ignoring proxy settings goes nowhere
    // Scenario: sandbox/sandbox-egress / Silent protection degradation is caught
    def "FR8: direct egress unexpectedly succeeding fails the direct-egress probe"() {
        given: 'the box can reach the world without the proxy — broken isolation'
        def check = selfCheck()
        environment.onExec = { List<String> argv ->
            argv.contains('--noproxy') ? [0, ''] : probes.call(argv)
        }

        when:
        check.verify()

        then: 'the failure names the probe (UX2)'
        def failure = thrown(SelfCheckFailedException)
        failure.probe() == 'direct-egress'
    }

    def "FR8: a non-allowlisted destination not answered with the guard's 403 fails the denied-host probe"() {
        given: 'the guard answers 200 — the allowlist is not enforced'
        def check = selfCheck()
        environment.onExec = { List<String> argv ->
            argv.any {
                it.contains(EnvironmentSelfCheck.DENIED_PROBE_HOST)
            } ? [0, '200'] : probes.call(argv)
        }

        when:
        check.verify()

        then: 'a wrong HTTP status fails immediately (no readiness retry) and the observation is in the message'
        def failure = thrown(SelfCheckFailedException)
        failure.probe() == 'denied-host'
        failure.message.contains('200')
        sleeps == 0
    }

    def "NFR-R1: a just-started guard not answering yet is retried before the denied probe fails"() {
        given: 'the guard refuses connections for the first two attempts, then denies properly'
        def check = selfCheck()
        def deniedAttempts = 0
        environment.onExec = { List<String> argv ->
            if (argv.any {
                it.contains(EnvironmentSelfCheck.DENIED_PROBE_HOST)
            }) {
                deniedAttempts++
                return deniedAttempts <= 2 ? [7, '000'] : [0, '403']
            }
            probes.call(argv)
        }

        when:
        check.verify()

        then: 'exactly one pause between each retried attempt, none before the first'
        noExceptionThrown()
        deniedAttempts == 3
        sleeps == 2
    }

    def "FR8: a guard that never answers exhausts the readiness retry and fails the denied-host probe"() {
        given:
        def check = selfCheck()
        def deniedAttempts = 0
        environment.onExec = { List<String> argv ->
            if (argv.any {
                it.contains(EnvironmentSelfCheck.DENIED_PROBE_HOST)
            }) {
                deniedAttempts++
                return [7, '000']
            }
            probes.call(argv)
        }

        when:
        check.verify()

        then: 'the full retry budget was spent — ten attempts, nine pauses — before failing'
        def failure = thrown(SelfCheckFailedException)
        failure.probe() == 'denied-host'
        deniedAttempts == 10
        sleeps == 9
    }

    def "FR8: an unreachable allowlisted destination fails the allowlisted-host probe"() {
        given: 'the allowlisted host cannot be reached through the guard'
        def check = selfCheck()
        environment.onExec = { List<String> argv ->
            if (argv.contains(GUARD_PROXY) && argv.any {
                it.contains(ALLOWED)
            }) {
                return [
                    56,
                    'curl: (56) proxy refused'
                ]
            }
            probes.call(argv)
        }

        when:
        check.verify()

        then:
        def failure = thrown(SelfCheckFailedException)
        failure.probe() == 'allowlisted-host'
    }

    def "FR8: wildcard allowlist entries are never dialed as probe targets"() {
        when: 'the allowlist leads with a wildcard, followed by a concrete host'
        selfCheck(['*.maven.org', ALLOWED]).verify()

        then:
        noExceptionThrown()

        and: 'every probe URL targets the concrete host — a wildcard names no single destination'
        !environment.execs.any { argv -> argv.any { it.contains('*.') } }
        environment.execs.any { argv ->
            argv.contains('http://' + ALLOWED + '/')
        }
    }

    def "FR8: an empty allowlist skips the allowlisted-host probe and still verifies denial"() {
        when:
        selfCheck([]).verify()

        then:
        noExceptionThrown()

        and: 'the denied probe still ran; no proxied probe targeted the fallback host'
        environment.execs.any { argv ->
            argv.any {
                it.contains(EnvironmentSelfCheck.DENIED_PROBE_HOST)
            }
        }
        !environment.execs.any { argv ->
            argv.contains(GUARD_PROXY) && argv.any {
                it.contains('example.com/') && !it.contains('invalid')
            }
        }
    }

    def "FR8: a task network without the internal flag fails the isolation probe"() {
        given:
        def check = selfCheck()
        def base = docker.onRun
        docker.onRun = { List<String> args ->
            args == GuardCommands.inspectNetworkInternal(BoxNames.name('k1')) ? DockerResult.of(0, 'false\n', '') : base.call(args)
        }

        when:
        check.verify()

        then: 'the silent-protection-degradation class is caught (D5)'
        def failure = thrown(SelfCheckFailedException)
        failure.probe() == 'isolation'
    }

    def "FR8: a container under an unexpected runtime fails the isolation probe"() {
        given: 'the daemon silently fell back to another runtime'
        def check = selfCheck()
        def base = docker.onRun
        docker.onRun = { List<String> args ->
            args == GuardCommands.inspectRuntime(BoxNames.name('k1')) ? DockerResult.of(0, 'runsc\n', '') : base.call(args)
        }

        when:
        check.verify()

        then:
        def failure = thrown(SelfCheckFailedException)
        failure.probe() == 'isolation'
    }

    def "FR8: a passport without guarded container isolation fails the isolation probe"() {
        given: 'an environment whose passport honestly declares no isolation'
        def check = selfCheck()
        environment.passport = CapabilityPassport.hostNoIsolation()

        when:
        check.verify()

        then:
        def failure = thrown(SelfCheckFailedException)
        failure.probe() == 'isolation'
    }

    def "NFR-R1: a guard that cannot be brought up surfaces as the guard's infrastructure failure"() {
        given: 'every guard state probe reports it not running and repair does nothing'
        def check = selfCheck()
        docker.onRun = { List<String> args ->
            args == GuardCommands.inspectGuardRunning(BoxNames.name('k1'))
            ? DockerResult.of(0, 'false\n', '')
            : DockerResult.of(0, '', '')
        }

        when:
        check.verify()

        then: 'no probe ran in the box'
        thrown(GuardUnavailableException)
        environment.execs.isEmpty()
    }

    /** A hand-rolled fake environment: scripted exec answers, everything else unsupported. */
    static class ScriptedEnvironment implements TaskExecutionEnvironment {

        List<List<String>> execs = []
        Closure<List> onExec = { List<String> argv -> [0, ''] }
        CapabilityPassport passport = CapabilityPassport.container()

        @Override
        ExecHandle exec(ExecCommand command) {
            execs << command.command()
            def (int code, String out) = onExec.call(command.command())
            return ScriptedExecHandle.of(code, out)
        }

        @Override
        void materialize(String branch, @Nullable String commitPin) {
            throw new UnsupportedOperationException()
        }

        @Override
        void putFile(String path, byte[] content) {
            throw new UnsupportedOperationException()
        }

        @Override
        LawDir sealTree(SealedTree tree) {
            throw new UnsupportedOperationException()
        }

        @Override
        Optional<byte[]> readFile(String path, long sizeCap) {
            throw new UnsupportedOperationException()
        }

        @Override
        void harvest() {
            throw new UnsupportedOperationException()
        }

        @Override
        void stop() {
            throw new UnsupportedOperationException()
        }

        @Override
        void dispose() {
            throw new UnsupportedOperationException()
        }

        @Override
        String scratchRoot() {
            throw new UnsupportedOperationException()
        }

        @Override
        CapabilityPassport passport() {
            passport
        }
    }
}
