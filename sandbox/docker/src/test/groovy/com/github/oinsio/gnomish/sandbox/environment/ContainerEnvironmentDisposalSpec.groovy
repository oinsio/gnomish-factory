package com.github.oinsio.gnomish.sandbox.environment

import static com.github.oinsio.gnomish.sandbox.environment.DisposalRuntime.BOX
import static com.github.oinsio.gnomish.sandbox.environment.DisposalRuntime.KEY
import static com.github.oinsio.gnomish.sandbox.environment.DisposalRuntime.OBJECTS
import static com.github.oinsio.gnomish.sandbox.environment.DisposalRuntime.TWO_BOXES
import static com.github.oinsio.gnomish.sandbox.environment.DisposalRuntime.host
import static com.github.oinsio.gnomish.sandbox.environment.DisposalRuntime.isListing
import static com.github.oinsio.gnomish.sandbox.environment.DisposalRuntime.removalsOf

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import spock.lang.Specification

/**
 * FR11, NFR-R2 of add-sandbox-core (factory-serve delta): the container disposal
 * seam removes a task's container, guard, volume, and network by their names, and is
 * best-effort: a failing or unavailable-runtime step never stops the others or
 * throws, so the serve cleaner can dispose an aged environment without special
 * error handling. What a disposal answers is {@code DisposalAnswerSpec}'s subject.
 */
class ContainerEnvironmentDisposalSpec extends Specification {

    def docker = new RecordingDockerCli()
    def disposal = new ContainerEnvironmentDisposal(docker)

    def "FR11: dispose removes the container, guard, volume and network of the named box"() {
        given:
        docker.onRun = host(OBJECTS)

        when:
        disposal.dispose(BOX)

        then: 'both containers go before the network — a network with live endpoints cannot be removed (FR7)'
        docker.runs.findAll { !isListing(it) } == [
            DockerCommands.removeContainer('gnomish-box-k9-s1'),
            GuardCommands.removeGuard(BoxNames.name('k9')),
            DockerCommands.removeVolume('gnomish-vol-k9-s1'),
            DockerCommands.removeNetwork('gnomish-net-k9-s1'),
        ]
    }

    def "NFR-R2: a failing step never stops the others or throws"() {
        given:
        def runtime = host(OBJECTS)
        docker.onRun = { args ->
            if (args == DockerCommands.removeContainer('gnomish-box-k9-s1')) {
                throw new DockerUnavailableException('down', null as Throwable)
            }
            runtime(args)
        }

        when:
        def answer = disposal.dispose(BOX)

        then: 'the container the failing step did not remove is named as left'
        noExceptionThrown()
        docker.runs.contains(DockerCommands.removeVolume('gnomish-vol-k9-s1'))
        docker.runs.contains(DockerCommands.removeNetwork('gnomish-net-k9-s1'))
        answer == new Disposal.Left(['gnomish-box-k9-s1'])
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
    def "FR9, D22: a key-scoped dispose removes every box the key's stamp selects, each by its own names, and answers each"() {
        given:
        docker.onRun = host(TWO_BOXES, ['gnomish-vol-k9-k1'] as Set)

        when:
        def answers = disposal.disposeEach('k9')

        then: 'the box found by its container and guard, then the remnant found by its volume alone'
        docker.runs.findAll {
            !isListing(it)
        } == removalsOf('k0') + removalsOf('k1')
        answers == [
            Disposal.GONE,
            new Disposal.Left(['gnomish-vol-k9-k1'])
        ]
    }

    def "D22: the port's key-scoped dispose removes what the answering one does"() {
        given:
        docker.onRun = host(TWO_BOXES)

        when:
        disposal.dispose('k9')

        then:
        docker.runs.findAll {
            !isListing(it)
        } == removalsOf('k0') + removalsOf('k1')
    }

    def "FR9: a listed name no factory object of the key carries is never removed"() {
        given:
        docker.onRun = { List<String> args ->
            args == DockerLifecycleCommands.listStamped(ObjectKind.CONTAINER, KEY)
            ? DockerResult.of(0, 'operator-own\ngnomish-box-k9-j-k0\n', '') : DockerResult.of(0, '', '')
        }

        when:
        def answers = disposal.disposeEach('k9')

        then:
        docker.runs.every { it[1] != 'rm' && it[0] != 'rm' }
        answers.isEmpty()
    }

    def "FR9, NFR-R2, D22: a listing the runtime cannot answer reaches nothing of its kind, the rest is disposed, and nothing of that kind is shown gone"() {
        given:
        docker.onRun = host(TWO_BOXES, [] as Set) { ObjectKind kind ->
            if (kind == ObjectKind.CONTAINER) {
                throw new DockerUnavailableException('down', null as Throwable)
            }
            null
        }

        when:
        def answers = disposal.disposeEach('k9')

        then: 'the boxes the volume listing found are still removed'
        noExceptionThrown()
        docker.runs.findAll {
            !isListing(it)
        } == removalsOf('k0') + removalsOf('k1')

        and: 'their container and guard are named as left: no listing showed them gone'
        answers == [
            new Disposal.Left([
                'gnomish-box-k9-k0',
                'gnomish-guard-k9-k0'
            ]),
            new Disposal.Left([
                'gnomish-box-k9-k1',
                'gnomish-guard-k9-k1'
            ])
        ]
    }

    def "FR2: a key-scoped dispose logs one anchor per box disposed, and none for a key with no box"() {
        given:
        def capture = LogCaptureSupport.attach(ContainerEnvironmentDisposal)
        docker.onRun = host(empty ? [] : TWO_BOXES)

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
