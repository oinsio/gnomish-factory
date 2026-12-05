package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.domain.engine.port.DiskHeadroom
import com.github.oinsio.gnomish.domain.engine.port.DiskThresholds
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR15 of harden-verification-integrity, design D17 as amended 2026-12-04: the free-space probe a
 * task's run hands the engine's failed-round gate ({@link ContainerEnvironments#diskProbe}) reads the
 * runtime through the one {@code df} owner on the installation's sandbox image, judged against the
 * host's thresholds, its probe container stamped as the run's round box's probe — the task key, role
 * {@code probe}, the run's ownership — and it only reads: it creates no box object and reclaims
 * nothing. Over the scripted daemon.
 */
class RunDiskProbeSpec extends Specification {

    static final String KEY = 'org-repo-7'
    static final SandboxProperties SANDBOX =
    new SandboxProperties('gnomish/img', null, null, null, null, false, null, null, null, null, null, null)

    @TempDir
    Path tempDir

    def docker = new ScriptedSandboxDocker()

    def "FR15: the run's probe reads the runtime once per read, stamped as the run's round box's probe"() {
        given: '100 GiB with 5 GiB free, under the default 10 % of bytes'
        docker.diskReport = {
            -> RecordingDockerCli.dfReport(100L * 1024 * 1024, 5L * 1024 * 1024, 1_000_000, 500_000)
        }
        int reclaims = 0
        docker.reclaim = {
            -> reclaims++
        } as com.github.oinsio.gnomish.app.sandboxlifecycle.LeftoverReclaim
        def probe = docker.environments(KEY, tempDir.resolve('clone'), SANDBOX, tempDir.resolve('guards'),
                StampFixture.tracked('proj-1', KEY)).diskProbe()

        when:
        def reading = probe.read()

        then: 'the reading the df owner parsed, judged by the host thresholds'
        reading == new DiskHeadroom(5L * 1024 * 1024 * 1024, 100L * 1024 * 1024 * 1024, 500_000, 1_000_000,
                DiskThresholds.DEFAULTS)
        !reading.sufficient()

        and: 'one probe run, on the sandbox image, stamped for the task key in role probe, with the tenure'
        def probes = docker.runs.findAll { RecordingDockerCli.isDiskProbe(it) }
        probes.size() == 1
        probes[0].contains('gnomish/img')
        probes[0].contains(FactoryDockerLabels.TASK_LABEL + '=' + KEY)
        probes[0].contains(FactoryDockerLabels.ROLE_LABEL + '=' + ObjectRole.PROBE.label())
        probes[0].any { it.startsWith(FactoryDockerLabels.EPOCH_LABEL + '=') }

        and: 'it only read: no box object, no reclaim'
        docker.runs.size() == 1
        reclaims == 0
    }
}
