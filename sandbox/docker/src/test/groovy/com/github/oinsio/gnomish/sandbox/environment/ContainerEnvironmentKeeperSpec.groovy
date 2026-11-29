package com.github.oinsio.gnomish.sandbox.environment

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import spock.lang.Specification

/**
 * FR11 of add-sandbox-core: keep semantics stop an ended task's container while retaining its
 * volume and network. The bulk aged-reap duty this class formerly also carried moved to {@link
 * SandboxLifecycleSweep} (task 3.4 of add-serve-sandbox-lifecycle); see {@code
 * SandboxLifecycleSweepSpec} and the {@code SandboxLifecycleDecisionSpecBase} family for that
 * coverage.
 */
class ContainerEnvironmentKeeperSpec extends Specification {

    def docker = new RecordingDockerCli()
    def keeper = new ContainerEnvironmentKeeper(docker)

    static final BoxName BOX = BoxNames.name('k1')
    static final List<String> LIST = DockerLifecycleCommands.listTaskObjects(ObjectKind.CONTAINER, 'k1')

    def "FR11: stopKeeping stops the container, leaving volume and network in place"() {
        when:
        def kept = keeper.stopKeeping(BOX)

        then: 'only a stop is issued — no volume or network removal'
        docker.runs == [
            DockerCommands.stop('gnomish-box-k1-s1')
        ]

        and: 'and the caller is told the runtime accepted it (FR3 of polish-sandbox-forensics)'
        kept
    }

    def "stopKeeping is best-effort on a runtime outage"() {
        given:
        docker.onRun = { List<String> args ->
            throw new DockerUnavailableException('down', null as Throwable)
        } as Closure<DockerResult>

        when:
        def kept = keeper.stopKeeping(BOX)

        then:
        noExceptionThrown()

        and: 'but the caller is told nothing was kept — a stop that never happened is not a keep'
        !kept
    }

    // FR3 of polish-sandbox-forensics: a daemon that answers "no such container" is not an
    // outage and does not throw, yet it is just as much a stop that did not take.
    def "FR3: a stop the daemon refuses reports as not kept, without throwing"() {
        given:
        docker.onRun = { args ->
            DockerResult.of(1, '', 'No such container: gnomish-box-k1')
        }

        when:
        def kept = keeper.stopKeeping(BOX)

        then:
        noExceptionThrown()
        !kept
    }

    // FR2, NFR-O1, UX1, M2 of polish-sandbox-forensics: this line, not the caller's, is where the
    // operator reads what survived a park, an abort or a rejected self-check — with a name that
    // goes straight into `docker logs`.
    // Scenario: sandbox/execution-environment / Keep notice names the kept box
    def "FR2: a successful keep announces the kept container by name"() {
        given:
        def capture = LogCaptureSupport.attach(ContainerEnvironmentKeeper)

        when:
        keeper.stopKeeping(BOX)

        then:
        def notice = capture.list.find { it.level == Level.INFO }
        notice != null
        notice.formattedMessage.contains('gnomish-box-k1-s1')

        cleanup:
        capture.detach()
    }

    def "the best-effort failure path still swallows, and announces nothing kept"() {
        given:
        docker.onRun = { List<String> args ->
            throw new DockerUnavailableException('down', null as Throwable)
        } as Closure<DockerResult>
        def capture = LogCaptureSupport.attach(ContainerEnvironmentKeeper, Level.DEBUG)

        when:
        keeper.stopKeeping(BOX)

        then: 'no keep was announced — nothing was kept'
        noExceptionThrown()
        capture.list.findAll { it.level == Level.INFO } == []

        and: 'but the swallowed failure still left a trace naming the container'
        def trace = capture.list.find { it.level == Level.DEBUG }
        trace != null
        trace.formattedMessage.contains('gnomish-box-k1-s1')

        cleanup:
        capture.detach()
    }

    // FR9 of harden-verification-integrity, task 2.1's bridge: a run's end holds the round key, not
    // the box's name, so the keep finds the key's task containers by their labels
    def "FR9: the key-scoped keep stops the task containers the key's labels select, and no guard"() {
        given:
        docker.onRun = { List<String> args ->
            args == LIST
            ? DockerResult.of(0, 'gnomish-guard-k1-k0\ngnomish-box-k1-k0\n', '')
            : DockerResult.of(0, '', '')
        }

        when:
        keeper.stopKeeping('k1')

        then: 'the listing, then one stop of the task container under its own minted name'
        docker.runs == [
            LIST,
            DockerCommands.stop('gnomish-box-k1-k0')
        ]
    }

    def "FR9: a key-scoped keep the runtime will not list for keeps nothing, and leaves a trace"() {
        given:
        def capture = LogCaptureSupport.attach(ContainerEnvironmentKeeper, Level.DEBUG)
        docker.onRun = { List<String> args ->
            throw new DockerUnavailableException('down', null as Throwable)
        } as Closure<DockerResult>

        when:
        keeper.stopKeeping('k1')

        then:
        noExceptionThrown()
        docker.runs == [LIST]
        def trace = capture.list.find { it.level == Level.DEBUG }
        trace.formattedMessage.contains('environment k1')
        trace.throwableProxy != null

        cleanup:
        capture.detach()
    }

    def "FR9: a key-scoped keep whose listing is refused stops nothing"() {
        given:
        docker.onRun = { List<String> args ->
            DockerResult.of(1, 'gnomish-box-k1-k0\n', 'refused')
        }

        when:
        keeper.stopKeeping('k1')

        then:
        docker.runs == [LIST]
    }
}
