package com.github.oinsio.gnomish.architecture

import com.tngtech.archunit.core.domain.JavaClasses
import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.core.importer.Location
import spock.lang.Shared
import spock.lang.Specification

/**
 * Design D7, D11 of add-subscription-limit-gate, the single-owner row "The feed's hold question"
 * (task 9.1): the feed asks one question before a claim — a daemon condition is open, or a provider
 * condition covering every model is in force — and that question has one owner, {@code
 * FeedHold.holds}. A second read of {@code DaemonConditions.anyOpen} anywhere else would be a hold
 * that ignores the provider conditions: the old way, the feed's direct read, is what this gate keeps
 * from coming back.
 *
 * <p>Accesses are judged in the production bytecode, so a call and a method reference
 * ({@code conditions::anyOpen}) alike are hits. The owner is asserted reached — the gate's targets
 * exist, the owner's method is the one access, and both {@code FeedCycle} methods ask the owner — so
 * a moved class fails rather than leaving the rule vacuous.
 *
 * <p>The cycle's one listing of the provider conditions (NFR-P1) is kept the same way: within the feed,
 * {@code ProviderConditions.read} is reached from {@code FeedHold.conditions} only, and both the hold
 * question and the poll's selection, which skips a held task (FR9, task 9.2), read that memo.
 *
 * <p>FR7, FR9, NFR-P1 of add-subscription-limit-gate.
 */
class FeedHoldOwnerSpec extends Specification {

    private static final String SERVE = 'com.github.oinsio.gnomish.app.serve.'
    private static final String CONDITIONS = SERVE + 'DaemonConditions'
    private static final String OWNER = SERVE + 'FeedHold'
    private static final String CYCLE = SERVE + 'FeedCycle'
    private static final String PROVIDER_CONDITIONS = 'com.github.oinsio.gnomish.app.condition.ProviderConditions'

    @Shared
    JavaClasses productionClasses = new ClassFileImporter()
    .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
    .withImportOption({ Location location ->
        !location.contains('/test-fixtures/')
    } as ImportOption)
    .importPackages('com.github.oinsio.gnomish')

    def "D7: the gate's targets exist"() {
        expect:
        [CONDITIONS, OWNER, CYCLE].every {
            productionClasses.contain(it)
        }
    }

    def "D7: DaemonConditions.anyOpen is reached from FeedHold.holds only"() {
        expect:
        accessesOf(CONDITIONS, 'anyOpen') == [OWNER + '.holds'] as Set
    }

    def "D7: FeedCycle.held and FeedCycle.claimOrAbandon both ask the one hold question"() {
        expect:
        accessesOf(OWNER, 'holds') == [
            CYCLE + '.held',
            CYCLE + '.claimOrAbandon'
        ] as Set
    }

    def "NFR-P1, FR9: the cycle's conditions are listed by FeedHold.conditions only, and the hold and the poll read that one view"() {
        expect: 'in the feed, the provider conditions are read from the cycle memo only'
        accessesOf(PROVIDER_CONDITIONS, 'read').findAll {
            it.startsWith(SERVE)
        } as Set == [OWNER + '.conditions'] as Set

        and: 'the hold question and the selection\'s poll both take the cycle\'s view'
        accessesOf(OWNER, 'conditions') == [
            OWNER + '.holds',
            CYCLE + '.poll'
        ] as Set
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
