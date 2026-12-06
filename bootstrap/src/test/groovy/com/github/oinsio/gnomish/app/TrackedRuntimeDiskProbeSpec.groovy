package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.domain.engine.port.DiskThresholds
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import com.github.oinsio.gnomish.sandbox.environment.DockerCli
import com.github.oinsio.gnomish.sandbox.environment.GuardImageAvailability
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.TimeUnit
import spock.lang.IgnoreIf
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

/**
 * FR14 of harden-verification-integrity (design D17): the runtime-disk condition's recovery probe is
 * the Docker adapter's free-space probe asked for no task, on the configured sandbox image, judged
 * against the host's thresholds — on a real runtime, whose probe volume goes with its container.
 */
class TrackedRuntimeDiskProbeSpec extends Specification implements BareGitRepoFixture {

    @TempDir
    Path tempDir

    private TrackedRuntimeDiskProbe probe(String image) {
        def clone = initWorkingRepo(tempDir, 'project')
        def scope = RegisteredCloneFixture.scope(RegisteredCloneFixture.registered(tempDir.resolve('home'), clone))
        def sandbox = new SandboxProperties(image, null, null, null, null, false, 'acme-widgets', null, null, null, 7, 3)
        def factory = new FactoryProperties(null, null, null, null)
        new TrackedRuntimeDiskProbe(new TrackedImageReadiness(scope, sandbox, factory), sandbox, factory)
    }

    def "no configured image is refused naming the key, before the runtime is asked"() {
        when:
        probe(null).read()

        then:
        def refused = thrown(NullPointerException)
        refused.message == 'factory.sandbox.image'
    }

    @Timeout(value = 300, unit = TimeUnit.SECONDS)
    @IgnoreIf(value = {
        !GuardImageAvailability.available()
    }, reason = 'Docker daemon unavailable')
    def "a real runtime answers a reading judged by the host's thresholds, and the probe leaves no volume"() {
        when:
        def headroom = probe(FakeAgentSandboxImage.ensureBuilt('plain-round')).read()

        then:
        headroom.thresholds() == new DiskThresholds(7, 3)
        headroom.totalBytes() > 0
        headroom.freeBytes() <= headroom.totalBytes()

        and: 'no probe volume of the project is left behind'
        def listed = new DockerCli(Duration.ofSeconds(60)).run([
            'volume',
            'ls',
            '-q',
            '--filter',
            'label=com.github.oinsio.gnomish.project=acme-widgets',
            '--filter',
            'label=com.github.oinsio.gnomish.role=probe'
        ])
        listed.ok()
        listed.stdout().isBlank()
    }
}
