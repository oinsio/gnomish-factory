package com.github.oinsio.gnomish.sandbox.environment

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import spock.lang.Specification

/**
 * FR21 of model-task-run-aggregate (design D22): the disposal of a box an earlier process kept
 * names what the runtime still lists afterwards in one coded warning, and writes its disposed line
 * only when the box is gone.
 */
class KeptBoxDisposalSpec extends Specification {

    def docker = new RecordingDockerCli()

    static List<String> listing(ObjectKind kind) {
        DockerLifecycleCommands.listStamped(kind, new StampSelector('k1', null))
    }

    // FR21, D22 of model-task-run-aggregate: a kept box's disposal reports what it left once
    def "D22: a kept box whose network the runtime still lists after its disposal is named in one coded warning"() {
        given:
        def capture = LogCaptureSupport.attach(ContainerEnvironmentDisposal)
        docker.onRun = { List<String> args ->
            args == listing(ObjectKind.NETWORK) ? DockerResult.of(0, 'gnomish-net-k1-s1\n', '') : DockerResult.of(0, '', '')
        }

        when:
        KeptBox.rejected(docker, BoxNames.name('k1')).dispose()

        then:
        capture.list.size() == 1
        capture.list[0].level == Level.WARN
        capture.list[0].formattedMessage.startsWith(OperatorEvent.BOX_DISPOSAL_LEFT_OBJECTS.head())
        capture.list[0].formattedMessage.contains('task k1 ')
        capture.list[0].formattedMessage.contains('gnomish-net-k1-s1')

        cleanup:
        capture.detach()
    }

    def "D22: a kept box the runtime no longer lists after its disposal is disposed with no warning"() {
        given:
        def capture = LogCaptureSupport.attach(ContainerEnvironmentDisposal)

        when:
        KeptBox.rejected(docker, BoxNames.name('k1')).dispose()

        then:
        capture.list*.level == [Level.INFO]
        capture.list[0].formattedMessage == 'container environment k1 disposed'

        cleanup:
        capture.detach()
    }
}
