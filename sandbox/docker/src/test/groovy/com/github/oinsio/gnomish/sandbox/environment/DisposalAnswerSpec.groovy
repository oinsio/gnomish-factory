package com.github.oinsio.gnomish.sandbox.environment

import static com.github.oinsio.gnomish.sandbox.environment.DisposalRuntime.BOX
import static com.github.oinsio.gnomish.sandbox.environment.DisposalRuntime.OBJECTS
import static com.github.oinsio.gnomish.sandbox.environment.DisposalRuntime.host
import static com.github.oinsio.gnomish.sandbox.environment.DisposalRuntime.isListing

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import spock.lang.Specification

/**
 * FR21 of model-task-run-aggregate (design D22): every removal of a box answers what it left,
 * judged by what the runtime lists for the box after the four steps and never by their exit codes,
 * and only a box that is gone is logged as disposed. A disposal whose answer no caller reads further
 * names what it left in one coded warning.
 */
class DisposalAnswerSpec extends Specification {

    def docker = new RecordingDockerCli()
    def disposal = new ContainerEnvironmentDisposal(docker)

    // FR2 of harden-logging-observability: disposal closes the container environment's lifecycle,
    // so it gets the same INFO anchor its creation and reattachment do.
    // Scenario: observability/factory-logging / Container lifecycle is reconstructible
    def "FR2, D22: a disposal after which the runtime lists nothing of the box answers gone and logs one INFO anchor"() {
        given:
        def capture = LogCaptureSupport.attach(ContainerEnvironmentDisposal)
        docker.onRun = host(OBJECTS)

        when:
        def answer = disposal.dispose(BOX)

        then:
        answer == Disposal.GONE
        capture.list.size() == 1
        capture.list[0].level == Level.INFO
        capture.list[0].formattedMessage == 'container environment k9 disposed'

        cleanup:
        capture.detach()
    }

    // FR21, D22: the answer is the runtime's listing after the steps, never the steps' exit codes
    // Scenario: sandbox/sandbox-lifecycle / A disposal that left an object is not reported as disposed
    def "D22: a disposal whose volume the runtime refused answers left with the volume, and logs no disposed line"() {
        given:
        def capture = LogCaptureSupport.attach(ContainerEnvironmentDisposal)
        docker.onRun = host(OBJECTS, ['gnomish-vol-k9-s1'] as Set)

        when:
        def answer = disposal.dispose(BOX)

        then:
        answer == new Disposal.Left(['gnomish-vol-k9-s1'])
        capture.list.isEmpty()

        cleanup:
        capture.detach()
    }

    // Scenario: sandbox/sandbox-lifecycle / A box the runtime could not list is not reported as gone
    def "D22: a listing the runtime cannot answer after the steps shows nothing gone: the box's objects of that kind are left"() {
        given:
        def capture = LogCaptureSupport.attach(ContainerEnvironmentDisposal)
        docker.onRun = host(OBJECTS, [] as Set) { ObjectKind kind ->
            if (kind != failing) {
                return null
            }
            if (outage) {
                throw new DockerUnavailableException('down', null as Throwable)
            }
            DockerResult.of(1, '', 'Error response from daemon: nope')
        }

        when:
        def answer = disposal.dispose(BOX)

        then:
        answer == new Disposal.Left(left)
        capture.list.every { !it.formattedMessage.contains('disposed') }

        cleanup:
        capture.detach()

        where:
        failing | outage || left
        ObjectKind.CONTAINER | true || [
            'gnomish-box-k9-s1',
            'gnomish-guard-k9-s1'
        ]
        ObjectKind.VOLUME | false || ['gnomish-vol-k9-s1']
        ObjectKind.NETWORK | false || ['gnomish-net-k9-s1']
    }

    // FR21, D22: one coded warning, on the plane of the run that asked for the removal
    def "D22: a reported disposal that left objects writes one coded warning naming the task key and the objects"() {
        given:
        def capture = LogCaptureSupport.attach(ContainerEnvironmentDisposal, Level.WARN)
        docker.onRun = host(OBJECTS, [
            'gnomish-vol-k9-s1',
            'gnomish-net-k9-s1'
        ] as Set)

        when:
        disposal.disposeReporting(BOX)

        then:
        capture.list.size() == 1
        capture.list[0].level == Level.WARN
        capture.list[0].formattedMessage.startsWith(OperatorEvent.BOX_DISPOSAL_LEFT_OBJECTS.head())
        capture.list[0].formattedMessage.contains('task k9 ')
        capture.list[0].formattedMessage.contains('gnomish-vol-k9-s1, gnomish-net-k9-s1')

        cleanup:
        capture.detach()
    }

    // Scenario: sandbox/sandbox-lifecycle / A repeated disposal of a box that is gone answers gone
    def "D22: a box disposed twice answers gone both times, though the second's steps all fail, and no warning is written"() {
        given:
        def capture = LogCaptureSupport.attach(ContainerEnvironmentDisposal, Level.WARN)
        docker.onRun = host(OBJECTS)

        when:
        def first = disposal.dispose(BOX)
        docker.runs.clear()
        def second = disposal.dispose(BOX)
        disposal.disposeReporting(BOX)

        then: 'the later disposals\' removals each found nothing to remove'
        first == Disposal.GONE
        second == Disposal.GONE
        docker.runs.findAll { !isListing(it) }.size() == 8
        capture.list.isEmpty()

        cleanup:
        capture.detach()
    }

    // Scenario: sandbox/sandbox-lifecycle / A repeated disposal of a box that is gone answers gone
    def "D22: a box two processes dispose at once answers gone to each, and no warning is written"() {
        given: 'two processes, each with its own docker client, over one runtime'
        def capture = LogCaptureSupport.attach(ContainerEnvironmentDisposal, Level.WARN)
        def runtime = host(OBJECTS)
        def barrier = new CyclicBarrier(2)
        def answers = Collections.synchronizedList([])
        def threads = (1..2).collect {
            def cli = new RecordingDockerCli(onRun: runtime)
            Thread.ofVirtual().start {
                barrier.await(10, TimeUnit.SECONDS)
                answers << new ContainerEnvironmentDisposal(cli).dispose(BOX)
            }
        }

        when:
        threads.each { it.join() }

        then:
        answers == [Disposal.GONE, Disposal.GONE]
        capture.list.isEmpty()

        cleanup:
        capture.detach()
    }
}
