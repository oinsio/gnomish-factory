package com.github.oinsio.gnomish.sandbox.environment

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.sandboxlifecycle.LeftoverReclaim
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskRefusedException
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR14, design D17 as amended and D18 of harden-verification-integrity: every box creation — the
 * round box, the verification box, a judge or {@code program} request's box — reads the runtime's
 * free space before its first object; under the thresholds the run's own unowned leftovers are
 * disposed and the space read again, and still under the creation is refused with the typed
 * refusal before any object of the box exists. Driven through the per-task seam a run builds its
 * boxes with, over the scripted daemon.
 */
class BoxHeadroomSpec extends Specification {

    static final String KEY = 'org-repo-7'
    static final SandboxProperties SANDBOX =
    new SandboxProperties('gnomish/img', null, null, null, null, false, null, null, null, null, null, null)
    /** 100 GiB with 5 GiB free: under the default 10 % of bytes. */
    static final String FULL = RecordingDockerCli.dfReport(100L * 1024 * 1024, 5L * 1024 * 1024, 1_000_000, 500_000)
    /** Plenty of bytes, 1 % of inodes free: under the default 5 % of inodes. */
    static final String NO_INODES = RecordingDockerCli.dfReport(100L * 1024 * 1024, 50L * 1024 * 1024, 1_000_000, 10_000)

    @TempDir
    Path tempDir

    def docker = new ScriptedSandboxDocker()
    int reclaims = 0

    def setup() {
        docker.reclaim = { -> reclaims++ } as LeftoverReclaim
    }

    /** Answers the probe's reads in order, the last one for every read after it. */
    private void reads(String... reports) {
        def queue = reports.toList()
        docker.diskReport = { -> queue.size() > 1 ? queue.remove(0) : queue[0] }
    }

    private ContainerEnvironments seam() {
        docker.environments(KEY, tempDir.resolve('clone'), SANDBOX, tempDir.resolve('guards'))
    }

    private List<List<String>> objectsCreated() {
        docker.runs.findAll {
            it.take(2) in [
                ['network', 'create'],
                ['volume', 'create'],
                ['run', '-d']
            ]
        }
    }

    private int probes() {
        docker.runs.count { RecordingDockerCli.isDiskProbe(it) }
    }

    def "a creation with room reads once, reclaims nothing and creates its box: #box"() {
        when:
        create(seam())

        then:
        probes() == 1
        reclaims == 0
        !objectsCreated().isEmpty()

        where:
        box | create
        'round' | { ContainerEnvironments e ->
            e.roundEnvironment(RoundToken.of('c0ffee')).materialize('task/x', null)
        }
        'verification' | { ContainerEnvironments e ->
            e.verificationEnvironment('f00d').materialize('task/x', 'f00d')
        }
        'request' | { ContainerEnvironments e ->
            e.verificationEnvironment('f00d', ['api.example']).materialize('task/x', 'f00d')
        }
    }

    // Scenario: serve/factory-serve / Leftovers are reclaimed before the condition is raised
    def "FR14: under the threshold the run's own leftovers are reclaimed, and when that brings the space back the box is created"() {
        given:
        reads(FULL, RecordingDockerCli.PLENTY)

        when:
        seam().roundEnvironment(RoundToken.of('c0ffee')).materialize('task/x', null)

        then: 'one reclaim between the two reads, and the box created with no refusal'
        reclaims == 1
        probes() == 2
        !objectsCreated().isEmpty()
        notThrown(RuntimeDiskRefusedException)
    }

    def "FR14: still under the threshold after the reclaim, every kind of box is refused before any of its objects exists: #box"() {
        given:
        reads(report)

        when:
        create(seam())

        then:
        def refused = thrown(RuntimeDiskRefusedException)
        !refused.headroom().sufficient()
        reclaims == 1
        probes() == 2
        objectsCreated().isEmpty()
        !docker.runs.any { it.takeRight(2) == ['git', '--version'] }

        where:
        box | report | create
        'round' | FULL | { ContainerEnvironments e ->
            e.roundEnvironment(RoundToken.of('c0ffee')).materialize('task/x', null)
        }
        'verification' | NO_INODES | { ContainerEnvironments e ->
            e.verificationEnvironment('f00d').materialize('task/x', 'f00d')
        }
        'request' | FULL | { ContainerEnvironments e ->
            e.verificationEnvironment('f00d', ['api.example']).materialize('task/x', 'f00d')
        }
    }

    def "a reclaim that could not run is said at INFO, and the second read still decides"() {
        given:
        reads(FULL)
        docker.reclaim = {
            -> throw new IllegalStateException('sweep listing failed')
        } as LeftoverReclaim
        def logs = LogCaptureSupport.attach(BoxHeadroom)

        when:
        seam().roundEnvironment(RoundToken.of('c0ffee')).materialize('task/x', null)

        then:
        thrown(RuntimeDiskRefusedException)
        probes() == 2
        logs.list.any {
            it.level == Level.INFO && it.throwableProxy?.message == 'sweep listing failed'
        }

        cleanup:
        logs?.detach()
    }
}
