package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.app.sandboxlifecycle.LeftoverReclaim
import com.github.oinsio.gnomish.domain.engine.port.DiskThresholds
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist
import com.github.oinsio.gnomish.sandbox.DenialRestoration
import com.github.oinsio.gnomish.sandbox.SandboxEgress
import com.github.oinsio.gnomish.testfixtures.TestChildEnvironment
import java.nio.file.Path
import spock.lang.Specification

/**
 * FR6, FR9 of add-sandbox-core: the seam methods of {@code ContainerEnvironments}
 * that the assemblies and end-of-task bookkeeping drive — the production
 * construction through {@code ContainerEnvironmentFactory.forTask} (FR19 of
 * make-checkpoint-gate-durable), the credential-scrub probe, and the keep
 * semantics of {@code stopKeeping}.
 *
 * <p>New spec file for task 6.1 of split-into-modules: these lines were killed
 * only incidentally, by the composition root's container-mode specs that now
 * live in other modules. Per-module PIT (D6) needs this module's own specs to
 * cover its own classes — same reasoning as {@code ExecCommandSpec} at task 3.1.
 */
class ContainerEnvironmentsSeamSpec extends Specification implements ContainerEnvironmentsFixture {

    static final String KEY = 'org-repo-9'

    private ContainerEnvironments factoryBuilt(OwnershipMode mode, ChildEnvAllowlist allowlist) {
        new ContainerEnvironmentFactory(sandbox, SandboxEgress.none(), timing, Path.of('/factory/guard-config'),
                DiskThresholds.DEFAULTS).forTask(
                KEY, new BoxGitLink(Path.of('/factory/clone'), harvester), allowlist, StampFixture.of(mode),
                { -> DenialRestoration.none() }, [], LeftoverReclaim.NONE)
    }

    // FR19 of make-checkpoint-gate-durable: the app-layer assemblies construct through the
    // factory because DockerCli is package-private; the per-task half — the key and the run's
    // ownership, its mode among it (design D14 as amended of harden-verification-integrity) — comes
    // from forTask
    def "the factory builds the per-task seam for the key and the run ownership's mode it was given"() {
        when: 'the production construction path runs'
        def seam = factoryBuilt(mode, ChildEnvAllowlist.none())

        then: 'the seam is real, carries the round key it was built for and the run\'s mode'
        seam.baseKey() == KEY
        seam.ownershipMode() == mode

        where:
        mode << [
            OwnershipMode.TRACKED,
            OwnershipMode.MANUAL
        ]
    }

    // FR18, FR22 of supervise-daemon-loops-and-embed-dashboard (design D22): the run that owns
    // the seam reads its time equipment from the box timing the factory was built with, so a
    // run and its boxes measure on one time source
    def "a factory-built seam carries the installation's box timing"() {
        expect:
        factoryBuilt(OwnershipMode.TRACKED, ChildEnvAllowlist.none()).timing().is(timing)
    }

    // FR9 of add-sandbox-core, FR19 of make-checkpoint-gate-durable: the per-task allowlist
    // handed to forTask is the one the built seam scrubs with
    def "a factory-built seam scrubs exactly the credentials of the allowlist it was given"() {
        expect:
        factoryBuilt(OwnershipMode.TRACKED, TestChildEnvironment.hostAllowlist([], ['GNOMISH_PROBE_TOKEN']))
        .scrubsCredential('GNOMISH_PROBE_TOKEN')

        and:
        !factoryBuilt(OwnershipMode.TRACKED, ChildEnvAllowlist.none()).scrubsCredential('GNOMISH_PROBE_TOKEN')
    }

    // FR2 of add-serve-sandbox-lifecycle: the seam reports the mode it was built with, not a
    // default — this is what lets a composition root's wiring be asserted without a live daemon
    // (`ManualRunRunnerContainerOwnershipSpec` in bootstrap reads exactly this).
    def "ownershipMode reports the mode the seam was constructed with"() {
        expect:
        environments(KEY, ChildEnvAllowlist.none()).ownershipMode() == OwnershipMode.TRACKED

        and:
        new ContainerEnvironments(
                new BoxEquipment(docker, sandbox, SandboxEgress.none(), timing, Path.of('/factory/guard-config'), ImageContractCheck.current(), new SequentialBoxSuffixes(), new BoxHeadroom(DiskThresholds.DEFAULTS, LeftoverReclaim.NONE)),
                KEY, new BoxGitLink(Path.of('/factory/clone'), harvester), ChildEnvAllowlist.none(), StampFixture.manual(),
                { -> DenialRestoration.none() }, [])
                .ownershipMode() == OwnershipMode.MANUAL
    }

    // FR9: the probe answers what the composed allowlist actually does, never a hardwired boolean
    def "scrubsCredential is true only for a name the allowlist scrubs"() {
        expect: 'a declared credential name is scrubbed'
        environments(KEY, TestChildEnvironment.hostAllowlist([], ['GNOMISH_PROBE_TOKEN'])).scrubsCredential('GNOMISH_PROBE_TOKEN')

        and: 'a name no allowlist declares passes through, so the probe says not scrubbed'
        !environments(KEY, ChildEnvAllowlist.none()).scrubsCredential('GNOMISH_PROBE_TOKEN')
    }

    // FR6: keep semantics — the round containers are stopped, volume and network stay; FR9, D12 of
    // harden-verification-integrity: found by their stamp — the round key's boxes in the project —
    // and reached as kept boxes, never by a name computed from the key
    def "stopKeeping stops every round container of the key the project's stamp selects"() {
        given: 'the round key lists two boxes, one with its container and one without'
        def selector = StampFixture.tracked().boxesOf(KEY)
        docker.onRun = { List<String> args ->
            args == DockerLifecycleCommands.listStamped(ObjectKind.CONTAINER, selector)
            ? DockerResult.of(0, 'gnomish-guard-' + KEY + '-k0\ngnomish-box-' + KEY + '-k0\ngnomish-box-' + KEY + '-k1\n', '')
            : args == DockerLifecycleCommands.listStamped(ObjectKind.VOLUME, selector)
            ? DockerResult.of(0, 'gnomish-vol-' + KEY + '-k2\n', '') : DockerResult.of(0, '', '')
        }

        when:
        environments(KEY, ChildEnvAllowlist.none()).stopKeeping()

        then: 'the listings by project and key, then one stop per task container, none for the remnant'
        docker.runs == ObjectKind.values().collect {
            DockerLifecycleCommands.listStamped(it, selector)
        } + [
            DockerCommands.stop('gnomish-box-' + KEY + '-k0'),
            DockerCommands.stop('gnomish-box-' + KEY + '-k1')
        ]
        selector.projectId() == 'proj-1'
    }
}
