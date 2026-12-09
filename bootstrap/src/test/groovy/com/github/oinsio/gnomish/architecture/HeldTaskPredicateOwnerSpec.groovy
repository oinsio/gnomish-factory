package com.github.oinsio.gnomish.architecture

import com.tngtech.archunit.core.domain.JavaClasses
import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.core.importer.Location
import spock.lang.Shared
import spock.lang.Specification

/**
 * Design D7, D20 of add-subscription-limit-gate, the single-owner row "The skip of a held task"
 * (task 9.2): the held-task predicate is written once, in {@code HeldTaskPolicy}, and the claim filter
 * ({@code FeedPolicy.selectClaimCandidates}, which {@code serve}'s {@code FeedSelection} and bare
 * {@code take}'s {@code BareTakeClaimWalk} reach) and the board's {@code EligibilityPolicy} both ask
 * it. A second reader of the held fact ({@code ReadyTask.heldBy}) would be a second rule for which
 * task a condition holds — the drift between the feed and the board this gate keeps out.
 *
 * <p>Accesses are judged in the production bytecode, a call and a method reference alike; the
 * targets are asserted to exist and the consumers to reach the owner, so a moved class fails rather
 * than leaving the rule vacuous.
 *
 * <p>FR9, NFR-S1 of add-subscription-limit-gate.
 */
class HeldTaskPredicateOwnerSpec extends Specification {

    private static final String READY_TASK = 'com.github.oinsio.gnomish.app.port.tracker.ReadyTask'
    private static final String OWNER = 'com.github.oinsio.gnomish.app.take.HeldTaskPolicy'
    private static final String FEED_POLICY = 'com.github.oinsio.gnomish.app.take.FeedPolicy'
    private static final String BOARD_POLICY = 'com.github.oinsio.gnomish.board.EligibilityPolicy'

    @Shared
    JavaClasses productionClasses = new ClassFileImporter()
    .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
    .withImportOption({ Location location ->
        !location.contains('/test-fixtures/')
    } as ImportOption)
    .importPackages('com.github.oinsio.gnomish')

    def "D7: the gate's targets exist"() {
        expect:
        [
            READY_TASK,
            OWNER,
            FEED_POLICY,
            BOARD_POLICY
        ].every {
            productionClasses.contain(it)
        }
    }

    def "D7: the held fact is read by the held-task predicate only"() {
        expect:
        accessesOf(READY_TASK, 'heldBy').findAll {
            !it.startsWith(READY_TASK + '.')
        } as Set == [
            OWNER + '.holdingCondition',
            OWNER + '.givenBack'
        ] as Set
    }

    def "D7: the claim filter and the board both ask the one predicate"() {
        expect: 'the feed skips through the owner, and ranks returned work by it in the same selection (D21)'
        accessesOf(OWNER, 'filterUnheld').contains(FEED_POLICY + '.selectClaimCandidates')
        accessesOf(OWNER, 'givenBack').contains(FEED_POLICY + '.selectClaimCandidates')

        and: 'the board names the holding condition through the owner, and ranks returned work by it'
        accessesOf(OWNER, 'holdingCondition').contains(BOARD_POLICY + '.resolve')
        accessesOf(OWNER, 'givenBack').contains(BOARD_POLICY + '.resolve')
    }

    /**
     * Every production method that reaches {@code owner.method}, a lambda's body counted as the
     * method that declares it, named {@code class.method}.
     */
    private Set<String> accessesOf(String owner, String method) {
        productionClasses.collectMany { javaClass ->
            javaClass.accessesFromSelf.findAll {
                it.target.owner.name == owner && it.target.name == method
            }.collect {
                it.originOwner.name + '.' + it.origin.name.replaceFirst(/^lambda\$/, '').replaceFirst(/\$\d+$/, '')
            }
        } as Set
    }
}
