package com.github.oinsio.gnomish.sandbox.environment

import spock.lang.Specification

/**
 * FR2 of add-serve-sandbox-lifecycle; FR11, design D14 of harden-verification-integrity: {@code
 * ownershipLabelArgs} is the single seam every creation command splices its label flags from, and
 * it takes a whole {@link BoxStamp}, so a factory object with a partial label set is impossible by
 * construction — there is no other code path that builds {@code --label} flags. Also covers the
 * blank-projectId guard of the {@link ObjectOwnership} the stamp extends.
 */
class FactoryDockerLabelsSpec extends Specification {

    static final BoxName BOX = BoxNames.name('k1')

    // Scenario: sandbox/execution-environment / Every factory object is labelled from creation
    def "FR2, FR11: ownershipLabelArgs carries the whole stamp, in order"() {
        expect:
        FactoryDockerLabels.ownershipLabelArgs(StampFixture.box(BOX, StampFixture.tracked('proj-1'))) == [
            '--label',
            'com.github.oinsio.gnomish.factory=true',
            '--label',
            'com.github.oinsio.gnomish.task=k1',
            '--label',
            'com.github.oinsio.gnomish.mode=tracked',
            '--label',
            'com.github.oinsio.gnomish.project=proj-1',
            '--label',
            'com.github.oinsio.gnomish.role=main',
            '--label',
            'com.github.oinsio.gnomish.instance=' + StampFixture.INSTANCE.value(),
            '--label',
            'com.github.oinsio.gnomish.epoch=7',
        ]
    }

    def "FR2, FR11: a manual stamp carries the manual mode, its role and instance, and no epoch"() {
        when:
        def args = FactoryDockerLabels.ownershipLabelArgs(StampFixture.guard(BOX, StampFixture.manual('proj-1')))

        then:
        args.containsAll([
            'com.github.oinsio.gnomish.mode=manual',
            'com.github.oinsio.gnomish.role=guard',
            'com.github.oinsio.gnomish.instance=' + StampFixture.INSTANCE.value()
        ])
        !args.any { it.startsWith(FactoryDockerLabels.EPOCH_LABEL) }
        args.count { it == '--label' } == 6
    }

    // Scenario: sandbox/sandbox-lifecycle / No secret material in labels
    def "NFR-S1 of add-serve-sandbox-lifecycle: label values come only from the key, the mode, the project id and the stamp's identifiers"() {
        given: 'the sanitized environment key, the mode, a digest-shaped project identity, a role, the instance and the epoch'
        def stamp = StampFixture.seedHelper(BoxNames.name('task-42'), StampFixture.tracked('a1b2c3d4e5f6'))

        when:
        def args = FactoryDockerLabels.ownershipLabelArgs(stamp)

        then: 'exactly seven labels, and every value is one of the inputs (or the fixed marker)'
        args.count { it == '--label' } == 7

        and:
        args.findAll {
            it != '--label'
        }.collect {
            it.substring(it.indexOf('=') + 1)
        }.toSet() ==
        [
            'true',
            'task-42',
            'tracked',
            'a1b2c3d4e5f6',
            'seed-helper',
            StampFixture.INSTANCE.value(),
            '7'
        ] as Set
    }

    def "FR8: projectLabelFilter scopes a listing to one project id"() {
        expect:
        FactoryDockerLabels.projectLabelFilter('proj-1') == 'label=com.github.oinsio.gnomish.project=proj-1'
    }

    def "NFR-S1: the stamp's ownership refuses a blank project id"() {
        when:
        BoxStamp.readinessProbe(projectId, StampFixture.INSTANCE)

        then:
        thrown(IllegalArgumentException)

        where:
        projectId << ['', '   ']
    }
}
