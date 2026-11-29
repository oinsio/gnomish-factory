package com.github.oinsio.gnomish.sandbox.environment

import java.util.SplittableRandom
import spock.lang.Specification

/**
 * FR9, design D12 of harden-verification-integrity: a box's objects are named from a {@link
 * BoxName} — task key, role, a suffix minted once at creation — and from nothing a caller could
 * compute from the task. Pins the value, the four name functions over it, the cell an environment
 * mints it into, and the production suffix source.
 */
class BoxNameSpec extends Specification {

    def "FR9: the four objects of a box are named by their kind's prefix, the environment key and the suffix"() {
        given:
        def name = new BoxName('k1', role, 'a1b2')

        expect:
        FactoryDockerLabels.containerName(name) == 'gnomish-box-' + stem
        FactoryDockerLabels.guardName(name) == 'gnomish-guard-' + stem
        FactoryDockerLabels.volumeName(name) == 'gnomish-vol-' + stem
        FactoryDockerLabels.networkName(name) == 'gnomish-net-' + stem
        name.environmentKey() == key

        where:
        role || key | stem
        ObjectRole.MAIN_BOX || 'k1' | 'k1-a1b2'
        ObjectRole.JUDGE || 'k1-j' | 'k1-j-a1b2'
        ObjectRole.VERIFICATION || 'k1-v' | 'k1-v-a1b2'
    }

    def "FR9: the environment key is the value the sweep's classifier reads the role back from"() {
        given:
        def name = new BoxName('k1', role, 's1')

        expect:
        ObjectRoleClassifier.classify(ObjectKind.CONTAINER, FactoryDockerLabels.containerName(name), name.environmentKey()) == role
        ObjectRoleClassifier.baseTaskKey(name.environmentKey()) == 'k1'

        where:
        role << [
            ObjectRole.MAIN_BOX,
            ObjectRole.JUDGE,
            ObjectRole.VERIFICATION
        ]
    }

    def "FR9: a role no box has is refused, by the name and by its cell"() {
        when:
        new BoxName('k1', role, 's1')

        then:
        thrown(IllegalArgumentException)

        when:
        new BoxNameCell('k1', role)

        then:
        thrown(IllegalArgumentException)

        where:
        role << [
            ObjectRole.GUARD,
            ObjectRole.SEED_HELPER,
            ObjectRole.UNRECOGNIZED
        ]
    }

    def "FR9: a blank task key or a suffix outside the name grammar is refused"() {
        when:
        new BoxName(taskKey, ObjectRole.MAIN_BOX, suffix)

        then:
        thrown(IllegalArgumentException)

        where:
        taskKey | suffix
        ' ' | 's1'
        'k1' | ''
        'k1' | 'S1'
        'k1' | 'a-b'
        'k1' | 'a' * 17
    }

    def "FR9: a suffix of sixteen letters and digits is a name"() {
        expect:
        new BoxName('k1', ObjectRole.MAIN_BOX, 'a' * 16).suffix() == 'a' * 16
    }

    def "FR9: the cell holds no name before its box is minted, and the minted one after"() {
        given:
        def cell = new BoxNameCell('k1', ObjectRole.JUDGE)

        expect:
        cell.environmentKey() == 'k1-j'
        cell.taskKey() == 'k1'
        cell.role() == ObjectRole.JUDGE
        cell.named().isEmpty()

        when:
        cell.name()

        then:
        def refused = thrown(IllegalStateException)
        refused.message.contains('k1-j')

        when:
        def minted = cell.mint(new SequentialBoxSuffixes())

        then:
        minted == new BoxName('k1', ObjectRole.JUDGE, 's1')
        cell.name() == minted
        cell.named() == Optional.of(minted)
    }

    def "FR9: each mint draws a suffix of its own"() {
        given:
        def suffixes = new SequentialBoxSuffixes()
        def cell = new BoxNameCell('k1', ObjectRole.MAIN_BOX)

        expect:
        cell.mint(suffixes) != cell.mint(suffixes)
    }

    def "FR9: the reattach bridge adopts a surviving box of the cell's own task and role only"() {
        given:
        def cell = new BoxNameCell('k1', ObjectRole.MAIN_BOX)

        when:
        cell.adopt(new BoxName('k1', ObjectRole.MAIN_BOX, 'k0'))

        then:
        cell.name().suffix() == 'k0'

        when:
        cell.adopt(foreign)

        then:
        thrown(IllegalArgumentException)
        cell.name().suffix() == 'k0'

        where:
        foreign << [
            new BoxName('k2', ObjectRole.MAIN_BOX, 'k0'),
            new BoxName('k1', ObjectRole.JUDGE, 'k0')
        ]
    }

    def "FR9: the production suffix is twelve lower-case hex digits, drawn anew each time"() {
        given:
        def suffixes = new RandomBoxSuffixes(new SplittableRandom(42))

        when:
        def drawn = (1..50).collect { suffixes.next() }

        then:
        drawn.every { it ==~ /[0-9a-f]{12}/ }
        drawn.toSet().size() == 50
        drawn.every {
            new BoxName('k1', ObjectRole.MAIN_BOX, it).suffix() == it
        }
    }

    def "FR9: the production suffix keeps the low digits of the drawn value"() {
        given: 'a generator whose one value has distinct high and low halves'
        def suffixes = new RandomBoxSuffixes(new java.util.random.RandomGenerator() {
                    long nextLong() {
                        0x0123456789abcdefL
                    }
                })

        expect:
        suffixes.next() == '456789abcdef'
    }
}
