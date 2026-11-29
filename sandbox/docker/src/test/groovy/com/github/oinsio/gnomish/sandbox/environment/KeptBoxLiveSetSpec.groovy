package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.app.port.git.GitSalvageFailedException
import com.github.oinsio.gnomish.app.port.run.ContainerRuntimeUnavailableException
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.sandbox.DenialRestoration
import com.github.oinsio.gnomish.sandbox.ResourceLimits
import java.nio.file.Path
import spock.lang.Specification

/**
 * NFR-R3, design D10, D18 and D20 of harden-verification-integrity (task 3.1): the two other writers
 * of the live set. The run's keep and {@code --discard-work} release every round box of the key they
 * stopped or disposed, and a resume's settlement releases each box it settled, a box whose salvage
 * threw included; the salvage helper's creation reserves the helper's name before it creates it and
 * releases it after the helper's removal, or at once when the creation did not go through.
 */
class KeptBoxLiveSetSpec extends Specification {

    def docker = new RecordingDockerCli()
    def equipment = BoxEquipmentFixture.forBox(docker, 'gnomish/img', ResourceLimits.defaults(), new VirtualClock())
    def live = equipment.liveBoxes()
    def ownership = StampFixture.tracked('proj-1', 'k1')
    def link = new BoxGitLink(Path.of('/factory/clone'), { String c, String b -> } as ContainerHarvest)
    def settlement = new KeptBoxSettlement(equipment, ownership, 'k1', link, {
        -> DenialRestoration.none()
    })
    def kept = new BoxName('k1', ObjectRole.MAIN_BOX, 'old1')

    /** The helper the fixture's first minted suffix names. */
    static final BoxName HELPER = new BoxName('k1', ObjectRole.MAIN_BOX, 's1')

    /** A daemon whose listing of {@code selector}'s containers finds the kept box, recording the set at each stop and removal. */
    private List<Set<BoxName>> keptBoxListed(StampSelector selector) {
        List<Set<BoxName>> seen = []
        docker.onRun = { List<String> args ->
            if (args[0] == 'stop' || args.take(2) == ['volume', 'rm']) {
                seen << live.names()
            }
            if (args == DockerLifecycleCommands.listStamped(ObjectKind.VOLUME, selector)) {
                return DockerResult.of(0, 'gnomish-vol-k1-old1\n', '')
            }
            DockerResult.of(0, args == DockerLifecycleCommands.listStamped(ObjectKind.CONTAINER, selector) ? 'gnomish-box-k1-old1\n' : '', '')
        }
        seen
    }

    def "NFR-R3: the run's keep releases each round box of the key after it stopped it"() {
        given: 'the present tenure\'s round box is in use'
        live.reserveBox(kept)
        def seen = keptBoxListed(ownership.boxesOf('k1'))

        when:
        settlement.stopAll()

        then: 'stopped while in use, released after'
        docker.runs.contains(DockerCommands.stop('gnomish-box-k1-old1'))
        seen == [[kept] as Set]
        live.names().isEmpty()
    }

    def "NFR-R3: --discard-work releases each round box of the key after it disposed it"() {
        given:
        live.reserveBox(kept)
        def seen = keptBoxListed(ownership.boxesOf('k1'))

        when:
        settlement.disposeAll()

        then:
        docker.runs.contains(DockerCommands.removeVolume('gnomish-vol-k1-old1'))
        seen == [[kept] as Set]
        live.names().isEmpty()
    }

    def "NFR-R3: a settled box is released whether its salvage went through or threw (#outcome)"() {
        given: 'a box of an earlier tenure of this process, still named in the set'
        live.reserveBox(kept)
        keptBoxListed(ownership.boxesBefore('k1'))

        when:
        try {
            settlement.salvage('gnomish/k1', { SalvageHelper helper ->
                if (throwing) {
                    throw new IllegalStateException('salvage failed')
                }
            } as KeptWorkSalvage)
        } catch (IllegalStateException ignored) {
            // the salvage's own failure reaches the resume unchanged; this feature asserts the set
        }

        then: 'the helper ran over the kept volume, and neither the box nor the helper is in use any longer'
        docker.runs.any { it.take(2) == ['run', '-d'] }
        live.names().isEmpty()

        where:
        outcome | throwing
        'salvaged' | false
        'salvage threw' | true
    }

    def "NFR-R3, D20: the helper's name is in the live set before its creation and leaves after its removal"() {
        given:
        Set<BoxName> atCreation = null
        docker.onRun = { List<String> args ->
            if (args.take(2) == ['run', '-d']) {
                atCreation = live.names()
            }
            DockerResult.of(0, '', '')
        }
        def helpers = new SalvageHelpers(equipment, ownership, link, 'gnomish/k1')

        when:
        def helper = helpers.over(kept)

        then:
        atCreation == [HELPER] as Set
        live.names() == [HELPER] as Set

        when:
        helper.dispose()

        then:
        docker.runs.last() == SalvageHelperCommands.remove('gnomish-salvage-k1-s1')
        live.names().isEmpty()
    }

    def "NFR-R3, D20: a helper creation that did not go through leaves no name in use (#failure)"() {
        given:
        docker.onRun = { List<String> args ->
            if (args.take(2) == ['run', '-d']) {
                if (outage) {
                    throw new DockerUnavailableException('daemon gone', (Throwable) null)
                }
                return DockerResult.of(125, '', 'no such image')
            }
            DockerResult.of(0, '', '')
        }

        when:
        new SalvageHelpers(equipment, ownership, link, 'gnomish/k1').over(kept)

        then:
        def failed = thrown(RuntimeException)
        failed.class == expected
        live.names().isEmpty()

        where:
        failure | outage || expected
        'outage' | true || ContainerRuntimeUnavailableException
        'refusal' | false || GitSalvageFailedException
    }

    def "NFR-R3: a helper creation the runtime rejects otherwise releases the name and propagates the failure"() {
        given:
        docker.onRun = { List<String> args ->
            if (args.take(2) == ['run', '-d']) {
                throw new IllegalStateException('argv refused')
            }
            DockerResult.of(0, '', '')
        }

        when:
        new SalvageHelpers(equipment, ownership, link, 'gnomish/k1').over(kept)

        then:
        thrown(IllegalStateException)
        live.names().isEmpty()
    }
}
