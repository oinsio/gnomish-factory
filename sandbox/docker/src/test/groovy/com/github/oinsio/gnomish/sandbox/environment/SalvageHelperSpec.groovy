package com.github.oinsio.gnomish.sandbox.environment

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.git.GitSalvageFailedException
import com.github.oinsio.gnomish.app.port.run.ContainerRuntimeUnavailableException
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.sandbox.ExecCommand
import com.github.oinsio.gnomish.sandbox.ResourceLimits
import com.github.oinsio.gnomish.sandbox.SealedTree
import com.github.oinsio.gnomish.sandbox.StderrPolicy
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.subprocess.StdinSource
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification

/**
 * FR9, NFR-R4, design D20 of harden-verification-integrity (task 2.4): a kept box's work is salvaged
 * in a salvage helper — a container of its own over the kept box's volume, stamped by the present
 * tenure — and never in the old box; helper and box are disposed after the salvage, and a box whose
 * salvage could not run is kept.
 */
class SalvageHelperSpec extends Specification {

    def docker = new RecordingDockerCli()
    def harvested = []
    def link = new BoxGitLink(Path.of('/factory/clone'), { String container, String branch ->
        harvested << [container, branch]
    } as ContainerHarvest)
    def equipment = BoxEquipmentFixture.forBox(docker, 'gnomish/img', ResourceLimits.defaults(), new VirtualClock())
    def ownership = StampFixture.tracked('proj-1', 'task-77')
    def helpers = new SalvageHelpers(equipment, ownership, link, 'gnomish/k1')
    def kept = new BoxName('k1', ObjectRole.MAIN_BOX, 'old1')

    /** The helper the fixture's first minted suffix names. */
    static final BoxName HELPER = new BoxName('k1', ObjectRole.MAIN_BOX, 's1')

    def "D20: the helper is a container of its own over the kept volume — no network, the image's task user, the present tenure's stamp"() {
        when:
        def helper = helpers.over(kept)

        then: 'one creation, under a name minted for it'
        helper.container() == 'gnomish-salvage-k1-s1'
        docker.runs == [
            SalvageHelperCommands.run(HELPER, kept, equipment.containerSettings(),
            ownership.stampFor(HELPER, ObjectRole.SALVAGE_HELPER))
        ]

        and: 'the argv mounts the old volume, joins no network and names no user'
        def argv = docker.runs.first()
        argv.take(5) == [
            'run',
            '-d',
            '--rm',
            '--name',
            'gnomish-salvage-k1-s1'
        ]
        argv.join(' ').contains('--network none')
        argv.join(' ').contains('-v gnomish-vol-k1-old1:/gnomish/work -w /gnomish/work gnomish/img sleep 2147483647')
        !argv.contains('--user')

        and: 'stamped as a salvage helper of the kept box key, by this instance and epoch'
        argv.join(' ').contains('--label com.github.oinsio.gnomish.role=salvage-helper')
        argv.join(' ').contains('--label com.github.oinsio.gnomish.task=k1')
        argv.join(' ').contains('--label com.github.oinsio.gnomish.instance=' + StampFixture.INSTANCE.value())
        argv.join(' ').contains('--label com.github.oinsio.gnomish.epoch=' + StampFixture.EPOCH.token())
    }

    def "D20: a refused helper creation fails the salvage, naming the kept box and the task"() {
        given:
        docker.onRun = { List<String> args ->
            args[0] == 'run' ? DockerResult.of(125, '', 'No such image') : DockerResult.of(0, '', '')
        }

        when:
        helpers.over(kept)

        then: 'nothing to salvage in; a half-created helper is removed by its name'
        def failure = thrown(GitSalvageFailedException)
        failure.message.contains('gnomish-box-k1-old1')
        failure.message.contains('task-77')
        docker.runs.last() == DockerCommands.removeContainer('gnomish-salvage-k1-s1')
    }

    def "D20: an unreachable runtime at the helper's creation is the operator's precondition"() {
        given:
        docker.onRun = { List<String> args ->
            throw new DockerUnavailableException('down', null as Throwable)
        }

        when:
        helpers.over(kept)

        then:
        thrown(ContainerRuntimeUnavailableException)
    }

    def "D20: an exec runs in the helper, never in the old box, forwarding no variable"() {
        given:
        def helper = helpers.over(kept)

        when: 'the recording seam refuses to start a process, after recording the launch'
        helper.exec(new ExecCommand([
            'sh',
            '-c',
            'git status --porcelain'
        ], [FOO: 'bar'], null, StderrPolicy.MERGED))

        then:
        thrown(IllegalStateException)
        docker.launches*.environment() == [[:]]
        docker.starts == [
            [
                'exec',
                '-w',
                '/gnomish/work',
                'gnomish-salvage-k1-s1',
                'sh',
                '-c',
                'git status --porcelain'
            ]
        ]
    }

    def "D20: an exec with input asks for -i"() {
        expect:
        SalvageHelperCommands.exec('c1', StdinSource.of('x'.bytes), ['cat']) == [
            'exec',
            '-w',
            '/gnomish/work',
            '-i',
            'c1',
            'cat'
        ]
        SalvageHelperCommands.exec('c1', StdinSource.NONE, ['cat']) == [
            'exec',
            '-w',
            '/gnomish/work',
            'c1',
            'cat'
        ]
    }

    def "D20: the harvest fetches the salvage commit from the helper's container"() {
        when:
        helpers.over(kept).harvest()

        then:
        harvested == [
            [
                'gnomish-salvage-k1-s1',
                'gnomish/k1'
            ]
        ]
    }

    def "D20: the helper refuses every operation but exec, harvest and dispose: #operation"() {
        given:
        TaskExecutionEnvironment helper = helpers.over(kept)

        when:
        call(helper)

        then:
        def refusal = thrown(IllegalStateException)
        refusal.message.contains(operation)

        where:
        operation | call
        'materialize' | { TaskExecutionEnvironment h ->
            h.materialize('b', null)
        }
        'putFile' | { TaskExecutionEnvironment h ->
            h.putFile('a', new byte[0])
        }
        'readFile' | { TaskExecutionEnvironment h -> h.readFile('a', 1L) }
        'sealTree' | { TaskExecutionEnvironment h ->
            h.sealTree(SealedTree.of([:]))
        }
        'scratchRoot' | { TaskExecutionEnvironment h -> h.scratchRoot() }
        'stop' | { TaskExecutionEnvironment h -> h.stop() }
    }

    def "D20: an exec in the helper starts a process there, stamped with the run's clock"() {
        given:
        def scripted = new ScriptedSandboxDocker()
        def at = Instant.parse('2026-03-04T05:06:07Z')
        def helper = new SalvageHelpers(
                BoxEquipmentFixture.forBox(scripted, 'gnomish/img', ResourceLimits.defaults(), new VirtualClock(at)),
                ownership, link, 'gnomish/k1').over(kept)

        when:
        def handle = helper.exec(new ExecCommand(['true'], [:], null, StderrPolicy.MERGED))

        then:
        handle.waitForExit() == 0
        handle.startedAt() == at
        scripted.starts.last() == [
            'exec',
            '-w',
            '/gnomish/work',
            'gnomish-salvage-k1-s1',
            'true'
        ]
    }

    def "D20: a refused or failed helper removal leaves a trace naming the helper; a removal that went through leaves none"() {
        given:
        def helper = helpers.over(kept)
        def capture = LogCaptureSupport.attach(SalvageHelper, Level.DEBUG)
        docker.onRun = { List<String> args ->
            if (outage) {
                throw new DockerUnavailableException('down', null as Throwable)
            }
            DockerResult.of(exit, '', 'gone')
        }

        when:
        helper.dispose()

        then:
        capture.list.any {
            it.formattedMessage.contains('gnomish-salvage-k1-s1')
        } == traced

        cleanup:
        capture.detach()

        where:
        outage | exit || traced
        false | 0 || false
        false | 1 || true
        true | 0 || true
    }

    def "D20: disposal removes the helper by its name, best-effort, and leaves the volume"() {
        given:
        def helper = helpers.over(kept)
        docker.runs.clear()
        docker.onRun = { List<String> args ->
            if (outage) {
                throw new DockerUnavailableException('down', null as Throwable)
            }
            DockerResult.of(exit, '', 'gone')
        }

        when:
        helper.dispose()

        then:
        noExceptionThrown()
        docker.runs == [
            DockerCommands.removeContainer('gnomish-salvage-k1-s1')
        ]

        where:
        outage | exit
        false | 0
        false | 1
        true | 0
    }

    def "D20: the helper's passport is the container's"() {
        expect:
        helpers.over(kept).passport() == com.github.oinsio.gnomish.sandbox.CapabilityPassport.container()
    }
}
