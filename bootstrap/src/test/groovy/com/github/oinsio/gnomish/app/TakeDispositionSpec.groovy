package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.adapter.git.TaskStart
import com.github.oinsio.gnomish.app.lease.ClaimBeat
import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.lease.ClaimLossFlag
import com.github.oinsio.gnomish.app.lease.EpochRecordingTracker
import com.github.oinsio.gnomish.app.port.tracker.*
import com.github.oinsio.gnomish.app.take.TakeExitCodeMapper
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
/**
 * FR9, UX2 of add-tracker-port (task 5.9): {@link TakeDisposition#dispose} — the explicit-mode
 * {@code take <ref>} disposition matrix over the logical task-state dictionary. Each spec method
 * covers one state's disposition per the tracker-take spec's "Explicit-mode disposition by task
 * state" scenarios.
 */
class TakeDispositionSpec extends TakeResumeSpecBase {

    // A fixed "now" for the display-only last-beat age; the seeded claim version below is 47 minutes
    // older, so the takeover facts render the age as "47m".
    private static final Instant NOW = Instant.parse('2026-07-29T12:00:00Z')

    /**
     * The instance's tenure record, read off the bundle {@link ResumeSpecFixtureBase} builds:
     * one book, owned by that bundle, shared by the disposition and by every git writer it hands
     * work to (FR4, design D2 of fix-claim-epoch-fence). Filled at the claim by {@code
     * EpochRecordingTracker}, which this spec's mock tracker stands in for — a feature that needs
     * a held tenure records it with {@link ClaimEpochBook#issued} in its given block.
     */
    def claimEpochBook = taskGit.epochs()

    private TakeDisposition newDisposition() {
        new TakeDisposition(slotWiring(newAssembly(FakeAgentSupport.propertiesFor('plain-round'), VirtualTimeEquipment.create())), false, TakeoverConfirmation.UNAVAILABLE)
    }

    // The takeover-aware construction (task 6.2, FR6): a chosen confirmation seam and --takeover flag
    // over a fixed clock, so the Working case's TakeTakeover path is exercised deterministically.
    private TakeDisposition newTakeoverDisposition(TakeoverConfirmation confirmation, boolean takeoverFlag) {
        new TakeDisposition(
                slotWiring(newAssembly(FakeAgentSupport.propertiesFor('plain-round'), TakeCommands.slotTime(NOW))), takeoverFlag, confirmation)
    }

    private static OpenTask workingOpenTask(String holder, Instant beatAt = NOW.minusSeconds(47 * 60)) {
        new OpenTask(REF, new TrackerTaskState.Working(holder), new ClaimVersion('claim-comment-1', beatAt, new ClaimEpoch(1)), UntrustedText.tracker('fixture title'))
    }

    // The explicit take order for {@code task}: this fixture's clone and pipeline, the fake agent
    // as the gnome (wired into the slot), no base and no --discard-work, claimed through {@code via} under INSTANCE (introduce-take-order).
    private TakeOrder order(TrackerTask task, Tracker via = tracker) {
        new TakeOrder(new RunOrder(cloneDir, null, pipeline(), false), task, via, INSTANCE)
    }

    private static TrackerTask trackerTask(TrackerTaskState state, String taskId = 'PROJ-1') {
        new TrackerTask(REF, new TaskSnapshot(taskId, UntrustedText.tracker('title'), UntrustedText.tracker('body')), state, AbortFacts.none(), false)
    }

    private static TrackerTask trackerTask(TrackerTaskState state, boolean finished, String taskId = 'PROJ-1') {
        new TrackerTask(REF, new TaskSnapshot(taskId, UntrustedText.tracker('title'), UntrustedText.tracker('body')), state, AbortFacts.none(), finished)
    }

    // Mandate overrides readiness and backoff — a Ready task with no prior branch is
    // claimed and worked from scratch (fresh claim path). FR8 of add-factory-serve: the explicit
    // mandate pierces the abort-backoff filter and the WIP limit for this Ready target — neither
    // is ever consulted on this path.
    def "Ready with no existing branch claims and works the task from scratch, delivering it"() {
        given:
        tracker.claim(REF, INSTANCE.value()) >> new ClaimResult.Acquired(new ClaimEpoch(1))
        def disposition = newDisposition()

        when:
        def result = disposition.dispose(order(trackerTask(new TrackerTaskState.Ready())))

        then:
        result instanceof TakeResult.Delivered
        gitExitCode(cloneDir, 'rev-parse', '--verify', 'gnomish/PROJ-1') == 0
    }

    // FR13 of harden-task-branch-contract: the completion's cleanup commit — the destructive step
    // that strips .gnomish-task/ — runs AFTER tracker.finish, behind the confirmed effect, and is
    // still a commit of this tenure, so it must carry the epoch trailer. Ending the tenure at the
    // terminal tracker write left it unstamped, i.e. outside the fence a zombie's late cleanup
    // commit is supposed to be caught by. The tracker is wrapped exactly as production wraps it
    // (EpochRecordingTracker over the live port), so the book follows the claim on its own.
    // Scenario: git/git-task-persistence / Cleanup follows every constructive receipt
    def "FR13: the cleanup commit behind a confirmed finish carries the tenure's epoch"() {
        given:
        tracker.claim(REF, INSTANCE.value()) >> new ClaimResult.Acquired(new ClaimEpoch(7))
        def recording = new EpochRecordingTracker(tracker, claimEpochBook)
        def disposition = newDisposition()

        when:
        def result = disposition.dispose(order(trackerTask(new TrackerTaskState.Ready()), recording))

        then:
        result instanceof TakeResult.Delivered

        and: 'the branch tip is the cleanup commit, and it is inside the fence'
        def tip = gitOutput(cloneDir, 'log', '-1', '--format=%B', 'gnomish/PROJ-1')
        tip.contains('Gnomish-Claim-Epoch: 7')

        and: 'the tenure is forgotten once the run scope ends — nothing may stamp it afterwards'
        claimEpochBook.epochFor('PROJ-1').isEmpty()
    }

    // FR6 of add-git-workflow, reused here: a fresh claim also prunes stale worktree
    // registrations left behind by a directory deleted outside git (e.g. an operator's rm -rf
    // of a leftover from an earlier, unrelated task) — proven the same way
    // TaskWorktreeCleanupSpec proves pruneWorktrees itself: a stale registration for a directory
    // deleted outside git no longer appears in `git worktree list` after the claim.
    def "Ready with no existing branch prunes stale worktree registrations before claiming"() {
        given: 'a worktree directory registered then deleted outside git, leaving a stale registration'
        def staleWorktree = registeredClone.worktrees().resolve('STALE-1')
        addWorktree(cloneDir, staleWorktree, 'stale-branch')
        staleWorktree.toFile().deleteDir()
        def before = gitOutput(cloneDir, 'worktree', 'list', '--porcelain')
        assert before.contains(staleWorktree.toString())

        and:
        tracker.claim(REF, INSTANCE.value()) >> new ClaimResult.Acquired(new ClaimEpoch(1))
        def disposition = newDisposition()

        when:
        disposition.dispose(order(trackerTask(new TrackerTaskState.Ready())))

        then: 'the stale registration is gone — pruneWorktrees ran as part of the fresh claim'
        def after = gitOutput(cloneDir, 'worktree', 'list', '--porcelain')
        !after.contains(staleWorktree.toString())
    }

    // FR14 "Runner crash is an abort", D16 "an uncaught exception runs the abort protocol and exits
    // 12 or 13, never a bare 1": an uncaught RuntimeException of the post-claim run — here a tracker
    // write itself failing — funnels into the abort protocol rather than escaping as a bare exit 1,
    // so the abort is recorded (claim released back to Ready) and the run exits 12.
    // Scenario: tracker/tracker-take / An uncaught exception never exits a bare 1
    // Scenario: tracker/tracker-take / Runner crash is an abort
    def "an uncaught exception during the claimed run aborts and exits 12, not a bare 1"() {
        given: 'a fresh Ready claim whose terminal tracker write blows up mid-run'
        tracker.claim(REF, INSTANCE.value()) >> new ClaimResult.Acquired(new ClaimEpoch(1))
        tracker.finish(*_) >> {
            throw new RuntimeException('github 500 on finish')
        }
        def disposition = newDisposition()

        when:
        def result = disposition.dispose(order(trackerTask(new TrackerTaskState.Ready())))

        then: 'the crash became a recorded abort, not an escaping exception, and maps to exit 12'
        noExceptionThrown()
        result instanceof TakeResult.Aborted
        (result as TakeResult.Aborted).cause().contains('github 500 on finish')
        1 * tracker.recordAbort(REF, _)
        TakeExitCodeMapper.exitCodeFor(result) == 12
    }

    // D16: codes shared with `run` keep their meaning — a UsageException (the task's branch already
    // exists on a fresh claim, exit 2) is deliberate control flow, not an infrastructure crash, so
    // it propagates unchanged and is never folded into the abort protocol. FR2, FR6 of
    // add-base-ref-resolution route an unresolvable/unrefreshable --base to a park instead (a
    // different, already-covered scenario), so the branch-already-exists refusal is what a fresh
    // claim now throws deliberately.
    def "a UsageException during the claimed run propagates as exit 2, never converted to an abort"() {
        given: 'a fresh Ready claim whose task branch already exists'
        gitOutput(cloneDir, 'branch', 'gnomish/PROJ-1', 'HEAD')
        tracker.claim(REF, INSTANCE.value()) >> new ClaimResult.Acquired(new ClaimEpoch(1))
        def disposition = newDisposition()

        when:
        disposition.dispose(order(trackerTask(new TrackerTaskState.Ready())))

        then:
        thrown(UsageException)
        0 * tracker.recordAbort(*_)
        0 * tracker.park(*_)
    }

    // FR1 of add-claim-heartbeat: dispatchAfterClaim is the single claim-holding choke point, so
    // the beat lifecycle must bracket the claimed run — register the instant the claim is held,
    // unregister in a finally even when the run exits via deliberate control flow (the
    // branch-already-exists UsageException path here, chosen as the cheapest post-claim exit: no
    // engine round, no agent process — see the scenario above for why this replaces a bad --base as
    // the trigger, FR2/FR6 of add-base-ref-resolution). Two then-blocks enforce the order.
    // Deliberately fast and interaction-based: the full lifecycle rehearsals
    // (TakeHeartbeatLifecycleSpecBase and the death-and-recovery spec) also kill PIT's
    // dropped-register/unregister mutants, but only after multi-second bounded waits that can
    // outlive PIT's per-mutation budget under load (a flaky TIMED_OUT instead of a clean kill);
    // this spec kills both mutants in milliseconds.
    def "the beat lifecycle brackets a claimed run even when it exits via deliberate control flow"() {
        given: 'a fresh Ready claim whose task branch already exists'
        gitOutput(cloneDir, 'branch', 'gnomish/PROJ-1', 'HEAD')
        def beat = Mock(ClaimBeat)
        tracker.claim(REF, INSTANCE.value()) >> new ClaimResult.Acquired(new ClaimEpoch(1))
        // FR13 of harden-verification-integrity (D16): the book a recording tracker fills at the claim.
        taskGit.epochs().issued(REF.id(), new ClaimEpoch(1))
        def disposition = new TakeDisposition(
                slotWiring(newAssembly(FakeAgentSupport.propertiesFor('plain-round'), TakeCommands.slotTime(NOW)), taskGit, [],
                new ClaimTenure(beat, new ClaimLossFlag())), false, TakeoverConfirmation.UNAVAILABLE)

        when:
        disposition.dispose(order(trackerTask(new TrackerTaskState.Ready())))

        then: 'the claim is registered for beating the instant it is held'
        thrown(UsageException)
        1 * beat.register(REF, new ClaimEpoch(1))

        then: 'and unregistered on the way out, despite the deliberate exception'
        1 * beat.unregister(REF)
    }

    // FR15, UX2 of harden-task-branch-contract: a branch whose state envelope cannot be read is
    // parked for a human on the FIRST classification — with the diagnosis in the report and no
    // abort recorded, so the task never returns to Ready to be claimed and re-read identically.
    // Scenario: tracker/tracker-take / Corrupt branch parks once, not per pickup
    def "FR15: an unreadable state envelope parks the task once, burning no attempt"() {
        given: 'a claimed task whose branch carries an unreadable state.json'
        def taskId = 'PROJ-23'
        repository().createTask(context(taskId), TaskStart.commit(cloneDir, resumableBaseRef()), TaskStart.pin(resumableBaseRef(), BaseRule.LOCAL_HEAD), StartStates.at('build'))
        def worktree = expectedWorktree(taskId)
        Files.writeString(worktree.resolve('.gnomish-task/state.json'), 'not json at all')
        commitAll(worktree, 'corrupt state')
        registerTip(cloneDir, taskId)

        and:
        tracker.claim(REF, INSTANCE.value()) >> new ClaimResult.Acquired(new ClaimEpoch(1))
        def disposition = newDisposition()

        when:
        def result = disposition.dispose(order(trackerTask(new TrackerTaskState.Ready(), taskId)))

        then: 'the task parks needs-human with the offending file named in the report'
        1 * tracker.park(REF, ParkReason.INFRA, { String report ->
            report.contains('state.json') && report.contains('spent none')
        })

        and: 'no attempt of the unified recovery accounting is spent'
        0 * tracker.recordAbort(*_)

        and:
        result instanceof TakeResult.AwaitingHuman
        (result as TakeResult.AwaitingHuman).reason() == ParkReason.INFRA
    }

    // FR8 of harden-task-branch-contract: divergence on a claimed resume is no longer an
    // operator-actionable outcome at all — the reconciler discards the local line under the claim
    // and the run proceeds, so nothing is aborted and nothing is parked for a human.
    // Scenario: tracker/tracker-take / A diverged resume asks the operator for nothing
    // Scenario: tracker/tracker-take / Stale local branch is discarded and work continues
    def "FR8: divergence during a resumed run resolves under the claim instead of stopping it"() {
        given: 'a task branch pushed to a real origin, then diverged from a peer push'
        // setup() already wired a real 'origin' remote (FR5, FR13 of add-base-ref-resolution) with
        // the default branch pushed; this scenario only needs its bare path back.
        def bare = Path.of(gitOutput(cloneDir, 'remote', 'get-url', 'origin'))
        def taskId = 'PROJ-22'
        repository().createTask(context(taskId), TaskStart.commit(cloneDir, resumableBaseRef()), TaskStart.pin(resumableBaseRef(), BaseRule.LOCAL_HEAD), StartStates.at('build'))
        gitOutput(cloneDir, 'push', 'origin', 'gnomish/PROJ-22')
        def worktree = expectedWorktree(taskId)

        and: 'this worktree gains a local commit never pushed'
        Files.writeString(worktree.resolve('local-only.txt'), 'local work')
        commitAll(worktree, 'local work')

        and: 'a peer independently pushes a different commit for the same task branch'
        def peerClone = tempDir.resolve('peer-clone-22')
        seedClone(tempDir, bare.toString(), peerClone)
        assert fetchFromOrigin(peerClone, 'refs/heads/gnomish/PROJ-22:refs/remotes/origin/gnomish/PROJ-22').exitCode() == 0
        gitOutput(peerClone, 'checkout', 'gnomish/PROJ-22')
        Files.writeString(peerClone.resolve('peer-only.txt'), 'peer work')
        commitAll(peerClone, 'peer work')
        gitOutput(peerClone, 'push', 'origin', 'gnomish/PROJ-22')

        and: 'the claim is acquired, so this instance holds a tenure on the task'
        tracker.claim(REF, INSTANCE.value()) >> new ClaimResult.Acquired(new ClaimEpoch(1))
        claimEpochBook.issued(taskId, new ClaimEpoch(1))
        def disposition = newDisposition()

        and: 'what origin ends up holding is the peer line'
        def originTip = gitOutput(bare, 'rev-parse', 'refs/heads/gnomish/PROJ-22')

        when:
        disposition.dispose(order(trackerTask(new TrackerTaskState.Ready(), taskId)))

        then: 'the local line is discarded and the run goes on — no abort, no park'
        noExceptionThrown()
        0 * tracker.recordAbort(*_)
        0 * tracker.park(*_)

        and: 'the branch the run continued on descends from origin, not from the discarded local commit'
        gitExitCode(cloneDir, 'merge-base', '--is-ancestor', originTip, 'refs/heads/gnomish/PROJ-22') == 0
    }

    // Resuming from the branch outcome when one is recorded — Ready, but a branch
    // already exists from a prior visit (e.g. after a K-fuse park was force-flipped back to
    // Ready), resumes instead of re-creating the branch.
    def "Ready with an existing branch resumes it instead of creating a new one"() {
        given:
        def taskId = 'PROJ-2'
        repository().createTask(context(taskId), TaskStart.commit(cloneDir, resumableBaseRef()), TaskStart.pin(resumableBaseRef(), BaseRule.LOCAL_HEAD), StartStates.at('build'))
        def state = StartStates.at('build')
        persistOneRound(taskId, state)
        def disposition = newDisposition()
        tracker.claim(REF, INSTANCE.value()) >> new ClaimResult.Acquired(new ClaimEpoch(1))

        when:
        def result = disposition.dispose(order(trackerTask(new TrackerTaskState.Ready(), taskId)))

        then: 'the engine resumed (not a second createTask) and completed'
        result instanceof TakeResult.Delivered
    }

    // Ready + existing branch + a recorded ESCALATION-kind outcome (DecisionNeeded) with no
    // pending reply re-parks restating the question rather than blindly resuming.
    // Scenario: tracker/tracker-take / The mandate resumes from the recorded outcome
    def "Ready with an existing branch and a DecisionNeeded outcome re-parks restating the question"() {
        given:
        def taskId = 'PROJ-3'
        repository().createTask(context(taskId), TaskStart.commit(cloneDir, resumableBaseRef()), TaskStart.pin(resumableBaseRef(), BaseRule.LOCAL_HEAD), StartStates.at('build'))
        def afterRound = StartStates.at('build')
        persistOneRound(taskId, afterRound)
        def report = new EscalationReport.DecisionNeeded(UntrustedText.agent('continue?'), ConsultOptions.ofGnome([
            UntrustedText.agent('yes'),
            UntrustedText.agent('no')
        ]))
        def escalatedState = StartStates.inFirstVisit(afterRound.position(), 1, afterRound.attempts(), afterRound.totals(), ExecutorVersions.none())
        repository().apply(taskId, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(escalatedState, FinalContextFixture.ANY, report)), TrackerWrite.OWED))
        tracker.claim(REF, INSTANCE.value()) >> new ClaimResult.Acquired(new ClaimEpoch(1))
        tracker.collectDecisions(REF) >> []
        def disposition = newDisposition()

        when:
        def result = disposition.dispose(order(trackerTask(new TrackerTaskState.Ready(), taskId)))

        then:
        result instanceof TakeResult.AwaitingHuman
        (result as TakeResult.AwaitingHuman).reason() == ParkReason.ESCALATION
        (result as TakeResult.AwaitingHuman).report().contains('continue?')
        1 * tracker.park(REF, ParkReason.ESCALATION, {
            it.contains('continue?')
        })
    }

    // Ready + existing branch + a recorded Completed outcome whose tracker finish never landed (a
    // dead instance or a dead tracker at the finish line, FR10/D10/NFR-C1 of add-claim-heartbeat).
    // The Completed cleanup commit (FR15) removed .gnomish-task/ from the tip, so bootstrap finds
    // no live task.json — but the delivered task.json + state.json survive at the cleanup commit's
    // parent. Reconcile-on-resume recovers them and posts the DEFERRED finish, exiting Delivered
    // with ZERO engine rounds (M4), replacing the former refusal: the branch already carries the
    // delivered outcome, so re-running paid work — or demanding a human reconcile labels — is wrong.
    // Zero rounds is proven by the task branch tip commit being unchanged across the run (an engine
    // round would add commits); the deferred finish is proven to come from the branch-recorded
    // delivery (not a fresh render) by naming the task and its branch.
    // FR9, FR10 of harden-task-branch-contract: the CompletedUncleaned shape — the outcome commit
    // landed, the tracker finish did not, so the envelope is still at the tip. The pickup finishes
    // what is left (probe, write, cleanup commit) and never re-enters the engine.
    // Scenario: tracker/tracker-take / Deferred finish is delivered, not re-run
    def "Ready with an existing branch recorded Completed reconciles the deferred finish, zero engine rounds"() {
        given: 'a delivered branch whose finish never reached the tracker'
        def taskId = 'PROJ-4'
        repository().createTask(context(taskId), TaskStart.commit(cloneDir, resumableBaseRef()), TaskStart.pin(resumableBaseRef(), BaseRule.LOCAL_HEAD), StartStates.at('build'))
        def state = StartStates.at('build')
        persistOneRound(taskId, state)
        repository().apply(taskId, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Completed(state, FinalContextFixture.ANY)), TrackerWrite.OWED))
        def tipBefore = gitOutput(cloneDir, 'rev-parse', 'gnomish/PROJ-4')
        tracker.claim(REF, INSTANCE.value()) >> new ClaimResult.Acquired(new ClaimEpoch(1))
        def disposition = newDisposition()

        when:
        def result = disposition.dispose(order(trackerTask(new TrackerTaskState.Ready(), taskId)))

        then: 'the deferred finish was posted from the branch-recorded delivery, and the run delivered'
        result instanceof TakeResult.Delivered
        1 * tracker.finish(REF, {
            it.contains('PROJ-4') && it.contains('Branch: gnomish/PROJ-4')
        })

        and: 'no engine round ran: the only commit added is the completion sequence\'s destructive last step'
        gitOutput(cloneDir, 'rev-parse', 'gnomish/PROJ-4^') == tipBefore

        and: 'that step is the cleanup commit — the tip carries no .gnomish-task/ any more'
        gitOutput(cloneDir, 'ls-tree', 'gnomish/PROJ-4', '--', '.gnomish-task') == ''
    }

    // Ready + existing branch + a recorded Aborted outcome: the abort protocol (FR14) returns a
    // below-K abort to Ready precisely so a later claim retries it. The take mandate resumes on
    // the return alone from the last durable state.json position rather than refusing — "any other
    // recorded outcome continues on the return alone" (FR9, D12). Contrast manual-run
    // GitResumeRunner, which refuses; refusing here would strand every below-K abort forever.
    // Scenario: tracker/tracker-take / The mandate resumes from the recorded outcome
    def "Ready with an existing branch recorded Aborted resumes it on the return alone"() {
        given:
        def taskId = 'PROJ-5'
        repository().createTask(context(taskId), TaskStart.commit(cloneDir, resumableBaseRef()), TaskStart.pin(resumableBaseRef(), BaseRule.LOCAL_HEAD), StartStates.at('build'))
        def state = StartStates.at('build')
        persistOneRound(taskId, state)
        repository().apply(
                taskId, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Aborted(state, FinalContextFixture.ANY, new AttemptKey(taskId, 'build', 0), UntrustedText.subprocess('disk full'))), TrackerWrite.OWED))
        tracker.claim(REF, INSTANCE.value()) >> new ClaimResult.Acquired(new ClaimEpoch(1))
        def disposition = newDisposition()

        when:
        def result = disposition.dispose(order(trackerTask(new TrackerTaskState.Ready(), taskId)))

        then: 'the engine resumed (no decision dialog) and completed'
        result instanceof TakeResult.Delivered
    }

    // Held task is refused — claim race lost between fetch and claim.
    def "Ready but claim race lost refuses naming the winning instance, no branch created"() {
        given:
        tracker.claim(REF, INSTANCE.value()) >> new ClaimResult.Held('gnomish-other-x1y2z3')
        def disposition = newDisposition()

        when:
        def result = disposition.dispose(order(trackerTask(new TrackerTaskState.Ready())))

        then:
        result instanceof TakeResult.Skipped
        (result as TakeResult.Skipped).reason().contains('gnomish-other-x1y2z3')
        gitExitCode(cloneDir, 'rev-parse', '--verify', 'gnomish/PROJ-1') != 0
    }

    // Scenario "Held task shows facts and asks" (FR6, D9): a Working task with a TTY attached prints
    // the holder and last-beat age and asks; declining leaves the tracker untouched and exits as a
    // refusal naming the holder. The confirmation seam is the "prints facts + asks" surface — here a
    // Mock verifying it was asked with the holder and the computed age (47m), answering DECLINED.
    // Scenario: tracker/tracker-take / Held task shows facts and asks
    def "Working with a TTY shows holder and last-beat age, declining refuses untouched"() {
        given:
        def confirmation = Mock(TakeoverConfirmation)
        openFronts = [
            workingOpenTask('gnomish-other-x1y2z3')
        ]
        def disposition = newTakeoverDisposition(confirmation, false)

        when:
        def result = disposition.dispose(order(trackerTask(new TrackerTaskState.Working('gnomish-other-x1y2z3'))))

        then: 'the operator was asked with the holder and the display-only last-beat age'
        1 * confirmation.confirm(REF, 'gnomish-other-x1y2z3', '47m') >> TakeoverConfirmation.Decision.DECLINED

        and: 'declining refuses naming the holder and changes nothing in the tracker'
        result instanceof TakeResult.Skipped
        (result as TakeResult.Skipped).reason().contains('gnomish-other-x1y2z3')
        0 * tracker.removeStaleClaim(*_)
        0 * tracker.claim(*_)
        0 * tracker.park(*_)
        0 * tracker.finish(*_)
    }

    // FR6, D9: the display-only last-beat age shown in the takeover facts, computed as
    // Duration.between(claim version updatedAt, now) on the run's clock and rendered compactly. A
    // future/absent version clamps to 0s / "unknown" respectively; the seam (Mock) captures the
    // rendered age, and DECLINED short-circuits so no other tracker call runs.
    def "takeover facts render the last-beat age as '#expectedAge'"() {
        given:
        def confirmation = Mock(TakeoverConfirmation)
        openFronts = openTasks
        def disposition = newTakeoverDisposition(confirmation, false)

        when:
        disposition.dispose(order(trackerTask(new TrackerTaskState.Working('gnomish-dead-x1'))))

        then:
        1 * confirmation.confirm(REF, 'gnomish-dead-x1', expectedAge) >> TakeoverConfirmation.Decision.DECLINED

        where:
        expectedAge | openTasks
        '0s' | [
            workingOpenTask('gnomish-dead-x1', NOW.plusSeconds(60))
        ]
        '30s' | [
            workingOpenTask('gnomish-dead-x1', NOW.minusSeconds(30))
        ]
        '1m' | [
            workingOpenTask('gnomish-dead-x1', NOW.minusSeconds(60))
        ]
        '5m' | [
            workingOpenTask('gnomish-dead-x1', NOW.minusSeconds(300))
        ]
        '1h 0m' | [
            workingOpenTask('gnomish-dead-x1', NOW.minusSeconds(3600))
        ]
        '2h 5m' | [
            workingOpenTask('gnomish-dead-x1', NOW.minusSeconds(2 * 3600 + 5 * 60))
        ]
        'unknown' | []
    }

    // Scenario "Headless takeover needs the flag" (FR6): no TTY (confirmation UNAVAILABLE) and no
    // --takeover flag → refuse, naming the holder AND mentioning the flag; nothing is mutated.
    // Scenario: tracker/tracker-take / Headless takeover needs the flag
    // Scenario: tracker/tracker-take / Refusal exit
    def "Working headless without the flag refuses naming the holder and the --takeover flag"() {
        given:
        openFronts = [
            workingOpenTask('gnomish-other-x1y2z3')
        ]
        def disposition = newTakeoverDisposition(TakeoverConfirmation.UNAVAILABLE, false)

        when:
        def result = disposition.dispose(order(trackerTask(new TrackerTaskState.Working('gnomish-other-x1y2z3'))))

        then:
        result instanceof TakeResult.Skipped
        def reason = (result as TakeResult.Skipped).reason()
        reason.contains('gnomish-other-x1y2z3')
        reason.contains('--takeover')
        0 * tracker.removeStaleClaim(*_)
        0 * tracker.claim(*_)
        0 * tracker.park(*_)
        0 * tracker.finish(*_)
    }

    // Scenario "Confirmed takeover resumes the task" (FR6, D9): the operator confirms → the old claim
    // is removed via removeStaleClaim, the run claims by the ordinary lease and resumes from the
    // existing branch. Uses a real branch (like the Ready-resume test) so the confirmed path is the
    // SAME claimAndWork/resume the Ready case runs.
    // Scenario: tracker/tracker-take / Confirmed takeover resumes the task
    def "Working confirmed via TTY removes the stale claim, claims ordinarily, and resumes to Delivered"() {
        given: 'an existing branch for the held task, resumable from its last durable round'
        def taskId = 'PROJ-1'
        repository().createTask(context(taskId), TaskStart.commit(cloneDir, resumableBaseRef()), TaskStart.pin(resumableBaseRef(), BaseRule.LOCAL_HEAD), StartStates.at('build'))
        persistOneRound(taskId, StartStates.at('build'))
        def observed = new ClaimVersion('claim-comment-1', NOW.minusSeconds(47 * 60), new ClaimEpoch(1))
        openFronts = [
            new OpenTask(REF, new TrackerTaskState.Working('gnomish-dead-x1'), observed, UntrustedText.tracker('fixture title'))
        ]
        def confirmation = { r, h, a ->
            TakeoverConfirmation.Decision.CONFIRMED
        } as TakeoverConfirmation
        def disposition = newTakeoverDisposition(confirmation, false)

        when:
        def result = disposition.dispose(order(trackerTask(new TrackerTaskState.Working('gnomish-dead-x1'), taskId)))

        then: 'the old claim was removed with the observed version, then the ordinary lease claimed it'
        1 * tracker.removeStaleClaim(REF, new ClaimFacts.Live('gnomish-dead-x1', observed)) >>
                new RemoveStaleClaimResult.Removed()
        1 * tracker.claim(REF, INSTANCE.value()) >> new ClaimResult.Acquired(new ClaimEpoch(1))

        and: 'the run resumed from the branch and delivered'
        result instanceof TakeResult.Delivered
    }

    // Scenario "Headless takeover needs the flag" — with the flag (FR6): no TTY, but --takeover
    // authorizes it, so it proceeds exactly as a confirmed takeover (removeStaleClaim + claim +
    // resume) without ever consulting the confirmation seam.
    // Scenario: tracker/tracker-take / Headless takeover needs the flag
    def "Working headless with --takeover proceeds as a confirmed takeover, bypassing the seam"() {
        given:
        def taskId = 'PROJ-1'
        repository().createTask(context(taskId), TaskStart.commit(cloneDir, resumableBaseRef()), TaskStart.pin(resumableBaseRef(), BaseRule.LOCAL_HEAD), StartStates.at('build'))
        persistOneRound(taskId, StartStates.at('build'))
        def observed = new ClaimVersion('claim-comment-1', NOW.minusSeconds(47 * 60), new ClaimEpoch(1))
        openFronts = [
            new OpenTask(REF, new TrackerTaskState.Working('gnomish-dead-x1'), observed, UntrustedText.tracker('fixture title'))
        ]
        def confirmation = Mock(TakeoverConfirmation)
        def disposition = newTakeoverDisposition(confirmation, true)

        when:
        def result = disposition.dispose(order(trackerTask(new TrackerTaskState.Working('gnomish-dead-x1'), taskId)))

        then: 'the seam is never asked — the flag is the headless authorization'
        0 * confirmation.confirm(*_)

        and: 'it still removes the stale claim, claims ordinarily, and resumes to Delivered'
        1 * tracker.removeStaleClaim(REF, new ClaimFacts.Live('gnomish-dead-x1', observed)) >>
                new RemoveStaleClaimResult.Removed()
        1 * tracker.claim(REF, INSTANCE.value()) >> new ClaimResult.Acquired(new ClaimEpoch(1))
        result instanceof TakeResult.Delivered
    }

    // Edge: the operator confirms but no live claim version is observable (the ref is absent from
    // listOpen, or its claim marker is gone) — there is nothing to remove, so removeStaleClaim is
    // skipped and the ordinary claim decides: still Working → Held → refuse naming the holder.
    def "Working confirmed with no observable claim version skips removeStaleClaim and refuses on Held"() {
        given:
        openFronts = []
        tracker.claim(REF, INSTANCE.value()) >> new ClaimResult.Held('gnomish-dead-x1')
        def disposition = newTakeoverDisposition(TakeoverConfirmation.UNAVAILABLE, true)

        when:
        def result = disposition.dispose(order(trackerTask(new TrackerTaskState.Working('gnomish-dead-x1'))))

        then:
        0 * tracker.removeStaleClaim(*_)
        result instanceof TakeResult.Skipped
        (result as TakeResult.Skipped).reason().contains('gnomish-dead-x1')
    }

    // A confirmed takeover that loses the race: removeStaleClaim reports Mismatch (the holder beat
    // between listOpen and removal), so the task is still Working and the ordinary claim comes back
    // Held — the run refuses naming the current holder, tracker converges (NFR-R2).
    def "Working confirmed but the takeover loses the race refuses naming the current holder"() {
        given:
        def observed = new ClaimVersion('claim-comment-1', NOW.minusSeconds(47 * 60), new ClaimEpoch(1))
        openFronts = [
            new OpenTask(REF, new TrackerTaskState.Working('gnomish-dead-x1'), observed, UntrustedText.tracker('fixture title'))
        ]
        tracker.removeStaleClaim(REF, new ClaimFacts.Live('gnomish-dead-x1', observed)) >>
                new RemoveStaleClaimResult.Mismatch(observed)
        tracker.claim(REF, INSTANCE.value()) >> new ClaimResult.Held('gnomish-live-x2')
        def confirmation = { r, h, a ->
            TakeoverConfirmation.Decision.CONFIRMED
        } as TakeoverConfirmation
        def disposition = newTakeoverDisposition(confirmation, false)

        when:
        def result = disposition.dispose(order(trackerTask(new TrackerTaskState.Working('gnomish-dead-x1'))))

        then:
        result instanceof TakeResult.Skipped
        (result as TakeResult.Skipped).reason().contains('gnomish-live-x2')
    }

    // Parked task is refused — every ParkReason names the reason and a return path,
    // without inventing report content (the port has no "read current report" op).
    def "AwaitingHuman(ESCALATION) refuses naming the reason and the reply-and-return path"() {
        given:
        def disposition = newDisposition()

        when:
        def result = disposition.dispose(order(trackerTask(new TrackerTaskState.AwaitingHuman(ParkReason.ESCALATION))))

        then:
        result instanceof TakeResult.Skipped
        def reason = (result as TakeResult.Skipped).reason()
        reason.contains('ESCALATION')
        reason.forLog().toLowerCase().contains('reply')
        reason.forLog().toLowerCase().contains('ready')
        0 * tracker.claim(*_)
    }

    def "AwaitingHuman(CHECKPOINT) refuses naming the reason and the return-to-ready path"() {
        given:
        def disposition = newDisposition()

        when:
        def result = disposition.dispose(order(trackerTask(new TrackerTaskState.AwaitingHuman(ParkReason.CHECKPOINT))))

        then:
        result instanceof TakeResult.Skipped
        def reason = (result as TakeResult.Skipped).reason()
        reason.contains('CHECKPOINT')
        reason.forLog().toLowerCase().contains('ready')
        0 * tracker.claim(*_)
    }

    def "AwaitingHuman(INFRA) refuses naming the reason and the fix-and-return path"() {
        given:
        def disposition = newDisposition()

        when:
        def result = disposition.dispose(order(trackerTask(new TrackerTaskState.AwaitingHuman(ParkReason.INFRA))))

        then:
        result instanceof TakeResult.Skipped
        def reason = (result as TakeResult.Skipped).reason()
        reason.contains('INFRA')
        reason.forLog().toLowerCase().contains('fix')
        0 * tracker.claim(*_)
    }

    // Finished task is skipped — reports "already done", no resume, no tracker mutation.
    // Scenario: tracker/tracker-take / Finished task is skipped
    // Scenario: tracker/tracker-take / Full delivery
    def "Finished is skipped as already done, no tracker mutation"() {
        given:
        def disposition = newDisposition()

        when:
        def result = disposition.dispose(order(trackerTask(new TrackerTaskState.Finished())))

        then:
        result instanceof TakeResult.Skipped
        (result as TakeResult.Skipped).reason().forLog().toLowerCase().contains('already done')
        0 * tracker.claim(*_)
        0 * tracker.finish(*_)
    }

    // FR4 of fix-terminal-receipt-convergence: the finish landed on the tracker but the cleanup
    // commit did not (a kill between the two). `take <ref>` on the finished task converges the
    // branch without a claim — the cleanup commit, the worktree gone — still reports it done, and
    // a second take writes nothing (NFR-R1).
    // Scenario: tracker/tracker-take / A finished task's cleanup converges without a claim
    def "Finished with a delivered branch still owing its cleanup lands the cleanup without a claim, once"() {
        given: 'a delivered branch whose cleanup commit never landed'
        def taskId = 'PROJ-6'
        repository().createTask(context(taskId), TaskStart.commit(cloneDir, resumableBaseRef()), TaskStart.pin(resumableBaseRef(), BaseRule.LOCAL_HEAD), StartStates.at('build'))
        def state = StartStates.at('build')
        persistOneRound(taskId, state)
        repository().apply(taskId, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Completed(state, FinalContextFixture.ANY)), TrackerWrite.OWED))
        def tipBefore = gitOutput(cloneDir, 'rev-parse', "gnomish/${taskId}")
        def disposition = newDisposition()
        def finished = trackerTask(new TrackerTaskState.Finished(), true, taskId)

        when:
        def result = disposition.dispose(order(finished))

        then: 'reported as done, with no claim and no tracker write'
        result instanceof TakeResult.Skipped
        (result as TakeResult.Skipped).reason().forLog().contains('already done')
        0 * tracker._

        and: 'the cleanup commit is the one commit added, and the tip carries no envelope'
        gitOutput(cloneDir, 'rev-parse', "gnomish/${taskId}^") == tipBefore
        gitOutput(cloneDir, 'ls-tree', "gnomish/${taskId}", '--', '.gnomish-task') == ''

        and: 'the worktree is gone'
        !Files.exists(expectedWorktree(taskId))

        when: 'the finished task is taken again'
        def tipAfter = gitOutput(cloneDir, 'rev-parse', "gnomish/${taskId}")
        disposition.dispose(order(finished))

        then: 'nothing is written'
        gitOutput(cloneDir, 'rev-parse', "gnomish/${taskId}") == tipAfter
        0 * tracker._
    }

    // Ready but finished (a human reopened a previously-finished task) refuses the
    // mandate rather than claiming it — the decline protocol runs instead (FR5 of
    // enforce-finish-terminality).
    // Scenario: tracker/tracker-take / Reopened finished task is declined, not worked
    def "Ready but finished refuses the mandate, declines, and does not claim"() {
        given:
        def disposition = newDisposition()

        when:
        def result = disposition.dispose(order(trackerTask(new TrackerTaskState.Ready(), true)))

        then:
        result instanceof TakeResult.Skipped
        (result as TakeResult.Skipped).reason().forLog().toLowerCase().contains('already finished')
        1 * tracker.declineFinished(REF, _)
        0 * tracker.claim(*_)
    }

    // Asymmetry with the best-effort feed sweep (FinishedDecline swallows and logs): the explicit
    // take mandate declines LOUDLY — a declineFinished failure on this path is not caught, it
    // propagates so the operator sees a hard failure of the mandate rather than a silent skip.
    def "Ready but finished propagates a declineFinished failure instead of swallowing it"() {
        given:
        def disposition = newDisposition()
        tracker.declineFinished(REF, _) >> {
            throw new RuntimeException('tracker down')
        }

        when:
        disposition.dispose(order(trackerTask(new TrackerTaskState.Ready(), true)))

        then:
        thrown(RuntimeException)
        0 * tracker.claim(*_)
    }

    // Gone (closed or nonexistent) is skipped with a clear error, no tracker mutation.
    // Scenario: tracker/tracker-take / Closed or nonexistent task is skipped
    def "Gone is skipped with a clear closed-or-nonexistent error, no tracker mutation"() {
        given:
        def disposition = newDisposition()

        when:
        def result = disposition.dispose(order(trackerTask(new TrackerTaskState.Gone())))

        then:
        result instanceof TakeResult.Skipped
        def reason = (result as TakeResult.Skipped).reason().forLog().toLowerCase()
        reason.contains('closed') || reason.contains('exist')
        0 * tracker.claim(*_)
    }
}
