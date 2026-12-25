package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist
import com.github.oinsio.gnomish.sandbox.ResourceLimits
import com.github.oinsio.gnomish.subprocess.ProcessLaunch
import com.github.oinsio.gnomish.testfixtures.TestChildEnvironment
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR8, NFR-R5 of harden-verification-integrity (design D13 as amended 2026-12-02): the port's stop. The
 * container adapter stops its own box's container through the keep's one stop, keeps the volume and
 * the network, and does it once — a second call runs nothing; a box no materialize named stops
 * nothing. A stopped box is then disposed as any box is. The host adapter has nothing to stop.
 */
class ContainerEnvironmentStopSpec extends Specification {

    static final String KEY = 'org-repo-7'

    @TempDir
    Path tempDir

    def docker = new RecordingDockerCli()

    def setup() {
        docker.onRun = { List<String> args ->
            RecordingDockerCli.answerDeclaredVolumes(args, 'null')
            ?: (args[0] == 'inspect' ? DockerResult.of(1, '', 'No such object') : DockerResult.of(0, '', ''))
        }
    }

    private ContainerTaskExecutionEnvironment env() {
        new ContainerTaskExecutionEnvironment(
                BoxEquipmentFixture.forBox(docker, 'gnomish/img', new ResourceLimits('2', '2g', 512L, '10g'), new VirtualClock()),
                BoxNames.cell(KEY), new BoxGitLink(Path.of('/factory/clone'), { String c, String b -> } as ContainerHarvest),
                ChildEnvAllowlist.none(), StampFixture.tracked('proj-1'))
    }

    def "FR8, D13: stop stops the box's container once, keeping its volume and network"() {
        given:
        def e = env()
        e.materialize('task/x', null)
        docker.runs.clear()

        when:
        e.stop()
        e.stop()

        then: 'one stop of the container the materialize named, and nothing removed'
        docker.runs == [
            DockerCommands.stop('gnomish-box-' + KEY + '-s1')
        ]
    }

    def "FR8, D13: a box no materialize named stops nothing"() {
        when:
        env().stop()

        then:
        docker.runs.isEmpty()
    }

    def "FR8, D13: a stopped box is disposed as any box is"() {
        given:
        def e = env()
        e.materialize('task/x', null)
        e.stop()
        docker.runs.clear()

        when:
        e.dispose()

        then: 'the four removals, then the listings the answer is judged by (D22 of model-task-run-aggregate)'
        docker.runs.take(4) == [
            DockerCommands.removeContainer('gnomish-box-' + KEY + '-s1'),
            GuardCommands.removeGuard(BoxNames.name(KEY)),
            DockerCommands.removeVolume('gnomish-vol-' + KEY + '-s1'),
            DockerCommands.removeNetwork('gnomish-net-' + KEY + '-s1'),
        ]
    }

    def "FR8, D13: the host environment has nothing to stop, and its working copy and scratch area stay"() {
        given:
        def workingCopy = Files.createDirectories(tempDir.resolve('work'))
        def e = new HostTaskExecutionEnvironment(workingCopy, new VirtualClock(), TestChildEnvironment.hostAllowlist(),
                ProcessLaunch.grouped())
        e.materialize('task/x', null)
        def scratch = Path.of(e.scratchRoot())

        when:
        e.stop()

        then:
        Files.isDirectory(scratch)
        e.scratchRoot() == scratch.toString()

        cleanup:
        e.dispose()
    }
}
