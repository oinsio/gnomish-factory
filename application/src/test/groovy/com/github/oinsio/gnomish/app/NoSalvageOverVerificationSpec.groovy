package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.agent.AnswerFileReading
import com.github.oinsio.gnomish.app.port.agent.RoundClose
import com.github.oinsio.gnomish.app.port.git.PendingVerification
import com.github.oinsio.gnomish.app.port.git.RevocationLeftovers
import com.github.oinsio.gnomish.app.port.git.SampleBoundaryViolation
import com.github.oinsio.gnomish.app.port.git.TaskSalvage
import com.github.oinsio.gnomish.app.port.git.TaskWorktreeGit
import com.github.oinsio.gnomish.app.port.git.WorktreeSalvager
import com.github.oinsio.gnomish.app.port.run.SandboxRunSupport
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.RoundToken
import java.nio.file.Path
import spock.lang.Specification

/**
 * FR19 of migrate-verify-to-executor-contract (design D22): the one owner of "no salvage over an
 * interrupted verification", over the two media's ports. A register naming a snapshot or a pending
 * commit is never salvaged over: the host discards, with or without {@code --discard-work}; the box
 * keeps its leftovers out of every commit. Any other register keeps today's salvage or discard.
 * The real-medium features are {@code HostInterruptedVerificationResumeSpec} and
 * {@code InterruptedVerificationRevocationSpec} in {@code :bootstrap}.
 */
class NoSalvageOverVerificationSpec extends Specification {

    static final Path WORKTREE = Path.of('/tmp/worktree')

    static final PendingVerification SNAPSHOT =
    new PendingVerification('snap', 'build', 0, RoundToken.of('0a1b2c'), RoundClose.VERIFIABLE, new AnswerFileReading.Absent(), 'pending', ['pending', 'snap'])

    static final PendingVerification PENDING_ROUND =
    new PendingVerification('psnap', 'build', 0, RoundToken.of('0a1b2c'), RoundClose.PENDING, new AnswerFileReading.Absent(), 'pending', ['pending', 'psnap'])

    WorktreeSalvager salvager = Mock()

    TaskWorktreeGit worktrees(Optional<PendingVerification> registered) {
        Stub(TaskWorktreeGit) {
            interruptedVerification(WORKTREE, 'PROJ-1') >> registered
            salvage(WORKTREE) >> salvager
        }
    }

    def "FR19: a host register naming an interrupted verification is discarded over, #flag, and handed on"() {
        when:
        def pending = NoSalvageOverVerification.onHost(worktrees(Optional.of(SNAPSHOT)), WORKTREE, 'PROJ-1', discardWork)

        then:
        1 * salvager.discard()
        0 * salvager.salvage(_)
        pending.is(SNAPSHOT)

        where:
        flag | discardWork
        'without --discard-work' | false
        'under --discard-work' | true
    }

    def "FR19: a host register naming no interrupted verification is salvaged by default"() {
        when:
        def pending = NoSalvageOverVerification.onHost(worktrees(Optional.empty()), WORKTREE, 'PROJ-1', false)

        then:
        1 * salvager.salvage('PROJ-1')
        0 * salvager.discard()
        pending == null
    }

    def "FR19: a host register naming no interrupted verification is discarded under --discard-work"() {
        when:
        def pending = NoSalvageOverVerification.onHost(worktrees(Optional.empty()), WORKTREE, 'PROJ-1', true)

        then:
        1 * salvager.discard()
        0 * salvager.salvage(_)
        pending == null
    }

    // D20 of harden-verification-integrity: a resume salvages the boxes an earlier tenure left
    //     through a helper, and only when the register names no interrupted verification; otherwise
    //     it releases them unsalvaged, and the next box starts from the branch.
    def "FR19, D20: a resume salvages the kept boxes only when the register names no interrupted verification"() {
        given:
        def support = Mock(SandboxRunSupport)

        when:
        def pending = NoSalvageOverVerification.overKeptBoxes(support, registered, 'PROJ-1')

        then:
        salvages * support.salvageLeftovers('PROJ-1')
        (1 - salvages) * support.releaseLeftovers() >> []
        pending == registered.orElse(null)

        where:
        registered || salvages
        Optional.empty() || 1
        Optional.of(SNAPSHOT) || 0
    }

    // Scenario: lifecycle/task-branch-contract / A pending round is resumed by the same owner
    def "FR11, NFR-R3, D20: over a pending round the kept boxes are released unsalvaged, so the next box starts at the register"() {
        given:
        def support = Mock(SandboxRunSupport)

        when:
        def pending = NoSalvageOverVerification.overKeptBoxes(support, Optional.of(PENDING_ROUND), 'PROJ-1')

        then:
        0 * support.salvageLeftovers(_)
        1 * support.releaseLeftovers() >> []
        pending == PENDING_ROUND
    }

    // FR16 of fix-egress-denial-channel (design D16): what the release of the kept boxes returns,
    //     the denials of kept guards no record reports, is the resumed round's own, so it rides the
    //     verification handed back; red with the release's value dropped.
    def "FR16, D16: the denials the release of the kept boxes hands over ride the verification handed back"() {
        given:
        def support = Mock(SandboxRunSupport)
        def denial = new Denial(new Finding('egress denied: paste.example.com:443', null, null), new DenialIdentity('f' * 32, '2'))

        when:
        def pending = NoSalvageOverVerification.overKeptBoxes(support, Optional.of(SNAPSHOT), 'PROJ-1')

        then:
        1 * support.releaseLeftovers() >> [denial]
        0 * support.salvageLeftovers(_)
        pending == SNAPSHOT.withDenials([denial])
        pending.denials() == [denial]
    }

    def "FR19: a revocation stop salvages in its own live box and says whether it kept the leftovers out"() {
        given:
        def liveBox = Mock(TaskSalvage)

        when:
        def leftovers = NoSalvageOverVerification.inLiveBox(Optional.of(liveBox), registered, 'PROJ-1')

        then:
        salvages * liveBox.salvage('PROJ-1')
        leftovers == expected

        where:
        registered || salvages | expected
        Optional.empty() || 1 | new RevocationLeftovers.Salvaged()
        Optional.of(SNAPSHOT) || 0 | new RevocationLeftovers.KeptOverVerification()
        Optional.of(PENDING_ROUND) || 0 | new RevocationLeftovers.KeptOverVerification()
    }

    // FR8 of harden-verification-integrity (design D13 as amended 2026-12-02): a round box stopped
    //     after its closing harvest is no live box — it holds nothing the harvest did not take — so
    //     the stop salvages nothing and says so; over an interrupted verification the rule above
    //     still decides first.
    def "FR8, D13: a revocation stop after the round box was stopped salvages nothing"() {
        when:
        def leftovers = NoSalvageOverVerification.inLiveBox(Optional.empty(), registered, 'PROJ-1')

        then:
        leftovers == expected

        where:
        registered || expected
        Optional.empty() || new RevocationLeftovers.StoppedAfterHarvest()
        Optional.of(SNAPSHOT) || new RevocationLeftovers.KeptOverVerification()
    }

    // FR23 of harden-verification-integrity (design D28 rule 4, the revocation-stop exception): the
    //     live box's salvage meets content that breaks the gnome range rule after the claim is lost.
    //     The refusal is the stop's answer, carrying the violation's own sentence, never a throw that
    //     would reach the claimed run's quarantine arm and park a task this instance no longer holds.
    def "FR23: a revocation stop's salvage the gnome range rule refused is answered with the violation's sentence"() {
        given:
        def violation = SampleBoundaryViolation.mergeFromOrigin('PROJ-1', 'c0ffee')
        def liveBox = Mock(TaskSalvage)

        when:
        def leftovers = NoSalvageOverVerification.inLiveBox(Optional.of(liveBox), Optional.empty(), 'PROJ-1')

        then:
        1 * liveBox.salvage('PROJ-1') >> { throw violation }
        leftovers instanceof RevocationLeftovers.Refused
        (leftovers as RevocationLeftovers.Refused).violation().is(violation.reason())
    }
}
