package com.github.oinsio.gnomish.sandbox.environment

import spock.lang.Specification

/**
 * `execution-environment` delta, "Container realization of lifecycle roles" (FR11, design D14 of
 * harden-verification-integrity): the role is read from the object's own role label, stamped at
 * its creation, never from its name or a live-task snapshot; the base task key from the
 * environment-key label.
 */
class ObjectRoleClassifierSpec extends Specification {

    private static Map<String, String> labelled(String role) {
        [(FactoryDockerLabels.TASK_LABEL): 'k1', (FactoryDockerLabels.ROLE_LABEL): role]
    }

    // Scenario: sandbox/execution-environment / Role recovered from the object itself
    def "FR11: the role is the one the role label names, whatever the object is called: #token"() {
        expect:
        ObjectRoleClassifier.classify(labelled(token)) == role

        where:
        token || role
        'main' || ObjectRole.MAIN_BOX
        'judge' || ObjectRole.JUDGE
        'verification' || ObjectRole.VERIFICATION
        'guard' || ObjectRole.GUARD
        'seed-helper' || ObjectRole.SEED_HELPER
        'salvage-helper' || ObjectRole.SALVAGE_HELPER
        'probe' || ObjectRole.PROBE
    }

    // Scenario: sandbox/execution-environment / An unnamed factory container is the seed helper
    def "a factory container carrying the seed-helper role label and no factory name is the seed helper"() {
        given: 'a name Docker generated, which no factory pattern matches'
        def object = new ListedDockerObject('a1b2c3d4e5f6', ObjectKind.CONTAINER, labelled('seed-helper'))

        expect:
        SandboxLifecycleClassification.of(object).role() == ObjectRole.SEED_HELPER
    }

    def "a name that looks like a box does not make an object without a role label a box"() {
        given:
        def object = new ListedDockerObject('gnomish-box-k1-s1', ObjectKind.CONTAINER, [(FactoryDockerLabels.TASK_LABEL): 'k1'])

        expect:
        SandboxLifecycleClassification.of(object).role() == ObjectRole.UNRECOGNIZED
    }

    def "an absent or unknown role label is unrecognized: #labels"() {
        expect:
        ObjectRoleClassifier.classify(labels) == ObjectRole.UNRECOGNIZED

        where:
        labels << [
            [:],
            [(FactoryDockerLabels.ROLE_LABEL): 'a-role-of-a-newer-build'],
            [(FactoryDockerLabels.ROLE_LABEL): '']
        ]
    }

    // Wire vocabulary round trip (testing.md): every stampable role's token reads back as itself;
    // the unrecognized role is the read side's answer and has no token.
    def "FR11: every role's label token reads back as the role: #role"() {
        expect:
        role.stampable() ? ObjectRole.fromLabel(role.label()) == role : role == ObjectRole.UNRECOGNIZED

        where:
        role << ObjectRole.values()
    }

    def "the unrecognized role has no token to stamp"() {
        when:
        ObjectRole.UNRECOGNIZED.label()

        then:
        thrown(IllegalStateException)
    }

    def "an unknown token and no token read as unrecognized"() {
        expect:
        ObjectRole.fromLabel('quarantined') == ObjectRole.UNRECOGNIZED
        ObjectRole.fromLabel(null) == ObjectRole.UNRECOGNIZED
    }

    def "disposableOnSight is true for every role but the main box and the unrecognized"() {
        expect:
        role.disposableOnSight() == !(role in [
            ObjectRole.MAIN_BOX,
            ObjectRole.UNRECOGNIZED
        ])

        where:
        role << ObjectRole.values()
    }

    def "the guard, the helpers and the unrecognized are removed by their own name; the boxes by their key"() {
        expect:
        role.removedByOwnName() == !(role in [
            ObjectRole.MAIN_BOX,
            ObjectRole.JUDGE,
            ObjectRole.VERIFICATION
        ])

        where:
        role << ObjectRole.values()
    }

    def "baseTaskKey strips a -j or -v suffix, and is identity otherwise"() {
        expect:
        ObjectRoleClassifier.baseTaskKey('k1-j') == 'k1'
        ObjectRoleClassifier.baseTaskKey('k1-v') == 'k1'
        ObjectRoleClassifier.baseTaskKey('k1') == 'k1'
    }
}
