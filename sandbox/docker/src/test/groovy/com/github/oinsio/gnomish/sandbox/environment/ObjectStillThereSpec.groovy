package com.github.oinsio.gnomish.sandbox.environment

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import spock.lang.Specification

/**
 * FR21 of model-task-run-aggregate (design D21, as amended by the review of task 13.2): whether an
 * object is still there has one owner, {@link SandboxLifecycleActions#stillExists}, and it answers
 * "gone" only from a listing by the object's own name and kind that the runtime answered without
 * naming it. A listing the runtime refuses or cannot answer means the object is still there.
 */
class ObjectStillThereSpec extends Specification {

    def docker = new RecordingDockerCli()

    def "D21: the listing by name of each kind filters by the name and prints one name per line"() {
        expect:
        DockerLifecycleCommands.listByName(kind, 'gnomish-vol-k1-a1') == argv

        where:
        kind | argv
        ObjectKind.CONTAINER | [
            'ps',
            '-a',
            '--filter',
            'name=gnomish-vol-k1-a1',
            '--format',
            '{{.Names}}'
        ]
        ObjectKind.VOLUME | [
            'volume',
            'ls',
            '--filter',
            'name=gnomish-vol-k1-a1',
            '--format',
            '{{.Name}}'
        ]
        ObjectKind.NETWORK | [
            'network',
            'ls',
            '--filter',
            'name=gnomish-vol-k1-a1',
            '--format',
            '{{.Name}}'
        ]
    }

    def "D21: an object is still there exactly when the answered listing names it whole"() {
        given:
        def object = new ListedDockerObject('gnomish-vol-k1-a1', ObjectKind.VOLUME, [:])
        docker.onRun = { List<String> args ->
            DockerResult.of(0, args == DockerLifecycleCommands.listByName(ObjectKind.VOLUME, object.name()) ? listed : 'gnomish-vol-k1-a1\n', '')
        }

        expect:
        new SandboxLifecycleActions(docker, { String key ->
            []
        } as KeyDisposal).stillExists(object) == there

        where:
        listed || there
        'gnomish-vol-k1-a1\n' || true
        'gnomish-vol-k1-a1x\ngnomish-vol-k1-a1\n' || true
        'gnomish-vol-k1-a1x\n' || false
        '' || false
    }

    def "D21: a listing by name the runtime refuses or cannot answer counts the object as still there, and leaves a trace"() {
        given:
        def capture = LogCaptureSupport.attach(KeptBoxes, Level.DEBUG)
        def object = new ListedDockerObject('gnomish-box-k1-a1', ObjectKind.CONTAINER, [:])
        docker.onRun = { List<String> args ->
            if (outage) {
                throw new DockerUnavailableException('down', null as Throwable)
            }
            DockerResult.of(1, '', 'Error response from daemon: nope')
        }

        when:
        def there = new SandboxLifecycleActions(docker, { String key ->
            []
        } as KeyDisposal).stillExists(object)

        then:
        there
        docker.runs == [
            DockerLifecycleCommands.listByName(ObjectKind.CONTAINER, 'gnomish-box-k1-a1')
        ]
        def trace = capture.list.find { it.level == Level.DEBUG }
        trace.formattedMessage.contains('gnomish-box-k1-a1')
        (trace.throwableProxy != null) == outage

        cleanup:
        capture.detach()

        where:
        outage << [true, false]
    }
}
