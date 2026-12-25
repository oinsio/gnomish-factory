package com.github.oinsio.gnomish.sandbox.environment

import spock.lang.Specification

/**
 * FR18, FR21 of model-task-run-aggregate (design D21, as amended by the review of task 13.2): the
 * name of an object is parsed into its box in one place, which the finder of existing boxes and the
 * grouping of the host's objects both call.
 */
class BoxObjectNameSpec extends Specification {

    def "D21: an object of a box under its key is read back as that box and its prefix"() {
        expect:
        BoxObjectName.parse(name, key) == Optional.of(new BoxObjectName(box, prefix))

        where:
        name | key || box | prefix
        'gnomish-box-k1-a1' | 'k1' || new BoxName('k1', ObjectRole.MAIN_BOX, 'a1') | FactoryDockerLabels.CONTAINER_PREFIX
        'gnomish-guard-k1-a1' | 'k1' || new BoxName('k1', ObjectRole.MAIN_BOX, 'a1') | FactoryDockerLabels.GUARD_PREFIX
        'gnomish-vol-k1-j-b2' | 'k1-j' || new BoxName('k1', ObjectRole.JUDGE, 'b2') | FactoryDockerLabels.VOLUME_PREFIX
        'gnomish-net-k1-v-c3' | 'k1-v' || new BoxName('k1', ObjectRole.VERIFICATION, 'c3') | FactoryDockerLabels.NETWORK_PREFIX
    }

    def "D21: a name that is no object of a box of the key, or a key with no task, reads as no box"() {
        expect:
        BoxObjectName.parse(name, key).isEmpty()

        where:
        name | key
        'gnomish-box-k1-a1' | null
        'gnomish-box--j-a1' | '-j'
        'gnomish-box-k1-a1' | ''
        'gnomish-box-k1' | 'k1'
        'gnomish-box-k1-' | 'k1'
        'gnomish-box-k1-Bad' | 'k1'
        'gnomish-box-k2-a1' | 'k1'
        'gnomish-salvage-k1-a1' | 'k1'
        'operator-k1-a1' | 'k1'
    }

    def "D21: the prefixes are the four objects of a box, in the order container, guard, volume, network"() {
        expect:
        BoxObjectName.PREFIXES == [
            FactoryDockerLabels.CONTAINER_PREFIX,
            FactoryDockerLabels.GUARD_PREFIX,
            FactoryDockerLabels.VOLUME_PREFIX,
            FactoryDockerLabels.NETWORK_PREFIX
        ]
    }
}
