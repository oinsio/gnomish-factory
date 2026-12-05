package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.app.sandboxlifecycle.LeftoverReclaim
import com.github.oinsio.gnomish.domain.engine.port.DiskThresholds
import com.github.oinsio.gnomish.sandbox.ResourceLimits
import com.github.oinsio.gnomish.sandbox.SandboxEgress
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import java.nio.file.Path
import spock.lang.Specification

/**
 * FR13 of tighten-spec-contract (design D12, finding F82): the installation's box equipment owns
 * the two projections every box built from it shares — the container settings and a role's guard
 * config directory — so no consumer composes them on its own. The ownership is the run's, not the
 * installation's ({@link RunOwnership}, design D14 as amended of harden-verification-integrity).
 */
class BoxEquipmentSpec extends Specification implements ContainerEnvironmentsFixture {

    static final ResourceLimits LIMITS = new ResourceLimits('2', '2g', 512L, '10g')

    private BoxEquipment equipment(SandboxProperties properties) {
        new BoxEquipment(docker, properties, SandboxEgress.none(), timing, Path.of('/factory/guard-config'), ImageContractCheck.current(), new SequentialBoxSuffixes(), new BoxHeadroom(DiskThresholds.DEFAULTS, LeftoverReclaim.NONE))
    }

    def "FR13: a role's guard config renders under the installation's guard config root, in the key's own directory"() {
        expect:
        equipment(sandbox).guardConfig('org-repo-9-j') == Path.of('/factory/guard-config/org-repo-9-j')
    }

    def "FR13: the container settings are the sandbox config's image, runtime, limits and disk-quota opt-in"() {
        given:
        def properties = new SandboxProperties('gnomish/img', 'runsc', null, LIMITS, null, true, null, null, null, null, null, null)

        expect:
        equipment(properties).containerSettings() == new TaskContainerSettings('gnomish/img', 'runsc', LIMITS, true)
    }

    def "FR13: an installation without an image builds its equipment, and refuses only when a box's settings are asked for"() {
        given: 'a host-only installation: no image configured'
        def properties = new SandboxProperties(null, null, null, null, null, false, null, null, null, null, null, null)
        def equipment = equipment(properties)

        when:
        equipment.containerSettings()

        then:
        def e = thrown(IllegalStateException)
        e.message.contains('factory.sandbox.image')
    }

    // FR14, design D17 of harden-verification-integrity: the thresholds are the installation's, the
    // reclaim the run's — handed over per task, with everything else of the equipment kept.
    def "FR14: a run's reclaim replaces the equipment's, keeping its thresholds and every other part"() {
        given:
        def installation = new BoxEquipment(docker, sandbox, SandboxEgress.none(), timing, Path.of('/g'), ImageContractCheck.current(),
                new SequentialBoxSuffixes(), new BoxHeadroom(new DiskThresholds(20, 7), LeftoverReclaim.NONE))
        def runs = { -> } as LeftoverReclaim

        when:
        def run = installation.reclaimingThrough(runs)

        then:
        run.headroom() == new BoxHeadroom(new DiskThresholds(20, 7), runs)
        run.docker().is(installation.docker())
        run.sandbox().is(installation.sandbox())
        run.egress().is(installation.egress())
        run.timing().is(installation.timing())
        run.guardConfigRoot().is(installation.guardConfigRoot())
        run.imageContract().is(installation.imageContract())
        run.suffixes().is(installation.suffixes())
    }
}
