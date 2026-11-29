package com.github.oinsio.gnomish.sandbox.environment

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import spock.lang.Specification

/**
 * FR11, NFR-R2 of add-sandbox-core (factory-serve delta): the container disposal
 * seam removes a task's container, volume, and network by key, and is
 * best-effort — a failing or unavailable-runtime step never stops the others or
 * throws, so the serve cleaner can dispose an aged environment without special
 * error handling.
 */
class ContainerEnvironmentDisposalSpec extends Specification {

    def docker = new RecordingDockerCli()
    def disposal = new ContainerEnvironmentDisposal(docker)

    static final BoxName BOX = BoxNames.name('k9')

    /** The three listings of the key-scoped disposal (task 2.1's bridge), each answering one object. */
    static final Map<List<String>, String> LISTINGS = [
        (DockerLifecycleCommands.listTaskObjects(ObjectKind.CONTAINER, 'k9')): 'gnomish-guard-k9-k0\ngnomish-box-k9-k0\n',
        (DockerLifecycleCommands.listTaskObjects(ObjectKind.VOLUME, 'k9')): 'gnomish-vol-k9-k0\n',
        (DockerLifecycleCommands.listTaskObjects(ObjectKind.NETWORK, 'k9')): 'gnomish-net-k9-k0\n',
    ]

    def "FR11: dispose removes the container, guard, volume and network of the named box"() {
        when:
        disposal.dispose(BOX)

        then: 'both containers go before the network — a network with live endpoints cannot be removed (FR7)'
        docker.runs == [
            DockerCommands.removeContainer('gnomish-box-k9-s1'),
            GuardCommands.removeGuard(BoxNames.name('k9')),
            DockerCommands.removeVolume('gnomish-vol-k9-s1'),
            DockerCommands.removeNetwork('gnomish-net-k9-s1'),
        ]
    }

    // FR2 of harden-logging-observability: disposal closes the container environment's lifecycle,
    // so it gets the same INFO anchor its creation and reattachment do.
    // Scenario: observability/factory-logging / Container lifecycle is reconstructible
    def "FR2: a disposal logs one INFO anchor naming the environment"() {
        given:
        def capture = LogCaptureSupport.attach(ContainerEnvironmentDisposal)

        when:
        disposal.dispose(BOX)

        then:
        capture.list.size() == 1
        capture.list[0].level == Level.INFO
        capture.list[0].formattedMessage == 'container environment k9 disposed'

        cleanup:
        capture.detach()
    }

    def "NFR-R2: a failing step never stops the others or throws"() {
        given:
        docker.onRun = { args ->
            if (args == DockerCommands.removeContainer('gnomish-box-k9-s1')) {
                throw new DockerUnavailableException('down', null as Throwable)
            }
            DockerResult.of(0, '', '')
        }

        when:
        disposal.dispose(BOX)

        then:
        noExceptionThrown()
        docker.runs.contains(DockerCommands.removeVolume('gnomish-vol-k9-s1'))
        docker.runs.contains(DockerCommands.removeNetwork('gnomish-net-k9-s1'))
    }

    // FR5 of harden-logging-observability: best-effort is not the same as silent. A swallowed
    // step names which step it was and which environment it was for — "a dispose step failed" is
    // unactionable when the sweep is disposing a dozen environments at once — and carries the
    // throwable so the cause chain survives.
    // Scenario: observability/factory-logging / Container lifecycle is reconstructible
    // Scenario: observability/factory-logging / A failed best-effort cleanup is logged
    def "FR5: a swallowed dispose step names the step, the environment and its cause"() {
        given:
        def capture = LogCaptureSupport.attach(ContainerEnvironmentDisposal, Level.DEBUG)
        docker.onRun = { args ->
            if (args == DockerCommands.removeVolume('gnomish-vol-k9-s1')) {
                throw new DockerUnavailableException('down', null as Throwable)
            }
            DockerResult.of(0, '', '')
        }

        when:
        disposal.dispose(BOX)

        then:
        def failures = capture.list.findAll { it.level == Level.DEBUG }
        failures.size() == 1
        failures[0].formattedMessage.contains("'remove volume'")
        failures[0].formattedMessage.contains('environment k9')
        failures[0].throwableProxy != null

        cleanup:
        capture.detach()
    }

    // FR9 of harden-verification-integrity, task 2.1's bridge: the serve cleaner and the sweep
    // hold an environment key, never a box's name, so the key's objects are found by their labels
    def "FR9: a key-scoped dispose removes what the key's labels select: task container, guard, volume, network"() {
        given:
        docker.onRun = { List<String> args ->
            DockerResult.of(0, LISTINGS.getOrDefault(args, ''), '')
        }

        when:
        disposal.dispose('k9')

        then: 'the task container before its guard, both before the network'
        docker.runs.findAll { !(it in LISTINGS.keySet()) } == [
            DockerCommands.removeContainer('gnomish-box-k9-k0'),
            DockerCommands.removeContainer('gnomish-guard-k9-k0'),
            DockerCommands.removeVolume('gnomish-vol-k9-k0'),
            DockerCommands.removeNetwork('gnomish-net-k9-k0'),
        ]
    }

    def "FR9: a listed name no factory object carries is never removed"() {
        given:
        docker.onRun = { List<String> args ->
            args == DockerLifecycleCommands.listTaskObjects(ObjectKind.CONTAINER, 'k9')
            ? DockerResult.of(0, 'operator-own\n', '') : DockerResult.of(0, '', '')
        }

        when:
        disposal.dispose('k9')

        then:
        docker.runs.every { it[1] != 'rm' && it[0] != 'rm' }
    }

    def "FR9, NFR-R2: a listing the runtime cannot answer disposes nothing of its kind and leaves a trace"() {
        given:
        def capture = LogCaptureSupport.attach(ContainerEnvironmentDisposal, Level.DEBUG)
        docker.onRun = { List<String> args ->
            if (args == DockerLifecycleCommands.listTaskObjects(ObjectKind.CONTAINER, 'k9')) {
                throw new DockerUnavailableException('down', null as Throwable)
            }
            DockerResult.of(0, LISTINGS.getOrDefault(args, ''), '')
        }

        when:
        disposal.dispose('k9')

        then: 'the volume and network are still removed, and the failed listing is named'
        noExceptionThrown()
        docker.runs.contains(DockerCommands.removeVolume('gnomish-vol-k9-k0'))
        docker.runs.contains(DockerCommands.removeNetwork('gnomish-net-k9-k0'))
        !docker.runs.any { it[0] == 'rm' }
        def trace = capture.list.find { it.level == Level.DEBUG }
        trace.formattedMessage.contains('CONTAINER')
        trace.formattedMessage.contains('environment k9')
        trace.throwableProxy != null

        and: 'the disposal anchor is logged as for a named box'
        capture.list.any {
            it.level == Level.INFO && it.formattedMessage == 'container environment k9 disposed'
        }

        cleanup:
        capture.detach()
    }
}
