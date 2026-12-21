package com.github.oinsio.gnomish.app.branch

import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.engine.RunState
import spock.lang.Specification

/**
 * FR15, UX2 of harden-task-branch-contract: the one renderer of "what was found on the branch" is
 * total over the closed shape set, and says which shapes explain themselves.
 *
 * <p>Written as fix-claim-epoch-fence removed the epoch-comparison shape (FR1): the ordinary
 * shapes' arm had been reached only through that shape's quarantine, so nothing held the renderer
 * to being total once it was gone.
 */
class BranchShapeDiagnosisSpec extends Specification {

    private static final List<BranchShape> EVERY_SHAPE = [
        new BranchShape.Bare(),
        new BranchShape.Run(new RunState.Created()),
        new BranchShape.Run(new RunState.InProgress()),
        new BranchShape.Run(new RunState.AwaitingApproval()),
        new BranchShape.Run(new RunState.Parked()),
        new BranchShape.Run(new RunState.Answered()),
        new BranchShape.Run(new RunState.CompletedUncleaned()),
        new BranchShape.Delivered(),
        new BranchShape.Corrupt('task.json: truncated'),
        new BranchShape.Unknown('state.json without task.json'),
        new BranchShape.UnsupportedVersion('state.json', 7, 1),
        new BranchShape.Unregistered('refs/gnomish-factory/PROJ-1', 'b' * 40),
        new BranchShape.ForeignRange('a' * 40, 'b' * 40)
    ]

    // FR2: the list above is the sealed set, so a new shape cannot slip past the totality feature.
    def "the shape list covers the sealed set exactly"() {
        expect:
        EVERY_SHAPE.collect {
            it.getClass()
        } as Set == BranchShape.permittedSubclasses as Set
    }

    // FR2: every shape of the closed set renders a phrase, none of them blank.
    def "every shape of the closed set renders a phrase"() {
        expect:
        !BranchShapeDiagnosis.phrase(shape).isBlank()

        where:
        shape << EVERY_SHAPE
    }

    // FR15: a shape whose owner converges it needs no explanation — its name IS the diagnosis, and
    // reaching the renderer with one at all is a routing defect rather than a branch state.
    def "a shape with a recovery owner renders as its own name"() {
        expect:
        BranchShapeDiagnosis.phrase(shape) == shape.label()

        where:
        shape << [
            new BranchShape.Run(new RunState.Created()),
            new BranchShape.Run(new RunState.InProgress()),
            new BranchShape.Run(new RunState.AwaitingApproval()),
            new BranchShape.Run(new RunState.Parked()),
            new BranchShape.Run(new RunState.Answered()),
            new BranchShape.Run(new RunState.CompletedUncleaned()),
            new BranchShape.Delivered()
        ]
    }

    // UX2: only the five quarantining shapes and Bare carry a diagnosis beside their name —
    // Unregistered by its disposition alone (design D13 of fix-terminal-receipt-convergence).
    def "only the quarantining shapes and Bare carry a diagnosis"() {
        expect:
        (BranchShapeDiagnosis.diagnosisFor(shape) != null) == explains

        where:
        shape || explains
        new BranchShape.Corrupt('task.json: truncated') || true
        new BranchShape.Unknown('state without task') || true
        new BranchShape.UnsupportedVersion('state.json', 7, 1) || true
        new BranchShape.Unregistered('refs/gnomish-factory/PROJ-1', 'b' * 40) || true
        new BranchShape.ForeignRange('a' * 40, 'b' * 40) || true
        new BranchShape.Bare() || true
        new BranchShape.Run(new RunState.Created()) || false
        new BranchShape.Run(new RunState.InProgress()) || false
        new BranchShape.Run(new RunState.AwaitingApproval()) || false
        new BranchShape.Run(new RunState.Parked()) || false
        new BranchShape.Run(new RunState.Answered()) || false
        new BranchShape.Run(new RunState.CompletedUncleaned()) || false
        new BranchShape.Delivered() || false
    }

    // FR10, UX3 of fix-terminal-receipt-convergence (design D13): a branch read without its
    // register is named as what it is — a missing register and the command that fetches it — never
    // as an unrecognized combination.
    def "an Unregistered branch's diagnosis names the register, the tip and the command that fetches it"() {
        when:
        def diagnosis = BranchShapeDiagnosis.diagnosisFor(new BranchShape.Unregistered('refs/gnomish-factory/PROJ-1', 'b' * 40))

        then:
        diagnosis.startsWith('fetched without its factory register')
        diagnosis.contains('refs/gnomish-factory/PROJ-1')
        diagnosis.contains('b' * 40)
        diagnosis.contains('`gnomish status <task>` fetches it')
        !diagnosis.contains('unrecognized')
    }

    // FR23 of harden-verification-integrity (design D28 rule 2): a foreign range is named by the
    //     register and the tip, with the command that admits it, the way Unregistered names the
    //     command that fetches its register.
    def "FR23: a ForeignRange's diagnosis names the register, the tip and gnomish admit"() {
        when:
        def diagnosis = BranchShapeDiagnosis.diagnosisFor(new BranchShape.ForeignRange('a' * 40, 'b' * 40))

        then:
        diagnosis.startsWith('a foreign range')
        diagnosis.contains('a' * 40)
        diagnosis.contains('b' * 40)
        diagnosis.contains('`gnomish admit <task>`')
        !diagnosis.contains('unrecognized')
    }
}
