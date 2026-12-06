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

    static final StampSelector KEY = new StampSelector('k9', null)

    /** The three listings of the key-scoped disposal, by the key's stamp: two boxes of the key. */
    static final Map<List<String>, String> LISTINGS = [
        (DockerLifecycleCommands.listStamped(ObjectKind.CONTAINER, KEY)): 'gnomish-guard-k9-k0\ngnomish-box-k9-k0\n',
        (DockerLifecycleCommands.listStamped(ObjectKind.VOLUME, KEY)): 'gnomish-vol-k9-k0\ngnomish-vol-k9-k1\n',
        (DockerLifecycleCommands.listStamped(ObjectKind.NETWORK, KEY)): 'gnomish-net-k9-k0\n',
    ]

    private static List<List<String>> removalsOf(String suffix) {
        def box = new BoxName('k9', ObjectRole.MAIN_BOX, suffix)
        [
            DockerCommands.removeContainer(FactoryDockerLabels.containerName(box)),
            GuardCommands.removeGuard(box),
            DockerCommands.removeVolume(FactoryDockerLabels.volumeName(box)),
            DockerCommands.removeNetwork(FactoryDockerLabels.networkName(box)),
        ]
    }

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

    // FR9 of harden-verification-integrity, task 2.3: the sweep holds an environment key, never a
    // box's name, so each box of the key is found by its stamp and removed by its own names
    def "FR9: a key-scoped dispose removes every box the key's stamp selects, each by its own names"() {
        given:
        docker.onRun = { List<String> args ->
            DockerResult.of(0, LISTINGS.getOrDefault(args, ''), '')
        }

        when:
        disposal.dispose('k9')

        then: 'the box found by its container and guard, then the remnant found by its volume alone'
        docker.runs.findAll {
            !(it in LISTINGS.keySet())
        } == removalsOf('k0') + removalsOf('k1')
    }

    def "FR9: a listed name no factory object of the key carries is never removed"() {
        given:
        docker.onRun = { List<String> args ->
            args == DockerLifecycleCommands.listStamped(ObjectKind.CONTAINER, KEY)
            ? DockerResult.of(0, 'operator-own\ngnomish-box-k9-j-k0\n', '') : DockerResult.of(0, '', '')
        }

        when:
        disposal.dispose('k9')

        then:
        docker.runs.every { it[1] != 'rm' && it[0] != 'rm' }
    }

    def "FR9, NFR-R2: a listing the runtime cannot answer reaches nothing of its kind, and the rest is disposed"() {
        given:
        docker.onRun = { List<String> args ->
            if (args == DockerLifecycleCommands.listStamped(ObjectKind.CONTAINER, KEY)) {
                throw new DockerUnavailableException('down', null as Throwable)
            }
            DockerResult.of(0, LISTINGS.getOrDefault(args, ''), '')
        }

        when:
        disposal.dispose('k9')

        then: 'the boxes the volume listing found are still removed'
        noExceptionThrown()
        docker.runs.findAll {
            !(it in LISTINGS.keySet()) && it != DockerLifecycleCommands.listStamped(ObjectKind.CONTAINER, KEY)
        } ==
        removalsOf('k0') + removalsOf('k1')
    }

    def "FR2: a key-scoped dispose logs one anchor per box disposed, and none for a key with no box"() {
        given:
        def capture = LogCaptureSupport.attach(ContainerEnvironmentDisposal)
        docker.onRun = { List<String> args ->
            DockerResult.of(0, empty ? '' : LISTINGS.getOrDefault(args, ''), '')
        }

        when:
        disposal.dispose('k9')

        then:
        capture.list.findAll {
            it.level == Level.INFO
        }*.formattedMessage == anchors

        cleanup:
        capture.detach()

        where:
        empty || anchors
        false || [
            'container environment k9 disposed'
        ] * 2
        true || []
    }
}
