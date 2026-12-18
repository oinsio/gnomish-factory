package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.agent.AnswerFileReading
import com.github.oinsio.gnomish.app.port.agent.RoundClose
import com.github.oinsio.gnomish.app.port.git.PendingVerification
import com.github.oinsio.gnomish.app.port.run.SandboxRunSupport
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RoundToken
import spock.lang.Specification

/**
 * FR18 of make-checkpoint-gate-durable (design D6): the one container resume preparation both
 * {@code run --resume} and {@code take} call before their own drive — the pending-snapshot check,
 * then discard or reattach, then salvage only when no snapshot is pending (FR6, FR21 of
 * add-sandbox-core). Driven over the {@link SandboxRunSupport} port only; no container is started.
 */
class ContainerResumePreparationSpec extends Specification {

    SandboxRunSupport support = Mock(SandboxRunSupport)

    static PendingVerification snapshot() {
        new PendingVerification('sha-1', 'build', 0, RoundToken.of('0a1b2c'), RoundClose.VERIFIABLE, new AnswerFileReading.Absent(), 'sha-1', ['sha-1'])
    }

    // FR18, FR6, D20 of harden-verification-integrity: the ordinary interrupted visit — the snapshot
    // check first, then the kept boxes' leftovers are salvaged through a helper with no live box;
    // no box is asked for — the round that opens gets one, at a tip that already carries the salvage
    // (design D11).
    def "checks for a pending snapshot and salvages the kept boxes, asking for no box"() {
        when:
        def pending = ContainerResumePreparation.prepare(support, false, new Position.AtStage('build'), 'PROJ-1')

        then:
        1 * support.pendingVerification() >> Optional.empty()

        then:
        1 * support.salvageLeftovers('PROJ-1')
        0 * support.firstBox(_)
        0 * support.disposeExistingEnvironment()
        0 * support.releaseLeftovers()
        pending == null
    }

    // FR18, FR21, D20: a snapshot commit unrecorded in state.json is an interrupted verification —
    // salvage never commits over a finished round: the kept boxes are released unsalvaged, no round
    // box is asked for (the checks run in a verification box, design D11), and the pending
    // verification is handed back for the drive.
    def "releases the kept boxes unsalvaged while a snapshot is pending, returning it to the drive"() {
        given:
        def recorded = snapshot()

        when:
        def pending = ContainerResumePreparation.prepare(support, false, new Position.AtStage('build'), 'PROJ-1')

        then:
        1 * support.pendingVerification() >> Optional.of(recorded)

        then:
        1 * support.releaseLeftovers() >> []
        0 * support.firstBox(_)
        0 * support.salvageLeftovers(_)
        0 * support.disposeExistingEnvironment()
        pending == recorded
    }

    // FR18, FR6: --discard-work disposes whatever survives instead — no reattach, no salvage — and
    // the snapshot check still runs first.
    // Scenario: git/git-task-persistence / Deliberate discard
    def "under --discard-work disposes the existing environment, reattaching and salvaging nothing"() {
        when:
        def pending = ContainerResumePreparation.prepare(support, true, new Position.AtStage('build'), 'PROJ-1')

        then:
        1 * support.pendingVerification() >> Optional.empty()

        then:
        1 * support.disposeExistingEnvironment()
        0 * support.firstBox(_)
        0 * support.salvageLeftovers(_)
        0 * support.releaseLeftovers()
        pending == null
    }

    // FR16 of fix-egress-denial-channel, design D16: under --discard-work over an interrupted
    //     verification the boxes are released through the one no-salvage owner, so their guards'
    //     denials go to the resumed round and no commit lands on the snapshot; the verification is
    //     still handed to the drive, carrying the denials the release handed over. Red
    //     with the flag disposing through disposeExistingEnvironment.
    def "under --discard-work over a registered snapshot releases the kept boxes, returning it to the drive"() {
        given:
        def recorded = snapshot()
        def denial = Denial.unidentified(new Finding('egress denied: paste.example.com:443', null, null))

        when:
        def pending = ContainerResumePreparation.prepare(support, true, new Position.AtStage('build'), 'PROJ-1')

        then:
        1 * support.pendingVerification() >> Optional.of(recorded)

        then:
        1 * support.releaseLeftovers() >> [denial]
        0 * support.disposeExistingEnvironment()
        0 * support.firstBox(_)
        0 * support.salvageLeftovers(_)
        pending == recorded.withDenials([denial])
    }

    // FR1 of make-checkpoint-gate-durable: at a gate the kept boxes of the manual stage that passed
    // are settled — the stage whose round the gate's commit recorded — and no box is asked for.
    def "at a gate salvages the kept boxes of the stage that passed, asking for no box"() {
        when:
        ContainerResumePreparation.prepare(support, false, new Position.AwaitingApproval('review'), 'PROJ-1')

        then:
        1 * support.pendingVerification() >> Optional.empty()
        0 * support.firstBox(_)
        1 * support.salvageLeftovers('PROJ-1')
    }

    // FR18: past the pipeline's end there is no stage, so nothing is reattached and nothing
    //     salvaged: no round is left whose work a salvage would join. FR17 of
    //     model-task-run-aggregate (design D20, amended): the kept box still goes, its guard read and
    //     its unreported denials recorded — `run`'s completion disposes only a box the run created,
    //     and an approval of the last gate created none.
    def "at the pipeline end disposes the kept boxes with no salvage, reattaching nothing"() {
        when:
        def pending = ContainerResumePreparation.prepare(support, false, new Position.PipelineEnd(), 'PROJ-1')

        then:
        1 * support.pendingVerification() >> Optional.empty()
        1 * support.disposeExistingEnvironment()
        0 * support.firstBox(_)
        0 * support.salvageLeftovers(_)
        0 * support.releaseLeftovers()
        pending == null
    }

    // FR19 of migrate-verify-to-executor-contract: past the pipeline's end nothing is reattached or
    // settled, and the register's interrupted verification is still handed to the drive.
    def "at the pipeline end hands a registered snapshot to the drive, salvaging nothing"() {
        given:
        def recorded = snapshot()

        when:
        def pending = ContainerResumePreparation.prepare(support, false, new Position.PipelineEnd(), 'PROJ-1')

        then:
        1 * support.pendingVerification() >> Optional.of(recorded)
        0 * support.firstBox(_)
        0 * support.salvageLeftovers(_)
        0 * support.releaseLeftovers()
        0 * support.disposeExistingEnvironment()
        pending.is(recorded)
    }
}
