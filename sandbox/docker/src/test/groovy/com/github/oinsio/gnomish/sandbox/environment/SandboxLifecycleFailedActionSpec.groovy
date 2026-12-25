package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.app.sandboxlifecycle.SkippedVerdictSource
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepVerdictCategory

/**
 * NFR-R1 of add-serve-sandbox-lifecycle: a destructive action that docker rejected leaves the
 * object exactly where it was — reporting it as stopped or disposed would make the verdict and
 * the ledger lie to the operator. Every action path reports the failure as skipped-no-verdict,
 * carrying the reason it was attempting.
 *
 * <p>FR4, NFR-R1 of add-serve-sandbox-lifecycle.
 */
class SandboxLifecycleFailedActionSpec extends SandboxLifecycleDecisionSpecBase {

    def setup() {
        // Every docker action fails, and the object is still there when the existence probe asks.
        docker.onRun = { List<String> args ->
            existenceProbe(args)
            ? present(args)
            : DockerResult.of(1, '', 'Error response from daemon: nope')
        }
    }

    // Scenario: sandbox/sandbox-lifecycle / A refused removal is not reported as a removal
    def "a failed stop of an unowned running main box is reported as skipped, never as stopped"() {
        when:
        decision.decideContainer(
                obj('gnomish-box-x'), cls('x', ObjectRole.MAIN_BOX, OwnershipMode.TRACKED), running(), UNOWNED, NOW,
                THRESHOLDS, NO_BOXES)

        then:
        verdicts[0].category() == SweepVerdictCategory.SKIPPED_NO_VERDICT
        verdicts[0].skipSource() == SkippedVerdictSource.RUNTIME
        verdicts[0].reason() == 'stop failed: unowned running main-box'
    }

    // Scenario: sandbox/sandbox-lifecycle / A refused removal is not reported as a removal
    def "a failed removal of an unowned guard is reported as skipped, never as disposed"() {
        when:
        decision.decideContainer(
                obj('gnomish-guard-x'), cls('x', ObjectRole.GUARD, OwnershipMode.TRACKED), running(), UNOWNED, NOW,
                THRESHOLDS, NO_BOXES)

        then:
        verdicts[0].category() == SweepVerdictCategory.SKIPPED_NO_VERDICT
        verdicts[0].skipSource() == SkippedVerdictSource.RUNTIME
        verdicts[0].reason() == 'dispose failed: unowned guard'
    }

    // FR21, D22 of model-task-run-aggregate: the sweep takes the answer of every box of the key from
    // the one owner of "is the box gone"; a box that left an object is the verdict of a refused removal
    // Scenario: sandbox/sandbox-lifecycle / A refused removal is not reported as a removal
    def "a key disposal whose box left an object is reported as skipped, never as disposed"() {
        given:
        disposal.disposeEach('x') >> [
            Disposal.GONE,
            new Disposal.Left(['gnomish-vol-x-k1'])
        ]

        when:
        decision.decideRemnant(
                volume('gnomish-vol-x'), cls('x', ObjectRole.MAIN_BOX, OwnershipMode.TRACKED), OLD, UNOWNED, NOW,
                THRESHOLDS)

        then:
        verdicts[0].category() == SweepVerdictCategory.SKIPPED_NO_VERDICT
        verdicts[0].skipSource() == SkippedVerdictSource.RUNTIME
        verdicts[0].reason() == 'dispose failed: unowned remnant, past reap threshold'
    }

    // D22: a key of which no box was found was not disposed by this pass: the listing that should
    // have found the object did not, which a runtime that cannot answer also produces
    // Scenario: sandbox/sandbox-lifecycle / A sweep that finds no box of a key reports no disposal
    def "a key disposal that found no box of the key is reported as skipped, never as disposed"() {
        given:
        disposal.disposeEach('x') >> []

        when:
        decision.decideRemnant(
                volume('gnomish-vol-x'), cls('x', ObjectRole.MAIN_BOX, OwnershipMode.TRACKED), OLD, UNOWNED, NOW,
                THRESHOLDS)

        then:
        verdicts[0].category() == SweepVerdictCategory.SKIPPED_NO_VERDICT
        verdicts[0].skipSource() == SkippedVerdictSource.RUNTIME
        verdicts[0].reason() == 'dispose failed: unowned remnant, past reap threshold'
        verdicts.size() == 1
    }

    // The verdict follows the answer, not the runtime's exit codes: every step of the disposal was
    // refused here, and the box is reported disposed because the runtime no longer lists it (D22).
    // Scenario: sandbox/sandbox-lifecycle / Disposal of an already-gone environment is a no-op
    def "a key disposal whose every box answers gone is reported as a disposal, though the runtime refused its steps"() {
        given:
        disposal.disposeEach('x') >> [Disposal.GONE]

        when:
        decision.decideRemnant(
                volume('gnomish-vol-x'), cls('x', ObjectRole.MAIN_BOX, OwnershipMode.TRACKED), OLD, UNOWNED, NOW,
                THRESHOLDS)

        then:
        verdicts[0].category() == SweepVerdictCategory.DISPOSED_AGED
    }

    def "a failed removal of an aged unrecognized object is reported as skipped"() {
        when:
        decision.decideRemnant(
                network('mystery-net'), cls('x', ObjectRole.UNRECOGNIZED, OwnershipMode.TRACKED), OLD, UNOWNED, NOW,
                THRESHOLDS)

        then:
        verdicts[0].category() == SweepVerdictCategory.SKIPPED_NO_VERDICT
        verdicts[0].skipSource() == SkippedVerdictSource.RUNTIME
        verdicts[0].reason() == 'dispose failed: unowned remnant, past reap threshold'
    }
}
