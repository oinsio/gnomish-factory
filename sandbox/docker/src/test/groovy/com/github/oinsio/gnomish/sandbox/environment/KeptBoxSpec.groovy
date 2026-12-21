package com.github.oinsio.gnomish.sandbox.environment

import static com.github.oinsio.gnomish.sandbox.environment.GuardRecordLines.START
import static com.github.oinsio.gnomish.sandbox.environment.GuardRecordLines.deny
import static com.github.oinsio.gnomish.sandbox.environment.GuardRecordLines.lines

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.sandbox.ExecHandle
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.lang.reflect.Modifier
import spock.lang.Specification

/**
 * FR9, NFR-R4, design D12 of harden-verification-integrity (task 2.3): an existing box is reached
 * only through its stamp, as a {@link KeptBox} — stop, guard denials, dispose — and never entered:
 * it has no exec.
 */
class KeptBoxSpec extends Specification {

    def docker = new RecordingDockerCli()

    static final StampSelector KEY = new StampSelector('k1', null)

    static List<String> listing(ObjectKind kind) {
        DockerLifecycleCommands.listStamped(kind, KEY)
    }

    def "FR9: a box found with its task container is stopped by its own name; one without is not"() {
        given:
        docker.onRun = { List<String> args ->
            DockerResult.of(0, args == listing(kind) ? listed : '', '')
        }
        def box = new KeptBoxes(docker).find(KEY).first()
        docker.runs.clear()

        when:
        def stopped = box.stop()

        then:
        stopped == expected
        docker.runs == (expected ? [
            DockerCommands.stop('gnomish-box-k1-a1')
        ] : [])

        where:
        kind | listed || expected
        ObjectKind.CONTAINER | 'gnomish-box-k1-a1\n' || true
        ObjectKind.CONTAINER | 'gnomish-guard-k1-a1\n' || false
        ObjectKind.VOLUME | 'gnomish-vol-k1-a1\n' || false
    }

    def "FR3 of polish-sandbox-forensics: a rejected box is stopped by the name its creation minted"() {
        when:
        def stopped = KeptBox.rejected(docker, BoxNames.name('k1')).stop()

        then:
        stopped
        docker.runs == [
            DockerCommands.stop('gnomish-box-k1-s1')
        ]
    }

    def "FR9: a kept box is disposed by its own names: container, guard, volume, network"() {
        given:
        def box = BoxNames.name('k1')

        when:
        KeptBox.rejected(docker, box).dispose()

        then: 'the four removals, then the listings the answer is judged by (D22)'
        docker.runs.take(4) == [
            DockerCommands.removeContainer('gnomish-box-k1-s1'),
            GuardCommands.removeGuard(box),
            DockerCommands.removeVolume('gnomish-vol-k1-s1'),
            DockerCommands.removeNetwork('gnomish-net-k1-s1'),
        ]
    }

    def "FR7, D13 of fix-egress-denial-channel: a kept guard is read from its beginning through the one reader"() {
        given:
        def box = BoxNames.name('k1')
        docker.onRun = { List<String> args ->
            DockerResult.of(0, '', lines([deny(1), deny(2)]))
        }

        when:
        def denials = KeptBox.rejected(docker, box).guardDenials().get()

        then: 'each denial carries its (start, seq) identity; no position and no source id is asked for'
        denials*.finding()*.location() == [
            'evil.example.com:80/exfil',
            'evil.example.com:80/exfil'
        ]
        denials*.identity() == [
            new DenialIdentity(START, '1'),
            new DenialIdentity(START, '2')
        ]
        docker.runs == [
            GuardCommands.guardLogs(box, GuardRecords.TAIL_LINES)
        ]
    }

    // Scenario: sandbox/sandbox-egress / A kept guard's read counts loss like a live one
    def "FR7: a gap in a kept guard's numbering is counted, logged and handed back with the denials"() {
        given:
        def capture = LogCaptureSupport.attach(GuardRecords)
        docker.onRun = { List<String> args ->
            DockerResult.of(0, '', lines([deny(1), deny(4)]))
        }

        when:
        def findings = KeptBox.rejected(docker, BoxNames.name('k1')).guardDenials().get()

        then: 'the two denials, then one loss marker counting the two records not read'
        findings*.identity() == [
            new DenialIdentity(START, '1'),
            new DenialIdentity(START, '4'),
            null
        ]
        findings[2].finding().message().contains('2 record(s) of the guard were not read')

        and: 'the loss is logged by the reader, with its code'
        capture.list.count {
            it.level == Level.WARN && it.formattedMessage.startsWith(OperatorEvent.GUARD_DENIAL_RECORDS_LOST.head())
        } == 1

        cleanup:
        capture.detach()
    }

    def "D20, NFR-R1: an unreadable kept guard log reads as no denials, and leaves a trace"() {
        given:
        def capture = LogCaptureSupport.attach(KeptBox, Level.DEBUG)
        docker.onRun = { List<String> args ->
            if (outage) {
                throw new DockerUnavailableException('down', null as Throwable)
            }
            DockerResult.of(1, '', lines([deny(1)]))
        }

        when:
        def denials = KeptBox.rejected(docker, BoxNames.name('k1')).guardDenials()

        then: 'no read, which is not the same as a read of nothing'
        denials.isEmpty()
        def trace = capture.list.find { it.level == Level.DEBUG }
        trace.formattedMessage.contains('k1')
        (trace.throwableProxy != null) == outage

        cleanup:
        capture.detach()

        where:
        outage << [true, false]
    }

    // D12, ADR 0021 "A box is never entered again": the type offers nothing to run in the box with
    def "D12: a kept box has no exec, no file channel and no start, and no constructor outside its package"() {
        given:
        def methods = KeptBox.declaredMethods.findAll { !it.synthetic }

        expect:
        methods*.name.toSet() == [
            'rejected',
            'name',
            'stop',
            'guardDenials',
            'salvage',
            'dispose'
        ] as Set
        methods.every { it.returnType != ExecHandle }
        KeptBox.declaredConstructors.every {
            !Modifier.isPublic(it.modifiers) && !Modifier.isProtected(it.modifiers)
        }
    }
}
