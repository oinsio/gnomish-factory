package com.github.oinsio.gnomish.domain.branch

import com.github.oinsio.gnomish.domain.engine.RunState
import spock.lang.Specification

/**
 * FR13, NFR-S2 of tighten-spec-contract (design D13): the classifier reads the envelope at the
 * task's registered commit, and the tip contributes one fact — its relation to that commit. A tip
 * above the register is the registered commit's shape; a register that is not an ancestor of the
 * tip quarantines with a diagnosis, and a missing one under a tip that carries an envelope is
 * Unregistered (FR10 of fix-terminal-receipt-convergence, design D13); a tip above a register that
 * awaits a human is a ForeignRange (FR23 of harden-verification-integrity, design D28).
 */
class BranchShapeRegisterSpec extends Specification {

    private static final String REGISTER_ID = 'a' * 40
    private static final String TIP_ID = 'b' * 40
    private static final String REGISTER_NAME = 'refs/gnomish-factory/PROJ-1'

    def classifier = new BranchShapeClassifier()

    private static BranchTipFacts withRelation(BranchTipFacts facts, TipRelation relation) {
        new BranchTipFacts(facts.taskEnvelope(), facts.stateEnvelope(), facts.run(), facts.taskRecordsOutcome(), facts.registeredCleanup(), relation)
    }

    private static List<BranchTipFacts> atRegister() {
        BranchShapeClassifierPropertySpec.everyTip().findAll {
            it.tipRelation() instanceof TipRelation.AtRegister
        }
    }

    /** A run parked, aborted or at a gate: no factory writer moves its branch without the register (D19). */
    private static boolean awaitsHuman(BranchShape shape) {
        shape in [
            new BranchShape.Run(new RunState.Parked()),
            new BranchShape.Run(new RunState.Aborted()),
            new BranchShape.Run(new RunState.AwaitingApproval())
        ]
    }

    // FR13: the commits above the register are the open round's gnome range — never classified —
    //     while the registered commit awaits no human (FR23 of harden-verification-integrity).
    // Scenario: lifecycle/task-branch-contract / A tip above the register is an open gnome range
    def "FR13: a tip above a register that awaits no human classifies exactly as the registered commit does"() {
        given:
        def tips = atRegister().findAll {
            !awaitsHuman(classifier.classify(it))
        }

        expect:
        !tips.isEmpty()
        tips.every {
            classifier.classify(withRelation(it, new TipRelation.AboveRegister(REGISTER_ID, TIP_ID))) == classifier.classify(it)
        }
    }

    // FR23 of harden-verification-integrity (D28 rule 1): above a register that awaits a human no
    //     factory writer put the commits, so the range is foreign, named by both ids, and never the
    //     registered shape, never Unknown.
    // Scenario: lifecycle/task-branch-contract / Commits pushed onto a parked task's branch are a foreign range
    def "FR23: a tip above a Parked, Aborted or AwaitingApproval register is a ForeignRange naming the register and the tip"() {
        given:
        def tips = atRegister().findAll { awaitsHuman(classifier.classify(it)) }

        when:
        def shapes = tips.collect {
            classifier.classify(withRelation(it, new TipRelation.AboveRegister(REGISTER_ID, TIP_ID)))
        }

        then:
        tips.collect {
            classifier.classify(it)
        }.toSet() == [
            new BranchShape.Run(new RunState.Parked()),
            new BranchShape.Run(new RunState.Aborted()),
            new BranchShape.Run(new RunState.AwaitingApproval())
        ].toSet()
        shapes.every { it == new BranchShape.ForeignRange(REGISTER_ID, TIP_ID) }
    }

    // FR23 (D28 rule 1, corrected 2026-12-03): the first round after an answer runs on the decision
    //     commit, so gnome commits above an Answered register are an open round's range.
    // Scenario: lifecycle/task-branch-contract / A round open on an answered register is not a foreign range
    def "FR23: a tip above an Answered register stays Answered and is never a ForeignRange"() {
        given:
        def answered = atRegister().findAll {
            classifier.classify(it) == new BranchShape.Run(new RunState.Answered())
        }

        expect:
        !answered.isEmpty()
        answered.every {
            classifier.classify(withRelation(it, new TipRelation.AboveRegister(REGISTER_ID, TIP_ID))) ==
            new BranchShape.Run(new RunState.Answered())
        }
    }

    // D19: a register that is not an ancestor of the tip names both commits, whatever the
    // registered commit carries — a delivered register included.
    // Scenario: lifecycle/task-branch-contract / A register that is not an ancestor of the tip quarantines
    def "D19: a diverged register is Unknown naming the register and the tip, whatever the content"() {
        when:
        def shapes = atRegister().collect {
            classifier.classify(withRelation(it, new TipRelation.Diverged(REGISTER_ID, TIP_ID)))
        }

        then:
        shapes.every { it instanceof BranchShape.Unknown }
        shapes.every {
            def reason = (it as BranchShape.Unknown).reason()
            reason.contains(REGISTER_ID) && reason.contains(TIP_ID)
        }
    }

    // FR10 of fix-terminal-receipt-convergence (design D13): a branch with no register is a
    // STARTED-less branch (Bare) only while its tip carries no envelope; any other is Unregistered —
    // a state of the clone, named with the register and the tip, never Unknown and never guessed
    // from content the factory never registered.
    // Scenario: lifecycle/task-branch-contract / A tip without its register is Unregistered, not Unknown
    // Scenario: lifecycle/task-branch-contract / A missing register is a state of the clone, not of the branch
    def "FR10: a branch with no register and #tip is #expected"() {
        when:
        def shapes = atRegister().collect {
            classifier.classify(withRelation(it, new TipRelation.NoRegister(REGISTER_NAME, TIP_ID, carries)))
        }

        then:
        shapes.every { it == expected }

        where:
        tip | carries || expected
        'an envelope at its tip' | true || new BranchShape.Unregistered(REGISTER_NAME, TIP_ID)
        'no envelope at its tip' | false || new BranchShape.Bare()
    }

    // FR10 (D13): once the touchpoint fetch lands the register, the same branch classifies by the
    // registered commit's content exactly as any registered branch does — and a reading with the
    // register present, repeated, changes nothing.
    // Scenario: lifecycle/task-branch-contract / A fetched register reclassifies an Unregistered branch by its content
    def "FR10: the register landing turns every Unregistered tip into the shape its content names"() {
        given:
        def tips = atRegister()

        expect:
        !tips.isEmpty()
        tips.every {
            def before = classifier.classify(withRelation(it, new TipRelation.NoRegister(REGISTER_NAME, TIP_ID, true)))
            def after = classifier.classify(it)
            before instanceof BranchShape.Unregistered && !(after instanceof BranchShape.Unregistered) &&
                    after == classifier.classify(it)
        }
    }
}
