package com.github.oinsio.gnomish.app

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTracker
import com.github.oinsio.gnomish.app.condition.ConditionFixtures
import com.github.oinsio.gnomish.app.condition.ProviderConditionView
import com.github.oinsio.gnomish.app.condition.ProviderHoldTexts
import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.port.git.BranchLocation
import com.github.oinsio.gnomish.app.port.git.HostGitRounds
import com.github.oinsio.gnomish.app.port.git.TaskBranchGit
import com.github.oinsio.gnomish.app.port.git.TaskGit
import com.github.oinsio.gnomish.app.port.git.TaskStoreGit
import com.github.oinsio.gnomish.app.port.git.TaskWorktreeGit
import com.github.oinsio.gnomish.app.port.run.ProviderHoldLine
import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.ClaimFacts
import com.github.oinsio.gnomish.app.port.tracker.ClaimResult
import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.app.port.tracker.OpenTask
import com.github.oinsio.gnomish.app.port.tracker.ReadyTask
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.app.take.FeedSelection
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.status.AnchorLog
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import java.time.ZoneOffset
import spock.lang.Specification

/**
 * FR10, NFR-C1 of add-tracker-port and FR6, D2, D5 of add-factory-serve: bare mode's claim walk.
 * Given the feed's ready queue it picks claim candidates, walks them in order, and stops at the
 * FIRST one it actually claims. Three distinct "nothing taken" endings have to stay distinguishable
 * to an operator, because they mean different things: a structurally empty queue, a queue held back
 * by the WIP limit, and a queue every entry of which was claimed by someone else mid-walk.
 *
 * <p>Driven through ports only (design D13(c) of split-into-modules): the tracker is scripted and
 * the claim chain's own git ports refuse every claim, so the walk's decisions are observable
 * without a working copy.
 *
 * <p>Added by task 8.7 of split-into-modules.
 */
class BareTakeClaimWalkSpec extends Specification implements RunChainFakes {

    private static final Duration BACKOFF_BASE = Duration.ofMinutes(1)
    private static final Duration BACKOFF_CAP = Duration.ofHours(1)

    /** The one renderer of a hold's texts, over a fixed zone so the lines read alike on every host. */
    private static final ProviderHoldTexts TEXTS = new ProviderHoldTexts(new ProviderHoldLine(ZoneOffset.UTC))

    /** No condition is open: nothing is held. */
    private final ProviderConditionView noConditions = FeedProviderConditions.emptyView()

    private Tracker tracker = Mock(Tracker)

    def setup() {
        // The per-candidate open-front re-check (design D5) reads the live queue on every candidate;
        // scenarios that are not about that gate keep it empty so it never blocks.
        tracker.listOpen() >> []
    }

    private static ReadyTask ready(String id, boolean returned = false) {
        new ReadyTask(new TaskRef(id), AbortFacts.none(), returned, false, UntrustedText.tracker('title'))
    }

    /** A walk over a claim chain whose git ports are never reached in these scenarios. */
    private BareTakeClaimWalk walk(int wipLimit = 10) {
        def git = new TaskGit(Stub(TaskStoreGit), Stub(TaskBranchGit) {
            locate(_, _) >> new BranchLocation.NotFound()
            classifyShape(_, _) >> new BranchShape.Bare()
        }, Stub(TaskWorktreeGit), new ClaimEpochBook())
        new BareTakeClaimWalk(claimAndWork(git, tracker, Stub(RunAssembly) {
            timeEquipment() >> VirtualTimeEquipment.create()
        }), 'taskId',
        new FeedSelection(BACKOFF_BASE, BACKOFF_CAP, wipLimit, new Random(1)), FIXED_CLOCK, TEXTS)
    }

    private TakeResult resolve(
            BareTakeClaimWalk subject, List<ReadyTask> readyTasks, int openFrontCount = 0, ProviderConditionView conditions = noConditions) {
        resolveBare(subject, readyTasks, openFrontCount, conditions).result()
    }

    private BareTakeResult resolveBare(
            BareTakeClaimWalk subject, List<ReadyTask> readyTasks, int openFrontCount = 0, ProviderConditionView conditions = noConditions) {
        subject.resolve(runOrder(), tracker, INSTANCE, readyTasks, openFrontCount, conditions)
    }

    // FR10, D2: an empty feed is an EmptyQueue — the daemon's "nothing to do, idle" signal, which
    // must not be confused with any of the blocked cases below.
    // F76: the no-op names its reason in one INFO line, since EmptyQueue itself carries none.
    def "reports an empty queue when the feed has nothing at all"() {
        given:
        def capture = LogCaptureSupport.attach(BareTakeClaimWalk, Level.INFO)

        when:
        def bare = resolveBare(walk(), [])

        then: 'FR5 of fix-untruthful-operator-reports: nothing was claimed, so no task travels back'
        bare.result() instanceof TakeResult.EmptyQueue
        bare.claimed().isEmpty()

        and: 'one INFO line names the reason: the ready queue is empty'
        capture.list*.level == [Level.INFO]
        capture.list*.formattedMessage == [
            'bare take: nothing eligible: the ready queue is empty'
        ]

        cleanup:
        capture?.detach()
    }

    // FR10, F76: every ready task is inside its abort backoff — the same EmptyQueue, but the INFO line
    // tells it apart from a structurally empty queue and counts the hidden tasks.
    def "reports an empty queue naming the backoff when every ready task is backed off"() {
        given:
        def capture = LogCaptureSupport.attach(BareTakeClaimWalk, Level.INFO)
        def backedOff = new AbortFacts(1, NOW - Duration.ofSeconds(30))

        when:
        def result = resolve(walk(), [
            new ReadyTask(new TaskRef('github:o/r#1'), backedOff, false, false, UntrustedText.tracker('t')),
            new ReadyTask(new TaskRef('github:o/r#2'), backedOff, true, false, UntrustedText.tracker('t'))
        ])

        then:
        result instanceof TakeResult.EmptyQueue
        capture.list*.level == [Level.INFO]
        capture.list*.formattedMessage == [
            'bare take: nothing eligible: every one of 2 ready task(s) is inside its abort backoff'
        ]

        and: 'nothing was claimed'
        0 * tracker.claim(_, _)

        cleanup:
        capture?.detach()
    }

    // FR6, D2: tasks exist and are backoff-eligible, but the open front is at the WIP limit, so none
    // may be STARTED. That is a deliberate hold, not an empty queue, and the message names both the
    // limit and how many tasks are waiting on it.
    def "reports the WIP limit, not an empty queue, when fresh tasks are held back by it"() {
        when:
        def result = resolve(walk(1), [
            ready('github:o/r#1'),
            ready('github:o/r#2')
        ], 1)

        then:
        result instanceof TakeResult.Skipped
        result.reason().contains('WIP limit reached: 1')
        result.reason().contains('2 fresh task(s) waiting')

        and: 'nothing was claimed'
        0 * tracker.claim(_, _)
    }

    // FR10, D5: the walk stops at the FIRST candidate it wins — a bare run takes one task per
    // invocation, so a second claim attempt after a successful one would be a second task started.
    // (The candidate ORDER is FeedPolicy's business, deliberately randomized, so this asserts the
    // count and the dispatched ref rather than which entry won.)
    def "stops at the first candidate it wins and dispatches that one"() {
        given: 'the claim chain is stopped at its first git call, so the dispatch is observable'
        def store = Stub(TaskStoreGit) {
            taskRepository(_) >> {
                throw new UsageException('dispatched')
            }
        }
        def git = new TaskGit(store, Stub(TaskBranchGit) {
            locate(_, _) >> new BranchLocation.NotFound()
            classifyShape(_, _) >> new BranchShape.Bare()
        }, Stub(TaskWorktreeGit), HostGitRounds.NONE, refreshingBaseRefGit(), new ClaimEpochBook())
        def subject = new BareTakeClaimWalk(
                claimAndWork(git, tracker, Stub(RunAssembly) {
                    timeEquipment() >> VirtualTimeEquipment.create()
                    bindTaskTier(_) >> boundTaskTier()
                }), 'taskId',
                new FeedSelection(BACKOFF_BASE, BACKOFF_CAP, 10, new Random(1)), FIXED_CLOCK, TEXTS)

        when:
        resolve(subject, [
            ready('github:o/r#1'),
            ready('github:o/r#2')
        ])

        then: 'exactly one claim was won, and only that task was dispatched'
        1 * tracker.claim(_, _) >> new ClaimResult.Acquired(new ClaimEpoch(1))
        1 * tracker.fetchTask(_) >> readyTask()
        thrown(UsageException)
    }

    // FR2 of harden-logging-observability, scenario "Claim is the first correlated line": the
    // second claim path emits the same anchor form the serve feed does, before it dispatches the
    // work — here observable because the dispatch is stopped at its first git call.
    // Scenario: observability/factory-logging / Claim is the first correlated line
    def "emits the claim anchor before dispatching the claimed task"() {
        given: 'the claim chain is stopped at its first git call, as above'
        def store = Stub(TaskStoreGit) {
            taskRepository(_) >> {
                throw new UsageException('dispatched')
            }
        }
        def git = new TaskGit(store, Stub(TaskBranchGit) {
            locate(_, _) >> new BranchLocation.NotFound()
            classifyShape(_, _) >> new BranchShape.Bare()
        }, Stub(TaskWorktreeGit), HostGitRounds.NONE, refreshingBaseRefGit(), new ClaimEpochBook())
        def subject = new BareTakeClaimWalk(
                claimAndWork(git, tracker, Stub(RunAssembly) {
                    timeEquipment() >> VirtualTimeEquipment.create()
                    bindTaskTier(_) >> boundTaskTier()
                }), 'taskId',
                new FeedSelection(BACKOFF_BASE, BACKOFF_CAP, 10, new Random(1)), FIXED_CLOCK, TEXTS)
        def capture = LogCaptureSupport.attach(AnchorLog)

        when:
        resolve(subject, [ready('github:o/r#1')])

        then:
        1 * tracker.claim(_, _) >> new ClaimResult.Acquired(new ClaimEpoch(1))
        1 * tracker.fetchTask(_) >> readyTask()
        thrown(UsageException)

        and: 'one anchor, in the shared form: a bare take fills its single slot'
        capture.list.size() == 1
        capture.list[0].level == Level.INFO
        capture.list[0].formattedMessage == 'claim acquired for task github:o/r#1: 0 of 1 slot(s) free'

        cleanup:
        capture.detach()
    }

    // FR10: losing a claim race is not the end of the walk — another instance winning one entry says
    // nothing about the next, so the walk tries the following candidate rather than giving up.
    def "falls through to the next candidate after losing a claim race"() {
        given:
        def store = Stub(TaskStoreGit) {
            taskRepository(_) >> {
                throw new UsageException('dispatched')
            }
        }
        def git = new TaskGit(store, Stub(TaskBranchGit) {
            locate(_, _) >> new BranchLocation.NotFound()
            classifyShape(_, _) >> new BranchShape.Bare()
        }, Stub(TaskWorktreeGit), HostGitRounds.NONE, refreshingBaseRefGit(), new ClaimEpochBook())
        def subject = new BareTakeClaimWalk(
                claimAndWork(git, tracker, Stub(RunAssembly) {
                    timeEquipment() >> VirtualTimeEquipment.create()
                    bindTaskTier(_) >> boundTaskTier()
                }), 'taskId',
                new FeedSelection(BACKOFF_BASE, BACKOFF_CAP, 10, new Random(1)), FIXED_CLOCK, TEXTS)

        when:
        resolve(subject, [
            ready('github:o/r#1'),
            ready('github:o/r#2')
        ])

        then: 'the lost race did not stop the walk — the next candidate was claimed and dispatched'
        2 * tracker.claim(_, _) >>> [
            new ClaimResult.Held('someone-else'),
            new ClaimResult.Acquired(new ClaimEpoch(1))
        ]
        1 * tracker.fetchTask(_) >> readyTask()
        thrown(UsageException)
    }

    // FR10, D2: every candidate lost its race. That is a third distinct ending — the queue was not
    // empty and not WIP-blocked, the work simply went to other instances this run.
    def "reports the claim race when every candidate was taken by someone else"() {
        when:
        def bare = resolveBare(walk(), [
            ready('github:o/r#1'),
            ready('github:o/r#2')
        ])
        def result = bare.result()

        then:
        2 * tracker.claim(_, _) >> new ClaimResult.Held('someone-else')
        result instanceof TakeResult.Skipped
        result.reason().contains('already claimed by another instance')

        and: 'FR5 of fix-untruthful-operator-reports: a run that claimed nothing carries no task'
        bare.claimed().isEmpty()
    }

    // D5: the open-front count is re-checked per candidate, because it can grow between the feed
    // snapshot and this claim attempt. A FRESH candidate that would overshoot the limit is skipped
    // — and skipping it is not a claim-race loss, so the walk simply moves on.
    def "skips a fresh candidate whose open front grew past the limit since the snapshot"() {
        given:
        def openNow = [
            new OpenTask(REF, new TrackerTaskState.Working('other'), null, UntrustedText.tracker('title'))
        ]

        when:
        def result = resolve(walk(1), [
            ready('github:o/r#1', true),
            ready('github:o/r#2')
        ], 0)

        then: 'the returned task is claimed; the fresh one is gated out by the re-check'
        tracker.listOpen() >> openNow
        1 * tracker.claim(new TaskRef('github:o/r#1'), _) >> new ClaimResult.Held('someone-else')
        0 * tracker.claim(new TaskRef('github:o/r#2'), _)

        and:
        result instanceof TakeResult.Skipped
    }

    // FR10: the walk hands back the claimed task's OWN result — it does not translate or swallow it.
    // Driven here through the crash-abort ending, which is a returned result rather than a thrown
    // exception, so the value really travels back out of the walk.
    def "returns the claimed task's own result"() {
        given: 'the dispatched run crashes, which the claim chain turns into an abort RESULT'
        def git = new TaskGit(Stub(TaskStoreGit), Stub(TaskBranchGit) {
            locate(_, _) >> {
                throw new IllegalStateException('the runner blew up')
            }
        }, Stub(TaskWorktreeGit), new ClaimEpochBook())
        def subject = new BareTakeClaimWalk(claimAndWork(git, tracker, Stub(RunAssembly) {
            timeEquipment() >> VirtualTimeEquipment.create()
        }), 'taskId',
        new FeedSelection(BACKOFF_BASE, BACKOFF_CAP, 10, new Random(1)), FIXED_CLOCK, TEXTS)

        when:
        def bare = resolveBare(subject, [ready('github:o/r#1')])

        then:
        1 * tracker.claim(_, _) >> new ClaimResult.Acquired(new ClaimEpoch(1))
        1 * tracker.recordAbort(_, _)

        and: 'fetched twice: once to dispatch, once by the crash-abort reading the abort facts'
        2 * tracker.fetchTask(_) >> readyTask()

        and: 'FR5, D3 of fix-untruthful-operator-reports: the claimed task travels back as a value'
        bare.result() instanceof TakeResult.Aborted
        bare.claimed() == Optional.of(new TaskRef('github:o/r#1'))
    }

    /** A ready task whose held fact names the {@code opus} family limit of {@code claude} under {@code team-a}. */
    private static ReadyTask heldByOpus(String id) {
        new ReadyTask(new TaskRef(id), AbortFacts.none(), false, false, UntrustedText.tracker('title'), new ClaimFacts.None(),
                new ConditionIdentity(new ConditionKey('claude', 'team-a'), new ModelScope(['opus'])))
    }

    /** The folded view of one in-memory tracker holding the {@code opus} family limit of {@code claude}, in force. */
    private static ProviderConditionView opusHeld() {
        def conditions = new InMemoryTracker()
        conditions.recordCondition(null, ConditionFixtures.record(scope: new ModelScope(['opus'])), ConditionFixtures.TEXT)
        FeedProviderConditions.over(conditions, ConditionFixtures.law(), [claude: 'team-a'], new VirtualClock(ConditionFixtures.NOW)).read()
    }

    // FR9, D7 of add-subscription-limit-gate: the head of the queue is held by a family condition
    // in force for this factory, the next task is not — the walk never tries the held one.
    // Scenario: tracker/tracker-take / Bare take skips a held task and takes the next
    def "FR9: bare take skips the head held by a family condition in force and claims the next ready task"() {
        given: 'the claim chain is stopped at its first git call, so the dispatch is observable'
        def store = Stub(TaskStoreGit) {
            taskRepository(_) >> {
                throw new UsageException('dispatched')
            }
        }
        def git = new TaskGit(store, Stub(TaskBranchGit) {
            locate(_, _) >> new BranchLocation.NotFound()
            classifyShape(_, _) >> new BranchShape.Bare()
        }, Stub(TaskWorktreeGit), HostGitRounds.NONE, refreshingBaseRefGit(), new ClaimEpochBook())
        def subject = new BareTakeClaimWalk(
                claimAndWork(git, tracker, Stub(RunAssembly) {
                    timeEquipment() >> VirtualTimeEquipment.create()
                    bindTaskTier(_) >> boundTaskTier()
                }), 'taskId',
                new FeedSelection(BACKOFF_BASE, BACKOFF_CAP, 10, new Random(1)), FIXED_CLOCK, TEXTS)

        when:
        resolve(subject, [
            heldByOpus('github:o/r#1'),
            ready('github:o/r#2')
        ], 0, opusHeld())

        then: 'the held head is never claimed; the second task is claimed and dispatched'
        0 * tracker.claim(new TaskRef('github:o/r#1'), _)
        1 * tracker.claim(new TaskRef('github:o/r#2'), _) >> new ClaimResult.Acquired(new ClaimEpoch(1))
        1 * tracker.fetchTask(_) >> readyTask()
        thrown(UsageException)
    }

    // FR9 of add-subscription-limit-gate: every task outside backoff is held by a condition in force
    // here — a clean no-op, and the INFO line names the condition, since EmptyQueue carries none.
    // UX4: named by the one renderer the daemon's line uses — the account, the reset time in the
    // operator's zone and in UTC, and the condition tasks a human closes.
    def "FR9: a queue held entirely by a condition in force is an empty queue naming the condition"() {
        given:
        def capture = LogCaptureSupport.attach(BareTakeClaimWalk, Level.INFO)

        when:
        def result = resolve(walk(), [
            heldByOpus('github:o/r#1'),
            heldByOpus('github:o/r#2')
        ], 0, opusHeld())

        then:
        0 * tracker.claim(_, _)
        result instanceof TakeResult.EmptyQueue
        capture.list*.formattedMessage == [
            'bare take: nothing eligible: every one of 2 ready task(s) outside backoff is held by a provider condition in force:'
            + " account 'team-a': executor 'claude' reported a provider hold (quota) until 2026-12-09 13:00:00 Z"
            + ' (2026-12-09 13:00:00 UTC) on the models [opus] (condition tasks condition-1)'
        ]

        cleanup:
        capture?.detach()
    }

    // FR9 of add-subscription-limit-gate: a task held by a condition that is no longer in force is
    // returned work — claimed with the front at the WIP limit, where a fresh task is skipped.
    def "FR9: a held task whose condition is not in force is claimed outside the WIP limit"() {
        when:
        def result = resolve(walk(1), [heldByOpus('github:o/r#1')], 1)

        then:
        1 * tracker.claim(new TaskRef('github:o/r#1'), _) >> new ClaimResult.Held('someone else')
        result instanceof TakeResult.Skipped
    }
}
