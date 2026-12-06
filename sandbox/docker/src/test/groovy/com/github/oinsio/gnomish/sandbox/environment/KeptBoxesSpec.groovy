package com.github.oinsio.gnomish.sandbox.environment

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import spock.lang.Specification

/**
 * FR9, NFR-R4, design D12 of harden-verification-integrity (task 2.3): an existing box is found
 * only by its stamp, through {@link KeptBoxes} — the stamped listing of each kind, grouped by the
 * suffix its creation minted, one {@link KeptBox} per suffix.
 */
class KeptBoxesSpec extends Specification {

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
        def found = new KeptBoxes(docker).find(KEY)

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
        new KeptBoxes(docker).find(selector)*.name() == [new BoxName('k1', role, 'a1')]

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
        new KeptBoxes(docker).find(KEY).isEmpty()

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
        def capture = LogCaptureSupport.attach(KeptBoxes, Level.DEBUG)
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
        def found = new KeptBoxes(docker).find(KEY)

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
}
