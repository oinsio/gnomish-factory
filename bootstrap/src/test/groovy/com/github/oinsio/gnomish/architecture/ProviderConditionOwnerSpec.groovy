package com.github.oinsio.gnomish.architecture

import static com.github.oinsio.gnomish.architecture.OwnerCalls.notA
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses

import com.github.oinsio.gnomish.architecture.seeded.ConditionOperationSeed
import com.tngtech.archunit.base.DescribedPredicate
import com.tngtech.archunit.core.domain.AccessTarget
import com.tngtech.archunit.core.domain.JavaAccess
import com.tngtech.archunit.core.domain.JavaClass
import com.tngtech.archunit.core.domain.JavaClasses
import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.core.importer.Location
import spock.lang.Shared
import spock.lang.Specification

/**
 * Design D5, D6, D10 of add-subscription-limit-gate, the single-owner row "The folded view of
 * conditions" (task 8.2): the tracker port returns raw condition tasks only, and its condition
 * operations — {@code listConditions}, {@code recordCondition}, {@code closeCondition}, {@code
 * callHumanOnCondition}, {@code markHeld} — are reached only from the owner's files, the package
 * {@code app.condition} of {@code ProviderConditions}. A reader that listed the conditions itself
 * would fold or judge them by a rule of its own; a writer outside the package would record, close or
 * mark beside the owner's fold.
 *
 * <p>The only other classes that reach an operation are implementations of the port that hand the
 * call on from the same operation: the decorators {@link #FORWARDERS} lists. An adapter implements
 * the port and reaches its own collaborators, never the port, so none is listed; a new decorator
 * fails here until it is.
 *
 * <p>Accesses are judged by the target's type in the bytecode, every shape — a call and a method
 * reference ({@code delegate::listConditions}) alike — so another type's {@code markHeld} is not a
 * hit, and a reference does not step around the rule. The scan is asserted to reach the owner, the
 * port and every forwarder, and the owner's read to list the conditions, so a moved class fails
 * rather than leaving the rule vacuous. A detector feature shows the rule red on a seeded class.
 *
 * <p>FR6, NFR-R2 of add-subscription-limit-gate.
 */
class ProviderConditionOwnerSpec extends Specification {

    private static final String PORT = 'com.github.oinsio.gnomish.app.port.tracker.ConditionTracker'
    private static final String OWNER_PACKAGE = 'com.github.oinsio.gnomish.app.condition'
    private static final String OWNER = OWNER_PACKAGE + '.ProviderConditions'

    /** The port's operations the gate reserves to the owner. */
    private static final Set<String> OPERATIONS = [
        'listConditions',
        'recordCondition',
        'closeCondition',
        'callHumanOnCondition',
        'markHeld'
    ] as Set

    /** The port's decorators, each handing every operation on to the tracker it wraps, with its reason. */
    private static final Map<String, String> FORWARDERS = [
        'com.github.oinsio.gnomish.app.port.tracker.TrackerHealthTracker':
        'the health decorator records each call\'s success or failure and hands it on',
        'com.github.oinsio.gnomish.app.CommentBudgetTracker':
        'the comment budget fits the note and the condition text, and hands the call on',
        'com.github.oinsio.gnomish.app.lease.EpochRecordingTracker':
        'the claim-epoch decorator hands every call it does not stamp on unchanged',
    ]

    @Shared
    JavaClasses productionClasses = new ClassFileImporter()
    .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
    .withImportOption({ Location location ->
        !location.contains('/test-fixtures/')
    } as ImportOption)
    .importPackages('com.github.oinsio.gnomish')

    def "D10: the gate's targets exist, and the owner's read lists the conditions"() {
        expect:
        ([PORT, OWNER] + FORWARDERS.keySet()).every {
            productionClasses.contain(it)
        }

        and: 'the owner reaches the listing from its read'
        reachingOrigins(productionClasses.get(OWNER)) == ['read'] as Set
    }

    def "D10: the port's condition operations are reached only from the owner's package and the listed forwarders"() {
        expect:
        ownerRule().check(productionClasses)

        and: 'no implementation outside the list hands an operation on'
        productionClasses.findAll { JavaClass c ->
            c.isAssignableTo(PORT) && c.accessesFromSelf.any {
                conditionOperation().test(it)
            }
        }*.name as Set == FORWARDERS.keySet()

        and: 'each forwarder hands every operation on, and from that operation only'
        FORWARDERS.keySet().every {
            reachingOrigins(productionClasses.get(it)) == OPERATIONS
        }
    }

    // FR10, D18 of add-subscription-limit-gate (the single-owner row "The round port: gate and closer"):
    // nothing but the closer the round port tells closes a condition — not the recorder, the feed or
    // the gate's own read — so a condition ends only on a round's proof or by a human in the tracker.
    def "D18: closeCondition is reached only from the closer, besides the forwarders"() {
        expect:
        productionClasses.findAll { JavaClass c ->
            !(c.name in FORWARDERS.keySet()) && c.accessesFromSelf.any {
                conditionOperation().test(it) && it.target.name == 'closeCondition'
            }
        }*.name as Set == [
            OWNER_PACKAGE + '.ProviderConditionCloser'
        ] as Set
    }

    def "D10: the rule goes red on a class that calls or references a condition operation outside the owner"() {
        given:
        def seeded = new ClassFileImporter().importClasses(ConditionOperationSeed)

        when:
        ownerRule().check(seeded)

        then:
        def failure = thrown(AssertionError)
        failure.message.contains('closeCondition')
        failure.message.contains('listConditions')
    }

    // FR14 of add-subscription-limit-gate: `run` has no tracker, so it has no slot wiring, and the
    // recorder — the one writer of a condition (the rule above) — is built by the slot wiring of the
    // two tracker-driven commands alone.
    // Scenario: lifecycle/provider-conditions / A run without a tracker records nothing
    def "FR14: the recorder is built only by the slot wiring that take and serve build, so run records nothing"() {
        expect:
        constructedBy('com.github.oinsio.gnomish.app.condition.ProviderHoldRecorder') ==
                [
                    'com.github.oinsio.gnomish.app.SlotWiringFactory'
                ] as Set

        and: 'the slot wiring factory is built only for the tracker-driven commands'
        constructedBy('com.github.oinsio.gnomish.app.SlotWiringFactory') ==
                [
                    'com.github.oinsio.gnomish.app.TrackerCommandConfiguration'
                ] as Set
    }

    private Set<String> constructedBy(String className) {
        productionClasses.get(className).constructorCallsToSelf.collect {
            it.originOwner.name
        } as Set
    }

    private static def ownerRule() {
        noClasses().that().resideOutsideOfPackage(OWNER_PACKAGE).and(notA(PORT))
                .should().accessTargetWhere(conditionOperation())
    }

    /**
     * The operations each class reaches a condition operation from, a lambda's body counted as the
     * method that declares it ({@code lambda$recordCondition$3} is {@code recordCondition}).
     */
    private static Set<String> reachingOrigins(JavaClass javaClass) {
        javaClass.accessesFromSelf.findAll {
            conditionOperation().test(it)
        }.collect {
            it.origin.name.replaceFirst(/^lambda\$/, '').replaceFirst(/\$\d+$/, '')
        } as Set
    }

    /** An access of one of the reserved operations on the port, by any shape. */
    private static DescribedPredicate<JavaAccess<? extends AccessTarget>> conditionOperation() {
        new DescribedPredicate<JavaAccess<? extends AccessTarget>>('an access of a condition operation of the tracker port') {
                    @Override
                    boolean test(JavaAccess<? extends AccessTarget> access) {
                        access.target.owner.isAssignableTo(PORT) && access.target.name in OPERATIONS
                    }
                }
    }
}
