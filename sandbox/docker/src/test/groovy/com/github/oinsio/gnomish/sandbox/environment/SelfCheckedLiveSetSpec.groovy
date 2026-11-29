package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.sandbox.CapabilityPassport
import com.github.oinsio.gnomish.sandbox.ExecCommand
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import java.nio.file.Path
import spock.lang.Specification

/**
 * NFR-R3, design D10 and D18 of harden-verification-integrity (task 3.1): the self-check decorator
 * is the writer of the live set for a box its check ends — a rejected box is kept, then released; a
 * box whose check could not run is released, since no caller holds it any longer; a box that passed
 * stays in use. The delegate's materialize entered the name (as {@link LiveBoxesSpec} pins), so
 * each feature starts with it reserved.
 */
class SelfCheckedLiveSetSpec extends Specification {

    def delegate = Mock(TaskExecutionEnvironment)
    def docker = new RecordingDockerCli()
    def live = new LiveBoxes()
    def guard = new EgressGuard(docker, BoxNames.minted('k1'), 'mitm:12', [], Path.of('/tmp/guard-k1'), StampFixture.tracked('proj-1'))

    /** A daemon that reports the guard running and accepts everything else. */
    def runningGuard = { List<String> args ->
        args == GuardCommands.inspectGuardRunning(BoxNames.name('k1'))
        ? DockerResult.of(0, 'true\n', '')
        : (args == GuardCommands.inspectNetworkInternal(BoxNames.name('k1'))
        ? DockerResult.of(0, 'true\n', '')
        : (args == GuardCommands.inspectRuntime(BoxNames.name('k1'))
        ? DockerResult.of(0, 'runc\n', '')
        : DockerResult.of(0, '', '')))
    }

    def setup() {
        live.reserveBox(BoxNames.name('k1'))
    }

    private SelfCheckedEnvironment checkedEnvironment() {
        new SelfCheckedEnvironment(
                delegate, new EnvironmentSelfCheck(delegate, guard, docker, BoxNames.minted('k1'), 'runc', [], { d -> }), guard, live)
    }

    def "NFR-R3: a rejected box leaves the live set after it was stopped and kept"() {
        given: 'the guard is up, but the in-box user is root — the first probe fails closed'
        Set<BoxName> atStop = null
        docker.onRun = { List<String> args ->
            if (args[0] == 'stop') {
                atStop = live.names()
            }
            runningGuard.call(args)
        }
        delegate.exec(_) >> ScriptedExecHandle.of(0, '0')

        when:
        checkedEnvironment().materialize('gnomish/t', null)

        then: 'the stop ran while the box was still in use, and the name left the set after it'
        thrown(SelfCheckFailedException)
        atStop == [BoxNames.name('k1')] as Set
        live.names().isEmpty()
    }

    def "NFR-R3: a self-check that cannot run releases the box, and its own failure propagates"() {
        given: 'the guard cannot come up'
        docker.onRun = { args -> DockerResult.of(1, '', 'no daemon') }

        when:
        checkedEnvironment().materialize('gnomish/t', null)

        then: 'the failure is the guard\'s, nothing was stopped, and the name is released'
        thrown(GuardUnavailableException)
        !docker.runs.any { it[0] == 'stop' }
        live.names().isEmpty()
    }

    def "NFR-R3: a box that passed its self-check stays in the live set"() {
        given: 'every probe passes and the isolation metadata matches the passport'
        docker.onRun = runningGuard
        delegate.exec(_) >> { ExecCommand c ->
            c.command() == ['id', '-u'] ? ScriptedExecHandle.of(0, '1000')
            : (c.command().contains('--noproxy') ? ScriptedExecHandle.of(7, '') : ScriptedExecHandle.of(0, '403'))
        }
        delegate.passport() >> CapabilityPassport.container()

        when:
        checkedEnvironment().materialize('gnomish/t', null)

        then:
        live.names() == [BoxNames.name('k1')] as Set
    }

    def "NFR-R3: a materialize the delegate failed leaves the release to the delegate, and runs no check"() {
        given:
        delegate.materialize(_, _) >> {
            throw new IllegalStateException('creation failed')
        }

        when:
        checkedEnvironment().materialize('gnomish/t', null)

        then: 'the decorator touched neither the runtime nor the set'
        thrown(IllegalStateException)
        docker.runs.isEmpty()
        live.names() == [BoxNames.name('k1')] as Set
    }
}
