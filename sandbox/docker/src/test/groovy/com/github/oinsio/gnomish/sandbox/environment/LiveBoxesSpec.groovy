package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.app.port.run.ContainerRuntimeUnavailableException
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * NFR-R3, design D10 and D18 of harden-verification-integrity (task 3.1): the process's live set —
 * a name is reserved once, released idempotently, read as one snapshot — and the box creation's
 * order around it, driven through the per-task seam a run builds its boxes with, over the scripted
 * daemon: the name is in the set before the runtime is asked anything, stays while the box is in
 * use, leaves after the box's objects are removed, and leaves at once when the creation failed.
 */
class LiveBoxesSpec extends Specification {

    static final String KEY = 'org-repo-7'
    static final BoxName ROUND = BoxNames.name(KEY)

    @TempDir
    Path tempDir

    def docker = new ScriptedSandboxDocker()

    private ContainerEnvironments seam() {
        def sandbox = new SandboxProperties('gnomish/img', null, null, null, null, false, null, null, null, null)
        docker.environments(KEY, tempDir.resolve('clone'), sandbox, tempDir.resolve('guards'))
    }

    /** Records the live set's content at every command the runtime is asked, then answers as scripted. */
    private List<Set<BoxName>> recordingTheSet(Closure<Boolean> which = {
                true
            }) {
        List<Set<BoxName>> seen = []
        Closure<DockerResult> scripted = docker.onRun
        docker.onRun = { List<String> args ->
            if (which(args)) {
                seen << docker.liveBoxes.names()
            }
            scripted(args)
        }
        seen
    }

    def "NFR-R3: a name is reserved once — a second reservation is refused, and the first stays"() {
        given:
        def live = new LiveBoxes()
        live.reserveBox(ROUND)

        when:
        live.reserveBox(new BoxName(KEY, ObjectRole.MAIN_BOX, 's1'))

        then:
        def refused = thrown(IllegalStateException)
        refused.message.contains(ROUND.stem())
        live.names() == [ROUND] as Set
    }

    def "NFR-R3: a release is idempotent, and the read is a snapshot detached from later writes"() {
        given:
        def live = new LiveBoxes()
        def judge = BoxNames.name(KEY, ObjectRole.JUDGE)
        live.reserveBox(ROUND)
        live.reserveBox(judge)

        when:
        def snapshot = live.names()
        live.releaseBox(ROUND)
        live.releaseBox(ROUND)

        then:
        snapshot == [ROUND, judge] as Set
        live.names() == [judge] as Set

        when:
        snapshot.add(ROUND)

        then:
        thrown(UnsupportedOperationException)
    }

    def "NFR-R3, D10: the box's name is in the live set before the runtime is asked anything, and stays while the box is in use"() {
        given:
        def seen = recordingTheSet()

        when:
        seam().roundEnvironment().materialize('gnomish/t', null)

        then: 'the first command the box issued was the image inspection, and the name was in the set already'
        docker.runs.first() == DockerCommands.inspectImageConfig('gnomish/img')
        !seen.isEmpty()
        seen.every { it == [ROUND] as Set }

        and: 'the materialized box is still in use'
        docker.liveBoxes.names() == [ROUND] as Set
    }

    def "NFR-R3: the name leaves the live set after the box's objects are removed, never before"() {
        given:
        def environment = seam().roundEnvironment()
        environment.materialize('gnomish/t', null)
        def removing = recordingTheSet { List<String> args ->
            args.take(2) in [
                ['rm', '-f'],
                ['volume', 'rm'],
                ['network', 'rm']
            ]
        }

        when:
        environment.dispose()

        then: 'every removal ran while the name was in use, and the name left after the last'
        removing.size() == 4
        removing.every { it == [ROUND] as Set }
        docker.liveBoxes.names().isEmpty()
    }

    def "NFR-R3, D9: a creation that fails part-way releases its name, and leaves what it created to the sweep (#failure)"() {
        given: 'the volume creation fails, after the network exists'
        Closure<DockerResult> scripted = docker.onRun
        docker.onRun = { List<String> args ->
            if (args.take(2) == ['volume', 'create']) {
                if (outage) {
                    throw new DockerUnavailableException('daemon gone', (Throwable) null)
                }
                return DockerResult.of(1, '', 'no space left on device')
            }
            scripted(args)
        }

        when:
        seam().roundEnvironment().materialize('gnomish/t', null)

        then: 'the failure is the creation\'s own, and the name is no longer in use'
        def failed = thrown(RuntimeException)
        failed.class.simpleName == expected
        docker.liveBoxes.names().isEmpty()

        and: 'the network it created stays, a remnant the sweep judges from its stamp (design D9)'
        docker.objects.of(KEY) == [
            FactoryDockerLabels.networkName(ROUND)
        ]

        where:
        failure | outage || expected
        'outage' | true || ContainerRuntimeUnavailableException.simpleName
        'refusal' | false || 'DockerCommandFailedException'
    }
}
