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

    def "FR9: a selector filters the listing by the factory, task and project labels it names"() {
        expect:
        selector.filterArgs() == filters

        where:
        selector || filters
        new StampSelector('k1', null) || [
            '--filter',
            'label=com.github.oinsio.gnomish.factory',
            '--filter',
            'label=com.github.oinsio.gnomish.task=k1'
        ]
        new StampSelector('k1-j', 'proj-1') || [
            '--filter',
            'label=com.github.oinsio.gnomish.factory',
            '--filter',
            'label=com.github.oinsio.gnomish.task=k1-j',
            '--filter',
            'label=com.github.oinsio.gnomish.project=proj-1'
        ]
    }

    def "a selector refuses a blank key"() {
        when:
        new StampSelector(' ', null)

        then:
        thrown(IllegalArgumentException)
    }

    def "FR9: the stamped listing of each kind is the selector's filters between its head and format"() {
        expect:
        DockerLifecycleCommands.listStamped(kind, KEY) == head + KEY.filterArgs() + ['--format', format]

        where:
        kind || head | format
        ObjectKind.CONTAINER || ['ps', '-a'] | '{{.Names}}'
        ObjectKind.VOLUME || ['volume', 'ls'] | '{{.Name}}'
        ObjectKind.NETWORK || ['network', 'ls'] | '{{.Name}}'
    }

    def "FR9: the boxes found are one per minted suffix, whichever of their objects is left"() {
        given:
        docker.onRun = { List<String> args ->
            if (args == listing(ObjectKind.CONTAINER)) {
                return DockerResult.of(0, 'gnomish-guard-k1-a1\n gnomish-box-k1-a1 \ngnomish-guard-k1-b2\n', '')
            }
            args == listing(ObjectKind.VOLUME)
                    ? DockerResult.of(0, 'gnomish-vol-k1-a1\ngnomish-vol-k1-c3\n', '')
                    : DockerResult.of(0, 'gnomish-net-k1-c3\n', '')
        }

        when:
        def found = KeptBox.find(docker, KEY)

        then: 'in listing order, each named as its creation minted it'
        found*.name() == ['a1', 'b2', 'c3'].collect {
            new BoxName('k1', ObjectRole.MAIN_BOX, it)
        }
        docker.runs == ObjectKind.values().collect { listing(it) }
    }

    def "FR9: a judge or verification key reads back the box's own role"() {
        given:
        def selector = new StampSelector(key, null)
        docker.onRun = { List<String> args ->
            DockerResult.of(0, args == DockerLifecycleCommands.listStamped(ObjectKind.VOLUME, selector)
            ? "gnomish-vol-${key}-a1\n".toString() : '', '')
        }

        expect:
        KeptBox.find(docker, selector)*.name() == [new BoxName('k1', role, 'a1')]

        where:
        key || role
        'k1-j' || ObjectRole.JUDGE
        'k1-v' || ObjectRole.VERIFICATION
        'k1' || ObjectRole.MAIN_BOX
    }

    def "FR9: a listed name that is not an object of a box of the key is passed over"() {
        given:
        docker.onRun = { List<String> args ->
            DockerResult.of(0, args == listing(ObjectKind.CONTAINER) ? listed : '', '')
        }

        expect:
        KeptBox.find(docker, KEY).isEmpty()

        where:
        listed << [
            'gnomish-box-k1\n',
            'gnomish-box-k1-\n',
            'gnomish-box-k1-Bad\n',
            'gnomish-box-k1-j-a1\n',
            'gnomish-box-k2-a1\n',
            'operator-k1-a1\n',
            ''
        ]
    }

    def "FR9, NFR-R2: a listing refused or unanswered reaches nothing of its kind, and leaves a trace"() {
        given:
        def capture = LogCaptureSupport.attach(KeptBox, Level.DEBUG)
        docker.onRun = { List<String> args ->
            if (args == listing(ObjectKind.CONTAINER)) {
                if (outage) {
                    throw new DockerUnavailableException('down', null as Throwable)
                }
                return DockerResult.of(1, 'gnomish-box-k1-a1\n', 'refused')
            }
            DockerResult.of(0, args == listing(ObjectKind.VOLUME) ? 'gnomish-vol-k1-b2\n' : '', '')
        }

        when:
        def found = KeptBox.find(docker, KEY)

        then:
        found*.name() == [
            new BoxName('k1', ObjectRole.MAIN_BOX, 'b2')
        ]
        def trace = capture.list.find { it.level == Level.DEBUG }
        trace.formattedMessage.contains('CONTAINER')
        trace.formattedMessage.contains('k1')
        (trace.throwableProxy != null) == outage

        cleanup:
        capture.detach()

        where:
        outage << [true, false]
    }

    def "FR9: a box found with its task container is stopped by its own name; one without is not"() {
        given:
        docker.onRun = { List<String> args ->
            DockerResult.of(0, args == listing(kind) ? listed : '', '')
        }
        def box = KeptBox.find(docker, KEY).first()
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
    def "D12: a kept box has no exec, no file channel and no start, and no public constructor"() {
        given:
        def methods = KeptBox.declaredMethods.findAll { !it.synthetic }

        expect:
        methods*.name.toSet() == [
            'find',
            'rejected',
            'name',
            'stop',
            'guardSource',
            'guardDenials',
            'salvage',
            'dispose',
            'listed',
            'objectOf'
        ] as Set
        methods.every { it.returnType != ExecHandle }
        KeptBox.declaredConstructors.every { Modifier.isPrivate(it.modifiers) }
    }
}
