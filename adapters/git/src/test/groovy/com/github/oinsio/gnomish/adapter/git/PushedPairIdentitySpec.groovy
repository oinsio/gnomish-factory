package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.agent.AgentProgressEvent
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.logtext.RepeatSuppressor
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR21 of harden-verification-integrity (design D25, D18 row "The task's push"): every push of a
 * task carries the pair, so origin's register is never behind a closing commit origin's branch
 * contains. The identity is asserted end to end on a real bare origin for both media: a closing
 * commit whose push was lost, then a mid-round push — the host poll ({@link MidRoundPushListener})
 * in the task worktree, the admitted harvest ({@link HarvestAdmission}) in the factory clone — and
 * origin's register names that closing commit, an ancestor of origin's branch.
 *
 * <p>It is also the Linux measurement of D25's three push facts (run through {@code
 * scripts/linux-specs.sh}): the pair pushed again unchanged succeeds, the branch ahead with the
 * register unchanged moves the branch only, and a register behind origin's is refused with neither
 * ref moved.
 *
 * <p>FR4 of fix-torn-pair-read (design D3): the pair origin receives is the pair of one reading,
 * whatever moves the clone's refs between the reading and the send.
 */
class PushedPairIdentitySpec extends Specification implements PlumbingCommitFixture, RegisteredBranchFixture, PairMoveFixture {

    private static final String TASK = 'PROJ-1'
    private static final String BRANCH = 'gnomish/PROJ-1'
    private static final String REGISTER = 'refs/gnomish-factory/PROJ-1'

    @TempDir
    Path tempDir

    private final GitProcessRunner runner = new GitProcessRunner()
    private final VirtualClock clock = new VirtualClock(Instant.parse('2026-12-02T10:00:00Z'))
    private Path origin

    def setup() {
        origin = initBareRepo(tempDir, 'origin.git')
    }

    private String atOrigin(String ref) {
        gitOutput(origin, 'rev-parse', ref)
    }

    private boolean originContains(String commit) {
        runner.run(origin, 'merge-base', '--is-ancestor', commit, 'refs/heads/' + BRANCH).exitCode() == 0
    }

    // Scenario: git/git-task-persistence / A mid-round push delivers a lost closing commit with its register
    def "FR21: host — a mid-round push after a lost closing push delivers the closing commit with its register"() {
        given: 'a task worktree whose first closing commit reached origin with its register'
        def repo = initTaskWorkingRepo(tempDir)
        addRemote(repo, 'origin', origin.toString())
        registerTip(repo, TASK)
        assert new ClosingPush(runner).push(repo, TASK).exitCode() == 0

        and: 'a later closing commit registered in the clone, its push lost'
        commit(repo, 'state.txt', 'closing commit, push lost')
        registerTip(repo, TASK)
        def closing = currentHead(repo)

        and: 'the gnome commits mid-round above it'
        commit(repo, 'gnome.txt', 'gnome work')
        def gnome = currentHead(repo)

        when: 'the host poll observes the moved tip and pushes'
        new MidRoundPushListener(runner, repo, 'implement', 1, RoundToken.of(closing),
                new MidRoundPollContext(TASK, BRANCH, new RepeatSuppressor(clock, RepeatSuppressor.DEFAULT_ROLL_UP_INTERVAL)))
                .onProgress(new AgentProgressEvent.ToolStarted(UntrustedText.agent('Bash')))

        then: "origin's branch holds the closing commit, and origin's register names it"
        atOrigin('refs/heads/' + BRANCH) == gnome
        atOrigin(REGISTER) == closing
        originContains(atOrigin(REGISTER))
        registeredId(repo, TASK) == closing
    }

    // Scenario: git/git-task-persistence / A mid-round push delivers a lost closing commit with its register
    def "FR21: container — an admitted harvest after a lost closing push delivers the closing commit with its register"() {
        given: 'a factory clone whose first closing commit reached origin with its register'
        def clone = initWorkingRepo(tempDir, 'factory-clone')
        commit(clone, 'a.txt', 'first')
        gitOutput(clone, 'branch', BRANCH)
        gitOutput(clone, 'update-ref', REGISTER, 'refs/heads/' + BRANCH)
        addRemote(clone, 'origin', origin.toString())
        assert new ClosingPush(runner).push(clone, TASK).exitCode() == 0

        and: 'a later closing commit landed with its register in the clone, its push lost'
        def closing = advanceBranch(clone, BRANCH, 'closing commit, push lost')
        gitOutput(clone, 'update-ref', REGISTER, closing)

        and: "a harvest lands the gnome's in-box commit above it in the quarantine"
        def gnome = harvestLands(clone, TASK, 'in-box commit')
        def admission = new HarvestAdmission(runner, clone)

        when: 'the mid-round admission admits it and pushes what it admitted'
        def admitted = admission.admit(TASK, admission.quarantined(TASK),
                AdmissionRule.midRound(new AttemptKey(TASK, 'implement', 0), RoundToken.of(closing)))
        admission.pushAdmitted(TASK)

        then: "origin's branch holds the closing commit, and origin's register names it"
        admitted == new AdmittedRange.Admitted(gnome)
        atOrigin('refs/heads/' + BRANCH) == gnome
        atOrigin(REGISTER) == closing
        originContains(atOrigin(REGISTER))
        registeredId(clone, TASK) == closing
    }

    // The other writer lands at the last moment before git starts, so a push that names refs sends
    //     the pair of that moment. In both pairs the tip and the register differ, so ids that
    //     changed places are red too.
    // Scenario: git/git-task-persistence / A closing commit landing during a push splits no pushed pair
    def "FR4: a transaction that moves both refs before git sends the push changes no pushed pair"() {
        given: 'a clone whose branch stands one gnome commit above its register'
        def clone = initWorkingRepo(tempDir, 'clone')
        commit(clone, 'a.txt', 'first')
        addRemote(clone, 'origin', origin.toString())
        def registered = currentHead(clone)
        def gnome = plumbCommit(clone, registered, 'gnome work')
        movePair(clone, TASK, gnome, registered)

        and: 'another writer that lands a closing commit and more work above it'
        def closing = plumbCommit(clone, gnome, 'closing commit')
        def later = plumbCommit(clone, closing, 'later gnome work')
        def racing = new ActsBeforePush(runner, {
            movePair(clone, TASK, later, closing)
        })

        when:
        def result = new ClosingPush(racing).push(clone, TASK)

        then: 'the transaction did land before the send'
        result.succeeded()
        racing.hasActed()
        gitOutput(clone, 'rev-parse', 'refs/heads/' + BRANCH) == later
        registeredId(clone, TASK) == closing

        and: 'origin holds the pair that was read'
        atOrigin('refs/heads/' + BRANCH) == gnome
        atOrigin(REGISTER) == registered
    }

    // D25's measured push facts, on the platform this spec runs on.
    def "D25: the pair pushed unchanged succeeds, a branch ahead moves the branch only, a register behind is refused whole"() {
        given: 'a clone whose pair reached origin'
        def clone = initWorkingRepo(tempDir, 'clone')
        commit(clone, 'a.txt', 'first')
        gitOutput(clone, 'branch', BRANCH)
        gitOutput(clone, 'update-ref', REGISTER, 'refs/heads/' + BRANCH)
        addRemote(clone, 'origin', origin.toString())
        def push = new ClosingPush(runner)
        assert push.push(clone, TASK).exitCode() == 0
        def first = atOrigin(REGISTER)

        expect: 'the pair pushed again unchanged succeeds'
        push.push(clone, TASK).exitCode() == 0

        when: 'the branch moves ahead with the register unchanged'
        def ahead = advanceBranch(clone, BRANCH, 'gnome work')

        then: 'the push succeeds and moves the branch only'
        push.push(clone, TASK).exitCode() == 0
        atOrigin('refs/heads/' + BRANCH) == ahead
        atOrigin(REGISTER) == first

        when: "origin's register moves on, and the clone's falls behind it with its branch ahead again"
        def closed = advanceBranch(clone, BRANCH, 'closing commit')
        gitOutput(clone, 'update-ref', REGISTER, closed)
        assert push.push(clone, TASK).exitCode() == 0
        gitOutput(clone, 'update-ref', REGISTER, first)
        advanceBranch(clone, BRANCH, 'more gnome work')
        def refused = push.push(clone, TASK)

        then: 'origin refuses the non-fast-forward register, and the atomic push moved neither ref'
        refused.exitCode() != 0
        atOrigin(REGISTER) == closed
        atOrigin('refs/heads/' + BRANCH) == closed
    }
}
