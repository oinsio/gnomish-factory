package com.github.oinsio.gnomish.sandbox.environment

import ch.qos.logback.classic.Level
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

        then:
        docker.runs == [
            DockerCommands.removeContainer('gnomish-box-k1-s1'),
            GuardCommands.removeGuard(box),
            DockerCommands.removeVolume('gnomish-vol-k1-s1'),
            DockerCommands.removeNetwork('gnomish-net-k1-s1'),
        ]
    }

    def "D20: a kept guard's denials are read from the host after the position asked for"() {
        given:
        def box = BoxNames.name('k1')
        def log = '2026-01-01T00:00:01.000000000Z GNOMISH-EGRESS-DENY {"kind":"connect","host":"evil.example.com","port":443}\n'
        docker.onRun = { List<String> args -> DockerResult.of(0, log, '') }

        when:
        def denials = KeptBox.rejected(docker, box).guardDenials(since, source).get()

        then: 'each denial is stamped with the source asked for, when one was read'
        denials*.finding()*.location() == ['evil.example.com:443']
        (denials*.identity()*.source()) == [source]
        docker.runs == [
            GuardCommands.guardLogs(box, GuardDenialReads.LOG_TAIL_LINES, since)
        ]

        where:
        since | source
        '2026-01-01T00:00:00Z' | 'sha256:kept'
        null | null
    }

    def "D20: a kept guard's source is the runtime id of its guard container, or null when unreadable"() {
        given:
        def box = BoxNames.name('k1')
        docker.onRun = { List<String> args ->
            DockerResult.of(exit, answer, '')
        }

        expect:
        KeptBox.rejected(docker, box).guardSource() == expected
        docker.runs == [
            GuardCommands.inspectGuardId(box)
        ]

        where:
        exit | answer || expected
        0 | 'sha256:abc\n' || 'sha256:abc'
        1 | '' || null
        0 | 'not an id!\n' || null
    }

    def "D20, NFR-R1: an unreadable kept guard log reads as no denials, and leaves a trace"() {
        given:
        def capture = LogCaptureSupport.attach(KeptBox, Level.DEBUG)
        docker.onRun = { List<String> args ->
            if (outage) {
                throw new DockerUnavailableException('down', null as Throwable)
            }
            DockerResult.of(1, 'GNOMISH-EGRESS-DENY {"kind":"connect","host":"a.example","port":1}\n', 'No such container')
        }

        when:
        def denials = KeptBox.rejected(docker, BoxNames.name('k1')).guardDenials(null, null)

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
            'guardSource',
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
