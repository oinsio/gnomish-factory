package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.agent.RoundClose
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR2, FR20 of migrate-verify-to-executor-contract (design D21): the harvest boundary of a round's own
 * pending commit, the one factory commit still made in a box (design D19 of
 * harden-verification-integrity) — a box that rewrites its {@code HEAD} between the in-box commit
 * and the harvest is refused by the tree check or the parent-check, and nothing moves.
 */
class InBoxPendingRoundTamperSpec extends Specification implements InBoxPendingRound {

    @TempDir
    Path tempDir

    def setup() {
        setupPendingRound(RoundClose.PENDING)
    }

    // Scenario: git/git-task-persistence / A harvested pending commit that changes another path is refused
    def "FR20: a harvested pending round commit that #tampering is a boundary violation and the register does not move"() {
        given: 'a box that rewrites its HEAD between the in-box commit and the harvest'
        Closure<?> act = tamper
        def tamperingBox = new LocalBoxEnvironment(cloneDir, Files.createDirectories(tempDir.resolve('tbox'))) {
                    @Override
                    void harvest() {
                        act.call(workingCopy)
                        super.harvest()
                    }
                }
        tamperingBox.materialize(BRANCH, null)

        when:
        persistence(tamperingBox).persistPending(TASK, roundPendingState('job-7'))

        then:
        def refused = thrown(RoundBoundaryViolationException)
        refused.message.contains(evidence)
        registered() == snapshot
        tip() == snapshot
        rounds.snapshot().get().registered() == snapshot

        where:
        tampering << [
            'changes another path',
            'sits on another parent'
        ]
        evidence << [
            'changes a path besides .gnomish-task/state.json',
            "is not the round's last registered commit"
        ]
        tamper << [
            { Path wc ->
                // The factory's state.json kept, one more path carried: only the tree check sees it.
                new GitProcessRunner().run(wc, 'checkout', 'HEAD', '--', STATE)
                new File(wc.toFile(), 'smuggled.txt').text = 'x'
                new GitProcessRunner().run(wc, 'add', 'smuggled.txt')
                new GitProcessRunner().run(wc, 'commit', '-q', '--amend', '--no-edit')
            },
            { Path wc ->
                new GitProcessRunner().run(wc, 'commit', '-q', '--allow-empty', '-m', 'daemon')
            }
        ]
    }
}
