package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.git.TaskWorktreePath
import com.github.oinsio.gnomish.app.lease.ClaimBeat
import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.lease.ClaimLossFlag
import com.github.oinsio.gnomish.app.port.git.BaseRefGit
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.git.BaseRefreshOutcome
import com.github.oinsio.gnomish.app.port.git.BranchAdoption
import com.github.oinsio.gnomish.app.port.git.BranchLocation
import com.github.oinsio.gnomish.app.port.git.GitTaskRepositoryException
import com.github.oinsio.gnomish.app.port.git.HostGitRounds
import com.github.oinsio.gnomish.app.port.git.OriginContact
import com.github.oinsio.gnomish.app.port.git.TaskBranchGit
import com.github.oinsio.gnomish.app.port.git.TaskGit
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleStore
import com.github.oinsio.gnomish.app.port.git.TaskStoreGit
import com.github.oinsio.gnomish.app.port.git.TaskWorktreeGit
import com.github.oinsio.gnomish.app.port.git.WorktreeSalvager
import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.ClaimResult
import com.github.oinsio.gnomish.app.port.tracker.Designator
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.app.port.tracker.TaskDesignators
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.TaskSnapshot
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.port.tracker.TrackerTask
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.app.serve.TaskEnvironmentDisposal
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.domain.engine.EngineEvent
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RunState
import com.github.oinsio.gnomish.domain.engine.UsageCost
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryAttemptPersistence
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedExecutor
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.status.PickupBaseline
import com.github.oinsio.gnomish.status.PickupHolder
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR9, FR10, FR14 (design D3, D16) of add-tracker-port and FR1 of add-claim-heartbeat: the claim
 * choke point every take path goes through. Four facts belong to it and nowhere else — a lost
 * claim race refuses naming the holder; a held claim routes on whether the task already has a
 * branch (fresh claim vs resume); the instance heartbeat is registered the instant a claim is held
 * and unregistered however the run ends; and an uncaught crash of a CLAIMED run funnels into the
 * abort protocol while deliberate exit-code control flow is rethrown unchanged.
 *
 * <p>Driven through ports only (design D13(c) of split-into-modules): the tracker and the three
 * git ports are scripted, and each scenario stops the routed-to path at its first port call, which
 * is what makes "which way did it route" observable without a working copy or a real engine run.
 *
 * <p>Added by task 8.7 of split-into-modules.
 */
class TakeClaimAndWorkSpec extends Specification implements RunChainFakes {

    /** The totals an earlier pickup of the task in this process started from. */
    private static final UsageSnapshot STALE = new UsageSnapshot([:], UsageCost.NONE, 7, null)

    @TempDir
    Path tempDir

    RegisteredClone registeredClone

    private Path worktree = Path.of('/tmp/gnomish-worktrees/PROJ-1')

    def setup() {
        registeredClone = RegisteredCloneFixture.unregistered(tempDir.resolve('home'), CLONE_DIR)
        // DirectoryWorkspace refuses a path that is not an existing directory, so the worktree a
        // completing run resolves to is materialized here — standing in for `git worktree add`.
        Files.createDirectories(TaskWorktreePath.resolve(registeredClone, 'PROJ-1'))
    }

    /** Records the register/unregister the heartbeat lifecycle is anchored on. */
    private static class RecordingBeat implements ClaimBeat {
        List<String> events = []

        @Override
        void register(TaskRef ref, ClaimEpoch epoch) {
            events << "register:${ref.id()}@${epoch.token()}".toString()
        }

        @Override
        void unregister(TaskRef ref) {
            events << "unregister:${ref.id()}".toString()
        }

        @Override
        Optional<ClaimEpoch> epochOf(TaskRef ref) {
            Optional.empty()
        }
    }

    /** The book a wrapped tracker leaves after claiming {@code REF} under epoch 1. */
    private static ClaimEpochBook heldBook() {
        def book = new ClaimEpochBook()
        book.issued(REF.id(), new ClaimEpoch(1))
        book
    }

    private TakeResult claim(TakeClaimAndWork subject, Tracker tracker) {
        subject.claimAndWork(takeOrder(readyTask(), tracker))
    }

    /** The same call, but on a pipeline the scripted engine really runs to completion. */
    private TakeResult claimAndRun(TakeClaimAndWork subject, Tracker tracker) {
        subject.claimAndWork(takeOrder(readyTask(), tracker, runOrder(completingPipeline())))
    }

    /** The branch ports of a task that has no branch yet — every fresh-claim scenario's input. */
    private TaskBranchGit freshBranches() {
        Stub(TaskBranchGit) {
            locate(_, _) >> new BranchLocation.NotFound()
            adopt(_, _, _) >> { Path clone, String taskId, BranchLocation location ->
                new BranchAdoption.AlreadyLocal(taskId)
            }
            classifyShape(_, _) >> new BranchShape.Bare()
        }
    }

    /** A base-ref port whose configured refresh origin cannot be reached. */
    private BaseRefGit unavailableBaseRefGit() {
        Stub(BaseRefGit) {
            refresh(_, _) >> new BaseRefreshOutcome.Unavailable(UntrustedText.subprocess('connection timed out'))
        }
    }

    // FR9, UX2: losing the claim race is a refusal, not a failure — it names the holder and stops
    // before anything touches git, because a task we do not hold is not ours to work on.
    def "refuses a lost claim race, naming the holder, without reaching git"() {
        given:
        def branches = Mock(TaskBranchGit)
        def tracker = Stub(Tracker) {
            claim(_, _) >> new ClaimResult.Held('gnomish-other-99xxyy')
        }
        def beat = new RecordingBeat()

        when:
        def result = claim(claimAndWork(new TaskGit(Stub(TaskStoreGit), branches, Stub(TaskWorktreeGit), heldBook()),
                tracker, Stub(RunAssembly) {
                    timeEquipment() >> VirtualTimeEquipment.create()
                }, beat), tracker)

        then:
        result instanceof TakeResult.Skipped
        result.reason().contains('gnomish-other-99xxyy')

        and: 'no branch was ever located — the routing never happened'
        0 * branches._

        and: 'and no claim was held, so the heartbeat never beat for this ref (FR1)'
        beat.events.isEmpty()
    }

    // FR9, D3: a held claim with NO branch for this taskId is a FRESH claim — the branch/worktree
    // are created for the first time. Stopped here at createTask, whose failure on a fresh run is
    // remapped to a usage error (FR7 of add-git-workflow), which is what identifies the route.
    // Scenario: tracker/tracker-take / Confirmed-missing ref routes fresh
    def "routes a held claim with no branch to the fresh-claim path"() {
        given:
        def tracker = Stub(Tracker) {
            claim(_, _) >> new ClaimResult.Acquired(new ClaimEpoch(1))
        }
        def store = Stub(TaskStoreGit) {
            taskRepository(_) >> Stub(TaskLifecycleStore) {
                createTask(_, _, _, _) >> {
                    throw new GitTaskRepositoryException('PROJ-1', TaskLifecycleEvent.STARTED, 'branch exists', UntrustedText.factory('x'))
                }
            }
        }
        def branches = freshBranches()

        and:
        def git = new TaskGit(
                store, branches, Stub(TaskWorktreeGit), HostGitRounds.NONE, refreshingBaseRefGit(), new ClaimEpochBook())

        when:
        claim(claimAndWork(git, tracker, Stub(RunAssembly) {
            timeEquipment() >> VirtualTimeEquipment.create()
            bindTaskTier(_) >> boundTaskTier()
        }), tracker)

        then: 'the fresh-claim path ran and its own usage error propagates unchanged (D16: exit 2 is kept)'
        def ex = thrown(UsageException)
        ex.message.startsWith('could not start git-mode task')
    }

    // FR5, D3 of fix-untruthful-operator-reports: the pickup starts at the claim, before the router
    //     can start any engine run, so what an earlier pickup of the task left in this process is
    //     gone; a lost claim race starts no pickup and leaves the entry alone.
    def "starts the pickup of a held claim before routing it, and none on a lost race"() {
        given: 'an earlier pickup of the task in this process left its baseline'
        def pickups = new PickupHolder()
        pickups.onEvent(new EngineEvent.RunStarted(REF.id(), new Position.AtStage('build'), 7, STALE))
        def store = Stub(TaskStoreGit) {
            taskRepository(_) >> Stub(TaskLifecycleStore) {
                createTask(_, _, _, _) >> {
                    throw new GitTaskRepositoryException('PROJ-1', TaskLifecycleEvent.STARTED, 'branch exists', UntrustedText.factory('x'))
                }
            }
        }
        def git = new TaskGit(
                store, freshBranches(), Stub(TaskWorktreeGit), HostGitRounds.NONE, refreshingBaseRefGit(), new ClaimEpochBook())
        def assembly = Stub(RunAssembly) {
            timeEquipment() >> VirtualTimeEquipment.create()
            bindTaskTier(_) >> boundTaskTier()
        }
        def subject = claimAndWork(git, Stub(Tracker), assembly, ClaimBeat.NONE, new ClaimLossFlag(), CLONE,
                DEFAULT_TRUSTED_BASE, pickups)

        when: 'a claim is lost to another instance'
        claim(subject, Stub(Tracker) {
            claim(_, _) >> new ClaimResult.Held('gnomish-other-99xxyy')
        })

        then: 'no pickup started: the entry stands'
        pickups.baseline(REF.id(), UsageSnapshot.EMPTY) == new PickupBaseline(STALE)

        when: 'the claim is held, and the route stops before any engine run'
        claim(subject, Stub(Tracker) {
            claim(_, _) >> new ClaimResult.Acquired(new ClaimEpoch(1))
        })

        then: 'the pickup started: the task reads as one with no engine run in it'
        thrown(UsageException)
        pickups.baseline(REF.id(), UsageSnapshot.EMPTY) == PickupBaseline.noEngineRun(UsageSnapshot.EMPTY)
    }

    // FR9, D3: a held claim with an EXISTING branch is a resume — the disposition-resume chain
    // bootstraps the branch (ref-backend check, locate, materialize the worktree, reconcile) instead of
    // creating anything. Stopped at the task.json read, the bootstrap's last step.
    def "routes a held claim with an existing branch to the resume path"() {
        given:
        def tracker = Stub(Tracker) {
            claim(_, _) >> new ClaimResult.Acquired(new ClaimEpoch(1))
        }
        def branches = Stub(TaskBranchGit) {
            locate(_, _) >> new BranchLocation.Local('refs/heads/gnomish/PROJ-1')
            adopt(_, _, _) >> new BranchAdoption.AlreadyLocal('PROJ-1')
            classifyShape(_, _) >> new BranchShape.Run(new RunState.InProgress())
        }
        def worktrees = Mock(TaskWorktreeGit)
        def store = Stub(TaskStoreGit) {
            readRecordedTask(_, _) >> {
                throw new UsageException('stopped at the resume bootstrap')
            }
        }

        when:
        claim(claimAndWork(new TaskGit(store, branches, worktrees, new ClaimEpochBook()), tracker, Stub(RunAssembly) {
            timeEquipment() >> VirtualTimeEquipment.create()
        }), tracker)

        then: 'the existing branch was materialized and reconciled — never created'
        1 * worktrees.ensureWorktree(CLONE, new BranchAdoption.AlreadyLocal('PROJ-1')) >> worktree
        1 * worktrees.reconcile(worktree, 'PROJ-1', 'gnomish/PROJ-1')

        and:
        def ex = thrown(UsageException)
        ex.message == 'stopped at the resume bootstrap'
    }

    // FR15 of harden-task-branch-contract: a branch no automatic recovery can converge is NOT the
    // crash arm. The choke point routes the quarantine verdict to its own park, so the task stops
    // for a human on the FIRST classification with the diagnosis in the report — rather than
    // burning the recovery fuse one identical pickup at a time.
    def "FR15: a quarantined branch parks for a human instead of taking the crash arm"() {
        given:
        def tracker = Mock(Tracker)
        tracker.claim(_, _) >> new ClaimResult.Acquired(new ClaimEpoch(1))
        def branches = Stub(TaskBranchGit) {
            locate(_, _) >> new BranchLocation.Local('refs/heads/gnomish/PROJ-1')
            adopt(_, _, _) >> { Path clone, String taskId, BranchLocation location ->
                new BranchAdoption.AlreadyLocal(taskId)
            }
            classifyShape(_, _) >> new BranchShape.Corrupt('task.json: bad json')
        }

        when:
        def result = claim(claimAndWork(new TaskGit(Stub(TaskStoreGit), branches, Stub(TaskWorktreeGit), new ClaimEpochBook()),
                tracker, Stub(RunAssembly) {
                    timeEquipment() >> VirtualTimeEquipment.create()
                }), tracker)

        then: 'the park carries the diagnosis, and no abort was recorded against the task'
        1 * tracker.park(REF, ParkReason.INFRA, {
            it.contains('corrupt content')
        })
        0 * tracker.recordAbort(*_)

        and:
        def parked = result as TakeResult.AwaitingHuman
        parked.reason() == ParkReason.INFRA
        parked.report().contains('corrupt content')
    }

    // FR1 of add-claim-heartbeat: the heartbeat is anchored at THIS choke point — registered the
    // instant the claim is held and unregistered in a finally, so it stops at any terminal result,
    // exception or crash-abort. A path that never holds a claim never beats (first scenario above).
    def "registers the heartbeat on a held claim and unregisters it however the run ends"() {
        given:
        def tracker = Stub(Tracker) {
            claim(_, _) >> new ClaimResult.Acquired(new ClaimEpoch(1))
        }
        def branches = Stub(TaskBranchGit) {
            classifyShape(_, _) >> {
                throw new UsageException('stopped right after the claim')
            }
        }
        def beat = new RecordingBeat()

        when:
        claim(claimAndWork(new TaskGit(Stub(TaskStoreGit), branches, Stub(TaskWorktreeGit), heldBook()),
                tracker, Stub(RunAssembly) {
                    timeEquipment() >> VirtualTimeEquipment.create()
                }, beat), tracker)

        then: 'FR13 of harden-verification-integrity: registered under the epoch the book recorded'
        thrown(UsageException)
        beat.events == [
            "register:${REF.id()}@1".toString(),
            "unregister:${REF.id()}".toString()
        ]
    }

    // FR13 of harden-verification-integrity (D16): the epoch a beat writes under is the book's,
    // read at the claim. A book with no entry (a tracker not wrapped by EpochRecordingTracker, a
    // claimless fixture) leaves the claim with no tenure to beat under, so nothing is registered.
    def "registers no beat for a claim whose tenure the book never recorded"() {
        given:
        def tracker = Stub(Tracker) {
            claim(_, _) >> new ClaimResult.Acquired(new ClaimEpoch(1))
        }
        def branches = Stub(TaskBranchGit) {
            classifyShape(_, _) >> {
                throw new UsageException('stopped right after the claim')
            }
        }
        def beat = new RecordingBeat()

        when:
        claim(claimAndWork(new TaskGit(Stub(TaskStoreGit), branches, Stub(TaskWorktreeGit), new ClaimEpochBook()),
                tracker, Stub(RunAssembly) {
                    timeEquipment() >> VirtualTimeEquipment.create()
                }, beat), tracker)

        then:
        thrown(UsageException)
        beat.events == [
            "unregister:${REF.id()}".toString()
        ]
    }

    // FR13 of harden-task-branch-contract: the tenure ends at this same choke point, not at the
    // terminal tracker write — the receipt and cleanup commits behind a confirmed park/finish still
    // have to carry the epoch. Past this finally nothing more is written under the claim, so the
    // book is emptied here however the run ends.
    def "forgets the tenure when the run scope ends, however it ends"() {
        given:
        def tracker = Stub(Tracker) {
            claim(_, _) >> new ClaimResult.Acquired(new ClaimEpoch(1))
        }
        def branches = Stub(TaskBranchGit) {
            classifyShape(_, _) >> {
                throw new UsageException('stopped right after the claim')
            }
        }
        def book = new ClaimEpochBook()
        book.issued(REF.id(), new ClaimEpoch(1))

        when:
        claim(claimAndWork(new TaskGit(Stub(TaskStoreGit), branches, Stub(TaskWorktreeGit), book),
                tracker, Stub(RunAssembly) {
                    timeEquipment() >> VirtualTimeEquipment.create()
                }, ClaimBeat.NONE, new ClaimLossFlag(), CLONE), tracker)

        then:
        thrown(UsageException)
        book.epochFor(REF.id()).isEmpty()
    }

    // FR13, D16 of harden-verification-integrity: the run ends its own tenure, by the epoch it read
    //     at the claim — a later tenure of the same task the book holds by the finally stays.
    def "ends only its own tenure, leaving a later tenure of the same task recorded"() {
        given:
        def tracker = Stub(Tracker) {
            claim(_, _) >> new ClaimResult.Acquired(new ClaimEpoch(1))
        }
        def book = new ClaimEpochBook()
        book.issued(REF.id(), new ClaimEpoch(1))
        def branches = Stub(TaskBranchGit) {
            classifyShape(_, _) >> {
                book.issued(REF.id(), new ClaimEpoch(2))
                throw new UsageException('a later tenure was issued while this run was live')
            }
        }

        when:
        claim(claimAndWork(new TaskGit(Stub(TaskStoreGit), branches, Stub(TaskWorktreeGit), book),
                tracker, Stub(RunAssembly) {
                    timeEquipment() >> VirtualTimeEquipment.create()
                }, ClaimBeat.NONE, new ClaimLossFlag(), CLONE), tracker)

        then:
        thrown(UsageException)
        book.epochFor(REF.id()) == Optional.of(new ClaimEpoch(2))
    }

    // FR14, D16 "Runner crash is an abort": an uncaught RuntimeException of a run whose claim we
    // HOLD is not a bare failure — it runs the best-effort abort protocol against the tracker, so
    // the task never stays stuck Working behind a dead runner.
    // Scenario: tracker/tracker-take / Runner crash is an abort
    def "funnels an uncaught crash of a claimed run into the abort protocol"() {
        given:
        def tracker = Mock(Tracker)
        def branches = Stub(TaskBranchGit) {
            classifyShape(_, _) >> {
                throw new IllegalStateException('the runner blew up')
            }
        }
        def beat = new RecordingBeat()

        when:
        def result = claim(claimAndWork(new TaskGit(Stub(TaskStoreGit), branches, Stub(TaskWorktreeGit), heldBook()),
                tracker, Stub(RunAssembly) {
                    timeEquipment() >> VirtualTimeEquipment.create()
                }, beat), tracker)

        then:
        1 * tracker.claim(_, _) >> new ClaimResult.Acquired(new ClaimEpoch(1))
        1 * tracker.recordAbort(REF, _)

        and: 'the crash is reported as an abort result, not rethrown as a bare exception'
        noExceptionThrown()
        result instanceof TakeResult.Aborted

        and: 'and the beat still stopped'
        beat.events.last() == "unregister:${REF.id()}"
    }

    // FR9 of add-base-ref-resolution: a base-resolution failure classified at the fresh-claim step
    // is caught THERE and turned into a plain park/release — it never reaches this choke point's
    // own crash-abort arm, even when the classification's own best-effort tracker write throws.
    // Distinct from the crash-abort scenario above: that one drives a genuinely uncaught exception
    // through `dispatchAfterClaim`'s catch(RuntimeException); this one proves a base-resolution
    // failure never gets there in the first place, by making the tracker write it DOES make throw
    // and asserting recordAbort is still never invoked.
    def "FR9: an underdetermined base parks through a throwing tracker without reaching the abort protocol"() {
        given:
        def tracker = Mock(Tracker)
        def branches = freshBranches()
        def git = new TaskGit(Stub(TaskStoreGit), branches, Stub(TaskWorktreeGit),
                HostGitRounds.NONE, Stub(BaseRefGit), new ClaimEpochBook())
        // A conflicting designator (two values named for the same base) is Underdetermined before
        // any refresh is even attempted — the same shape FreshClaimBaseBindingSpec drives at the
        // unit level, here driven through the real claim/dispatch stack.
        def conflictingTask = new TrackerTask(REF, new TaskSnapshot('PROJ-1', UntrustedText.tracker('title'), UntrustedText.tracker('body')),
                new TrackerTaskState.Ready(), AbortFacts.none(), false,
                TaskDesignators.of('base', Designator.conflict(['a', 'b'])))

        when:
        def result = claimAndWork(git, tracker, Stub(RunAssembly) {
            timeEquipment() >> VirtualTimeEquipment.create()
        }).claimAndWork(takeOrder(conflictingTask, tracker))

        then:
        1 * tracker.claim(_, _) >> new ClaimResult.Acquired(new ClaimEpoch(1))
        1 * tracker.park(REF, ParkReason.INFRA, _) >> {
            throw new RuntimeException('tracker unreachable')
        }

        and: 'the crash-abort arm was never reached, even though the best-effort park itself threw'
        0 * tracker.recordAbort(*_)
        noExceptionThrown()
        result instanceof TakeResult.AwaitingHuman
        (result as TakeResult.AwaitingHuman).reason() == ParkReason.INFRA
    }

    // FR9 of add-base-ref-resolution: the release twin of the scenario above — an unreachable
    // (but configured) refresh origin is a release, not a park, and it too stays inside the
    // fresh-claim step's own protocol when the tracker write it makes throws.
    // Scenario: git/git-task-persistence / Unreachable remote creates no branch
    // Scenario: tracker/tracker-take / The outage is classified at the fresh claim, not aborted
    def "FR9: an unreachable base-refresh origin releases through a throwing tracker without reaching the abort protocol"() {
        given:
        def tracker = Mock(Tracker)
        def git = new TaskGit(Stub(TaskStoreGit), freshBranches(), Stub(TaskWorktreeGit),
                HostGitRounds.NONE, unavailableBaseRefGit(), new ClaimEpochBook())

        when:
        def result = claim(claimAndWork(git, tracker, Stub(RunAssembly) {
            timeEquipment() >> VirtualTimeEquipment.create()
        }), tracker)

        then:
        1 * tracker.claim(_, _) >> new ClaimResult.Acquired(new ClaimEpoch(1))
        1 * tracker.release(REF) >> {
            throw new RuntimeException('tracker unreachable')
        }

        and: 'the crash-abort arm was never reached, even though the best-effort release itself threw'
        0 * tracker.recordAbort(*_)
        noExceptionThrown()
        result instanceof TakeResult.InfrastructureUnavailable
    }

    // FR9, M4 of add-base-ref-resolution: the release is plain — no abort marker, no comment — so a
    // task's abort-backoff accounting is untouched by an infrastructure release. Seeded with two
    // prior aborts on record; the mock-interaction proof is what carries it — recordAbort and
    // postNote are never called, and the facts are never even re-read.
    // Scenario: tracker/tracker-take / Dead remote returns the task to the pool
    // Scenario: tracker/tracker-take / Release leaves the abort accounting untouched
    // Scenario: tracker/tracker-take / Released-on-outage exit
    def "FR9: a base-refresh release touches neither the abort facts nor posts a comment"() {
        given:
        def tracker = Mock(Tracker)
        def facts = new AbortFacts(2, Instant.parse('2026-07-24T09:00:00Z'))
        def taskWithAborts = new TrackerTask(REF, new TaskSnapshot('PROJ-1', UntrustedText.tracker('title'), UntrustedText.tracker('body')),
                new TrackerTaskState.Ready(), facts, false)
        def git = new TaskGit(Stub(TaskStoreGit), freshBranches(), Stub(TaskWorktreeGit),
                HostGitRounds.NONE, unavailableBaseRefGit(), new ClaimEpochBook())
        def subject = claimAndWork(git, tracker, Stub(RunAssembly) {
            timeEquipment() >> VirtualTimeEquipment.create()
        })

        when:
        def result = subject.claimAndWork(takeOrder(taskWithAborts, tracker))

        then:
        1 * tracker.claim(_, _) >> new ClaimResult.Acquired(new ClaimEpoch(1))
        1 * tracker.release(REF)
        result instanceof TakeResult.InfrastructureUnavailable

        and: 'no abort marker and no comment were posted for the released claim'
        0 * tracker.recordAbort(*_)
        0 * tracker.postNote(*_)
        0 * tracker.park(*_)

        and: 'the abort facts on record are untouched — the release neither re-reads nor rewrites them'
        0 * tracker.fetchTask(_)
    }

    // FR9, M4 of add-base-ref-resolution: once the configured remote recovers, a later take on the
    // same task succeeds instead of releasing again — the outage was transient, not a permanent
    // refusal of the task. Follows the shape of "returns the fresh-claim path's own terminal
    // result": the SAME subject drives claimAndWork twice, stopped this time at a Stub(BaseRefGit)
    // whose refresh answers Unavailable then Refreshed in sequence.
    // Scenario: tracker/tracker-take / Dead remote returns the task to the pool
    def "FR9: a later take succeeds once the fake remote recovers from a prior release"() {
        given:
        def tracker = Mock(Tracker)
        def lifecycleStore = Mock(TaskLifecycleStore)
        def store = Stub(TaskStoreGit) {
            taskRepository(_) >> lifecycleStore
            attemptPersistence(_, _, _) >> new InMemoryAttemptPersistence()
            readRecordedTask(_, _) >> Optional.of(LoadedBranchFixtures.documents(freshRecord(), StartStates.at('build')))
        }
        def branches = freshBranches()
        def recoveringBaseRefGit = Stub(BaseRefGit) {
            refresh(_, _) >>> [
                new BaseRefreshOutcome.Unavailable(UntrustedText.subprocess('connection timed out')),
                new BaseRefreshOutcome.Refreshed('main', 'c0ffee', BaseRefKind.BRANCH, OriginContact.CONTACTED),
            ]
        }
        def git = new TaskGit(store, branches, Stub(TaskWorktreeGit),
                HostGitRounds.NONE, recoveringBaseRefGit, new ClaimEpochBook())
        def beat = new RecordingBeat()
        def subject = claimAndWork(git,
                tracker, assemblyRunning(new ScriptedExecutor([completedRound()])), beat,
                new ClaimLossFlag(), registeredClone)

        when: 'the first take hits the still-down remote and releases the claim'
        def first = subject.claimAndWork(takeOrder(readyTask(), tracker, runOrder(completingPipeline())))

        then:
        1 * tracker.claim(_, _) >> new ClaimResult.Acquired(new ClaimEpoch(1))
        1 * tracker.release(REF)
        first instanceof TakeResult.InfrastructureUnavailable
        0 * lifecycleStore.createTask(_, _, _, _)

        when: 'a later take on the recovered remote reaches the fresh-claim path and delivers'
        def second = subject.claimAndWork(takeOrder(readyTask(), tracker, runOrder(completingPipeline())))

        then:
        1 * tracker.claim(_, _) >> new ClaimResult.Acquired(new ClaimEpoch(2))
        1 * lifecycleStore.createTask(_, _, _, _)
        tracker.fetchTask(_) >> heldByUs()
        1 * tracker.finish(REF, _)
        second instanceof TakeResult.Delivered
    }

    // FR9, D16: a deliberate, dedicated-exit-code failure of a CLAIMED run is rethrown after a
    // best-effort release; the arm itself is pinned in ClaimedRunFailureDispatchSpec. Here: the
    // choke point really hands such a failure of the routed work to that arm.
    def "hands a deliberate failure of the claimed run to the release-and-rethrow arm"() {
        given:
        def tracker = Mock(Tracker)
        def branches = Stub(TaskBranchGit) {
            classifyShape(_, _) >> {
                throw new UsageException('unmet container prerequisite')
            }
        }

        when:
        claim(claimAndWork(new TaskGit(Stub(TaskStoreGit), branches, Stub(TaskWorktreeGit), new ClaimEpochBook()),
                tracker, Stub(RunAssembly) {
                    timeEquipment() >> VirtualTimeEquipment.create()
                }), tracker)

        then:
        1 * tracker.claim(_, _) >> new ClaimResult.Acquired(new ClaimEpoch(1))
        1 * tracker.release(REF)
        0 * tracker.recordAbort(_, _)

        and:
        def ex = thrown(UsageException)
        ex.message == 'unmet container prerequisite'
    }

    // FR9, D3: the fresh route, followed all the way to its terminal result — the claim choke point
    // hands back what the routed-to path produced, unchanged. Without this, the routing scenarios
    // above only prove which way the run went, not that its result is the one returned.
    def "returns the fresh-claim path's own terminal result"() {
        given:
        def tracker = Mock(Tracker)
        def lifecycleStore = Mock(TaskLifecycleStore)
        def store = Stub(TaskStoreGit) {
            taskRepository(_) >> lifecycleStore
            attemptPersistence(_, _, _) >> new InMemoryAttemptPersistence()
            readRecordedTask(_, _) >> Optional.of(LoadedBranchFixtures.documents(freshRecord(), StartStates.at('build')))
        }
        def branches = freshBranches()
        def beat = new RecordingBeat()
        def git = new TaskGit(
                store, branches, Stub(TaskWorktreeGit), HostGitRounds.NONE, refreshingBaseRefGit(), heldBook())

        when:
        def result = claimAndRun(claimAndWork(git,
                tracker, assemblyRunning(new ScriptedExecutor([completedRound()])), beat,
                new ClaimLossFlag(), registeredClone), tracker)

        then:
        1 * tracker.claim(_, _) >> new ClaimResult.Acquired(new ClaimEpoch(1))
        tracker.fetchTask(_) >> heldByUs()
        1 * tracker.finish(REF, _)

        and: 'the engine\'s delivery is what the choke point returns'
        result instanceof TakeResult.Delivered

        and: 'and the beat framed the whole run'
        beat.events == [
            "register:${REF.id()}@1".toString(),
            "unregister:${REF.id()}".toString()
        ]
    }

    // FR9, D3: the resume route, likewise followed to its terminal result. The existing branch is
    // bootstrapped — hooks neutralized, worktree materialized, reconciled — and the run resumes
    // from the recorded state instead of creating anything.
    def "returns the resume path's own terminal result, bootstrapping the existing branch first"() {
        given:
        def tracker = Mock(Tracker)
        def lifecycleStore = Mock(TaskLifecycleStore)
        def branches = Mock(TaskBranchGit)
        def worktrees = Mock(TaskWorktreeGit)
        def resumedWorktree = tempDir.resolve('worktrees').resolve('resumed')
        Files.createDirectories(resumedWorktree)
        def store = Stub(TaskStoreGit) {
            taskRepository(_) >> lifecycleStore
            attemptPersistence(_, _, _) >> new InMemoryAttemptPersistence()
            readRecordedTask(_, _) >> Optional.of(LoadedBranchFixtures.documents(freshRecord(), StartStates.at('build')))
            readRecordedState(_, _) >> Optional.of(StartStates.at('build'))
        }
        // FR12, D13 of add-base-ref-resolution: resume always resolves its pinned base ref now, so
        // this port-fake chain needs a working BaseRefGit rather than BaseRefGit.UNWIRED.
        def baseRefGit = resumingBaseRefGit()
        def git = new TaskGit(store, branches, worktrees, HostGitRounds.NONE, baseRefGit, new ClaimEpochBook())

        when:
        def result = claimAndRun(claimAndWork(git, tracker,
                assemblyRunning(new ScriptedExecutor([completedRound()])), ClaimBeat.NONE,
                new ClaimLossFlag(), registeredClone), tracker)

        then: 'the branch is located and bootstrapped, never created'
        1 * tracker.claim(_, _) >> new ClaimResult.Acquired(new ClaimEpoch(1))
        1 * branches.requireRefFormat(CLONE_DIR)
        // The routing decision is one classification (FR2 of harden-task-branch-contract); the
        // resume bootstrap then locates the ref it materializes the worktree from. The second read
        // is the foreign-range gate after the reconcile (FR23 of harden-verification-integrity,
        // D28 rule 2); the third is the completion's delivered cleanup classifying the tip it
        // cleans (FR4 of fix-terminal-receipt-convergence).
        3 * branches.classifyShape(CLONE_DIR, 'PROJ-1') >>> [
            new BranchShape.Run(new RunState.InProgress()),
            new BranchShape.Run(new RunState.InProgress()),
            new BranchShape.Run(new RunState.CompletedUncleaned())
        ]
        1 * branches.locate(CLONE_DIR, 'PROJ-1') >> new BranchLocation.Local('refs/heads/gnomish/PROJ-1')
        // FR8 of fix-terminal-receipt-convergence: the bootstrap adopts over that location before
        // the worktree, which is handed the owner's answer.
        1 * branches.adopt(CLONE_DIR, 'PROJ-1', new BranchLocation.Local('refs/heads/gnomish/PROJ-1')) >>
                new BranchAdoption.AlreadyLocal('PROJ-1')
        1 * worktrees.ensureWorktree(registeredClone, new BranchAdoption.AlreadyLocal('PROJ-1')) >> resumedWorktree
        1 * worktrees.reconcile(resumedWorktree, 'PROJ-1', 'gnomish/PROJ-1')
        0 * lifecycleStore.createTask(_, _, _, _)

        and: 'the resume checks the working copy for leftovers of the interrupted attempt'
        worktrees.salvage(resumedWorktree) >> Stub(WorktreeSalvager)
        worktrees.interruptedVerification(resumedWorktree, _) >> Optional.empty()

        and:
        tracker.fetchTask(_) >> heldByUs()
        1 * tracker.finish(REF, _)
        result instanceof TakeResult.Delivered

        and: 'the delivered branch is cleaned behind the finish'
        worktrees.environmentDisposal(registeredClone) >> Stub(TaskEnvironmentDisposal)
        1 * lifecycleStore.finishCleanup('PROJ-1')
    }
}
