package com.github.oinsio.gnomish.app.killpoint

import static com.github.oinsio.gnomish.app.HostVerificationKill.*
import static com.github.oinsio.gnomish.app.killpoint.PendingVerificationKill.*

import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.PendingPollRecord

/**
 * FR15 of fix-egress-denial-channel (design D14) across processes on the host medium: the dying
 * instance's pending commit records the denial its check's {@code pending} request was refused, a
 * second instance on another clone of the same origin reads the entry back from the branch, polls
 * the recorded key and closes the round, and the closing commit's check result carries the denial
 * once, joined from the entry, while the attempt's own list does not. Until task 7.4 the state
 * file dropped an entry's denials, so this join saw none in any process but the one that wrote it.
 */
class HostPendingPollDenialsSpec extends HostPendingPollSpecBase {

    private static final Denial DENIAL = new Denial(
    new Finding('egress denied: paste.example.com:443', 'paste.example.com:443/upload', null),
    new DenialIdentity('0123456789abcdef0123456789abcdef', '9'))

    // Scenario: git/git-task-persistence / A pending poll keeps its requests' denials
    def "a pending entry's denial survives the branch into another clone's resume, and the answered check carries it once"() {
        given: 'the dying instance\'s pending commit, its entry carrying the denial of the pending request'
        def check = gate(server)
        def world = world([check], 'build')
        def cell = killAfterSnapshot(world.ownGit, world.worktree, TASK, 'build', 0)
        def entries = records(world, cell, 0, [[check, 'pending-when']]).collect { PendingPollRecord r ->
            new PendingPollRecord(r.subject(), r.attempt(), r.token(), r.key(), r.since(), [DENIAL])
        }
        world.ownGit.store().attemptPersistence(world.worktree, world.taskId, cell)
                .persistPending(world.taskId, stateAt(world.worktree, cell.closed().registered()).withPendingPolls(entries))
        def pending = commitOf(world.repoDir, registerRef(TASK))
        script(server, ['RUNNING', 'OK'])
        def other = world.secondOnAnotherClone.call(tempDir.resolve('b'))

        when:
        world.pickUpAfterKill()

        then: 'the entry read on the other clone carries the denial'
        at(other, pending).pendingPolls()*.denials() == [[DENIAL]]

        and: 'the recorded key was polled, nothing started, and the round closed passing'
        world.agentRounds.call() == 0
        asked() == 2
        def close = closeAbove(other, TASK, pending)
        closedPassing(other, close)

        and: 'the answered check carries the denial once; the attempt\'s own list does not'
        def round = at(other, close).attempts().last()
        round.checkResults()*.denials() == [[DENIAL]]
        round.denials() == []
    }
}
