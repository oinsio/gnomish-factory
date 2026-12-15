package com.github.oinsio.gnomish.sandbox.environment

import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * What a crash does to the guard's denial report and to the guard itself, daemon-free against the
 * recording docker fake. A denial nobody read before a round died belongs to the read that next
 * collects it, which repeats nothing an earlier read returned; a guard container that died is
 * started again by the next {@code ensureRunning}, which every box's self-check runs before use.
 *
 * <p>FR1, FR5 of fix-denial-attribution-durability; NFR-R1 of add-sandbox-core.
 */
class EgressGuardRecoverySpec extends Specification {

    @TempDir
    Path tempDir

    def docker = new RecordingDockerCli()
    def log = []
    boolean running = true

    def setup() {
        docker.onRun = { List<String> args ->
            if (args[0] == 'image') {
                return ok('null')
            }
            if (args == GuardCommands.inspectGuardRunning(BoxNames.name('k1'))) {
                return ok("${running}\n")
            }
            if (args == GuardCommands.startGuard(BoxNames.name('k1'))) {
                running = true
            }
            args[0] == 'logs' ? DockerResult.of(0, '', GuardRecordLines.lines(log)) : ok('')
        }
    }

    private EgressGuard guard() {
        new EgressGuard(docker, BoxNames.minted('k1'), 'mitmproxy/mitmproxy:12', ['registry.example.com'], tempDir.resolve('guard-cfg'),
        StampFixture.tracked('proj-1'))
    }

    private static DockerResult ok(String stdout) {
        DockerResult.of(0, stdout, '')
    }

    /** The guard writes its next denial record, numbered after the ones before it. */
    private void deny(String host) {
        log << GuardRecordLines.line('deny', [seq: log.size() + 1, kind: 'connect', host: host, port: 443, method: null, path: null])
    }

    private static List<String> messages(EgressGuard g) {
        g.readDenials()*.finding()*.message()
    }

    // FR5 of fix-denial-attribution-durability: the report follows the read, not the event time.
    //     Since a box serves one attempt (ADR 0021) and no guard outlives its process as a live one
    //     (design D10 of fix-egress-denial-channel), the next read of a denial left unread is the
    //     same guard's next read; a kept guard is read by the resume instead (KeptBoxSettlementSpec)
    // Scenario: sandbox/sandbox-egress / A denial is attributed to the round whose read collected it
    def "FR5: a denial left unread by a crash is reported by the read of the round after it"() {
        given: 'round 1 read its denial; round 2 was denied, then died before its read'
        def g = guard()
        deny('first.example.com')
        g.readDenials()
        deny('unread.example.com')

        when: 'the next read of the guard runs'
        def nextRound = messages(g)

        then: 'the unread denial is that round\'s, and the one already recorded is not repeated'
        nextRound == [
            'egress denied: unread.example.com:443'
        ]
    }

    // NFR-R1 of add-sandbox-core: the retry's box runs ensureRunning in its self-check, before any probe
    // Scenario: sandbox/sandbox-egress / Guard crash burns no attempt
    def "NFR-R1: a guard container that died is started again by the next ensureRunning"() {
        given: 'the guard crashed: its container exists but no longer runs'
        running = false

        when:
        guard().ensureRunning()

        then: 'it was restarted in place, not recreated'
        docker.runs.contains(GuardCommands.startGuard(BoxNames.name('k1')))
        running
        !docker.runs.any { it.first() == 'run' }
    }

    // NFR-R1 of add-sandbox-core, D14 of tighten-spec-contract: the round's close probes the guard,
    //     so a guard that died mid-round surfaces as infrastructure. The probe, not the denial read:
    //     the read is fail-open by its own scenario ("An unreadable denial source fails no attempt
    //     and no report"), so the probe is the detector beside it (F85).
    // Scenario: sandbox/sandbox-egress / Guard crash burns no attempt
    def "NFR-R1: the close-of-round probe of a guard that died mid-round reports it unavailable"() {
        given: 'the guard died while the round ran'
        running = false

        when:
        guard().probeRunning()

        then: 'an infrastructure failure naming the guard container'
        def e = thrown(GuardUnavailableException)
        e.message.contains(FactoryDockerLabels.guardName(BoxNames.name('k1')))

        and: 'D14: the probe does not restart the guard; the next materialize does'
        !docker.runs.contains(GuardCommands.startGuard(BoxNames.name('k1')))
        !running
    }

    // D14 of tighten-spec-contract: a guard container that is gone altogether is dead too, and the
    //     runtime's own answer rides the message
    def "D14: the probe of a guard whose container is missing reports it unavailable with docker's answer"() {
        given:
        docker.onRun = { List<String> args ->
            args == GuardCommands.inspectGuardRunning(BoxNames.name('k1')) ? DockerResult.of(1, '', 'No such object: gnomish-guard-k1') : ok('')
        }

        when:
        guard().probeRunning()

        then:
        def e = thrown(GuardUnavailableException)
        e.message.contains('missing')
        e.message.contains('No such object')
        docker.runs == [
            GuardCommands.inspectGuardRunning(BoxNames.name('k1'))
        ]
    }

    // D14 of tighten-spec-contract: a live guard passes the probe with one inspect and nothing else
    def "D14: the probe of a running guard passes with a single inspect"() {
        when:
        guard().probeRunning()

        then:
        notThrown(GuardUnavailableException)
        docker.runs == [
            GuardCommands.inspectGuardRunning(BoxNames.name('k1'))
        ]
    }
}
