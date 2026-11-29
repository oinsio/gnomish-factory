package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.agent.AnswerFileReading
import com.github.oinsio.gnomish.app.port.agent.RoundClose
import com.github.oinsio.gnomish.app.port.git.PendingVerification
import com.github.oinsio.gnomish.app.port.git.TaskSalvage
import com.github.oinsio.gnomish.app.port.git.TaskWorktreeGit
import com.github.oinsio.gnomish.app.port.git.WorktreeSalvager
import com.github.oinsio.gnomish.app.port.run.SandboxRunSupport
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
        (1 - salvages) * support.releaseLeftovers()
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
        1 * support.releaseLeftovers()
        pending.is(PENDING_ROUND)
    }

    def "FR19: a revocation stop salvages in its own live box and says whether it kept the leftovers out"() {
        given:
        def liveBox = Mock(TaskSalvage)

        when:
        def kept = NoSalvageOverVerification.inLiveBox(liveBox, registered, 'PROJ-1')

        then:
        salvages * liveBox.salvage('PROJ-1')
        kept == expected

        where:
        registered || salvages | expected
        Optional.empty() || 1 | false
        Optional.of(SNAPSHOT) || 0 | true
        Optional.of(PENDING_ROUND) || 0 | true
    }
}
