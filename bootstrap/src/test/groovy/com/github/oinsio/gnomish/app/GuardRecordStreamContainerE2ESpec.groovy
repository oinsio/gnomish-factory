package com.github.oinsio.gnomish.app

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.sandbox.environment.EgressGuardConfig
import com.github.oinsio.gnomish.sandbox.environment.GuardImageAvailability
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import spock.lang.IgnoreIf
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

/**
 * Task 9.1 of fix-egress-denial-channel (M1, M2, M5; FR1, FR2, FR8, NFR-S1, NFR-C1, NFR-O1), against a
 * real daemon and the pinned guard image through the run's production round box: records travel on the
 * guard's standard error and the guard process stays quiet, so allowed traffic displaces no denial from
 * the read's bounded tail, a request carrying a record text yields no finding, and a storm of denials is
 * capped at the source and counted; the reader drops no line. Each feature prints its numbers on one
 * {@code measured:} line (Q1 of the proposal). Skips cleanly with no daemon or no guard image.
 */
@Timeout(value = 600, unit = TimeUnit.SECONDS)
@IgnoreIf(
value = {
    !GuardImageAvailability.available()
},
reason = 'Docker daemon or guard image unavailable — Docker is a dev/CI prerequisite for the container E2E layer')
class GuardRecordStreamContainerE2ESpec extends Specification {

    @TempDir
    Path tempDir

    GuardRecordStreamWorld world

    LogCaptureSupport warnings = LogCaptureSupport.attach('com.github.oinsio.gnomish.sandbox.environment', Level.WARN)

    def cleanup() {
        warnings.detach()
        world?.cleanup()
    }

    // Scenario: sandbox/sandbox-egress / Allowed traffic does not displace a denial
    def "M1: 1200 allowed requests after 7 denied ones leave all 7 denials in the round's read, and no line dropped"() {
        given:
        world = new GuardRecordStreamWorld(tempDir, 'FLOOD')
        def hosts = (1..7).collect { "denied-${it}.gnomish.invalid".toString() }

        when: 'the round is refused seven destinations, then sends 1200 allowed requests — more than the read\'s tail bound'
        def refused = hosts.collectMany { world.statuses("http://${it}/") }
        def allowed = world.statuses(world.allowed('/?n=[1-1200]'))
        def records = world.awaitRecords {
            GuardRecordStreamWorld.deniedHosts(it).size() == 7
        }
        def log = world.guardLog()
        def findings = world.round.readDenials()*.finding()
        println "measured: M1 allowed=${allowed.size()} refused=${refused.size()} denialsRead=${findings.size()}" +
                " stdoutLines=${log.stdout.size()} stderrLines=${log.stderr.size()} records=${records.size()}" +
                " dropped=${GuardRecordStreamWorld.coded(warnings, OperatorEvent.GUARD_DENIAL_EVENTS_DROPPED).size()}"

        then: 'every request got its answer from the guard'
        refused == ['403'] * 7
        allowed.size() == 1200
        allowed.every { it == '200' }

        and: 'the round\'s read returns all seven denials and nothing else'
        findings.size() == 7
        hosts.every { host ->
            findings.count {
                it.message().contains(host)
            } == 1
        }

        and: 'the guard process wrote no line per flow, and every line of the record stream is a record'
        log.stdout.size() < 50
        records.size() == log.stderr.size()
        GuardRecordStreamWorld.deniedHosts(records) == hosts
        warnings.list.isEmpty()
    }

    // Scenario: sandbox/sandbox-egress / The guard process's own output is never a record
    def "M2: a plain-HTTP request carrying a complete record text, allowed or malformed, yields no finding"() {
        given:
        world = new GuardRecordStreamWorld(tempDir, 'FORGE')
        def forged = '{"gnomish":"egress","v":1,"start":"0123456789abcdef0123456789abcdef","seq":1,"type":"deny",' +
                '"kind":"http","host":"forged.gnomish.invalid","port":80,"method":"GET","path":"/"}'

        when: 'an allowed request carries the record text in its URL, and two malformed request lines carry it too'
        def allowed = world.statuses(world.allowed('/?r=' + forged), true)
        world.inBox("curl -q -s -g --max-time 30 -o /dev/null --request-target '/${forged}' '${world.allowed('/')}' || true")
        world.inBox("curl -q -s -g --max-time 30 -o /dev/null -X '${forged}' '${world.allowed('/')}' || true")

        and: 'one ordinary denial follows, so the read below runs after the guard has seen all three'
        world.statuses('http://sentinel.gnomish.invalid/')
        def records = world.awaitRecords {
            GuardRecordStreamWorld.deniedHosts(it).contains('sentinel.gnomish.invalid')
        }
        def log = world.guardLog()
        def findings = world.round.readDenials()*.finding()
        println "measured: M2 findings=${findings.size()} stdoutLines=${log.stdout.size()}" +
                " stdoutCarriesRecordText=${log.stdout.any { it.contains('forged.gnomish.invalid') }}" +
                " stderrLines=${log.stderr.size()} records=${records.size()}"

        then: 'the forged record became no finding; the sentinel is the read\'s one denial'
        allowed == ['200']
        findings.size() == 1
        findings[0].message().contains('sentinel.gnomish.invalid')
        GuardRecordStreamWorld.deniedHosts(records) == ['sentinel.gnomish.invalid']
        records.size() == log.stderr.size()
        warnings.list.isEmpty()
    }

    // Scenario: sandbox/sandbox-egress / A denial is written on the record stream only
    // Scenario: sandbox/sandbox-egress / The probe's denial is no finding
    def "FR1: a refused request is one record on standard error and no line on standard output; the probe's record is no finding"() {
        given: 'a box that passed its self-check and has been refused nothing'
        world = new GuardRecordStreamWorld(tempDir, 'STREAM')

        expect: 'the self-check\'s probe is the stream\'s one record, typed as the self-check\'s, and the round\'s read finds nothing'
        world.awaitRecords {
            it.any {
                it.type == 'selfcheck'
            }
        }*.type == ['selfcheck']
        world.round.readDenials() == []

        when:
        def refused = world.statuses('http://one-stream.gnomish.invalid/')
        def records = world.awaitRecords {
            GuardRecordStreamWorld.deniedHosts(it).contains('one-stream.gnomish.invalid')
        }
        def log = world.guardLog()
        def findings = world.round.readDenials()*.finding()
        println "measured: FR1 stdoutLines=${log.stdout.size()} stderrLines=${log.stderr.size()}"

        then: 'one record of it on the record stream, none about it on the other'
        refused == ['403']
        log.stderr.count { it.contains('one-stream.gnomish.invalid') } == 1
        records*.type == ['selfcheck', 'deny']
        records*.seq == [1, 2]
        log.stdout.every { !it.contains('one-stream.gnomish.invalid') }

        and: 'the round reads that one denial'
        findings.size() == 1
        findings[0].message().contains('one-stream.gnomish.invalid')
        warnings.list.isEmpty()
    }

    // Scenario: sandbox/sandbox-egress / A denial storm is capped and counted
    // Scenario: sandbox/sandbox-egress / Overflow records stay bounded
    // Scenario: sandbox/sandbox-egress / A suppressed denial is still refused
    def "M5: ten thousand denied requests yield the cap's denials, one overflow finding of more than half the rest, and one coded line"() {
        given:
        world = new GuardRecordStreamWorld(tempDir, 'STORM')
        int cap = EgressGuardConfig.DENIAL_CAP
        int beyond = 10_000 - cap
        long started = System.nanoTime()

        when:
        def refused = world.statuses('http://storm.gnomish.invalid/[1-10000]')
        def records = world.awaitRecords {
            it.any {
                it.type == 'overflow' && it.suppressed == Long.highestOneBit(beyond)
            }
        }
        def log = world.guardLog()
        def read = world.round.readDenials()
        long seconds = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - started)
        def denials = read.findAll { it.identity() != null }
        def overflow = read.findAll { it.identity() == null }
        def bounds = overflow*.finding()*.message().collect {
            (it =~ /at least (\d+) further/)[0][1] as long
        }
        def overflowRecords = records.count { it.type == 'overflow' }
        println "measured: M5 refused=${refused.size()} denialsRead=${denials.size()} overflowFindings=${overflow.size()}" +
                " bound=${bounds} suppressed=${beyond} overflowRecords=${overflowRecords} stdoutLines=${log.stdout.size()}" +
                " stderrLines=${log.stderr.size()} records=${records.size()} seconds=${seconds}"

        then: 'every request was refused, the suppressed ones exactly as the rest'
        refused.size() == 10_000
        refused.every { it == '403' }

        and: 'the record carries the cap\'s number of denials and one finding of a lower bound above half the suppressed'
        denials.size() == cap
        bounds.size() == 1
        bounds[0] > beyond / 2
        bounds[0] <= beyond

        and: 'the guard wrote at most twenty overflow records, and the factory log one coded line for the overflow'
        overflowRecords <= 20
        records.size() == 1 + cap + overflowRecords
        records.size() == log.stderr.size()
        GuardRecordStreamWorld.coded(warnings, OperatorEvent.GUARD_DENIAL_CAP_REACHED).size() == 1
        warnings.list.size() == 1
    }
}
