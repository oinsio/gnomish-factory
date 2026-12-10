package com.github.oinsio.gnomish.app

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.ServeProperties
import com.github.oinsio.gnomish.adapter.pipeline.TrackerValidatorStub
import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.port.git.CloneRefFormatRefusedException
import com.github.oinsio.gnomish.app.port.git.HostGitRounds
import com.github.oinsio.gnomish.app.port.git.TaskBranchGit
import com.github.oinsio.gnomish.app.port.git.TaskGit
import com.github.oinsio.gnomish.app.port.secrets.fake.MapSecretsProvider
import com.github.oinsio.gnomish.app.port.tracker.ClaimResult
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.port.Sleeper
import com.github.oinsio.gnomish.domain.pipeline.TrackerConfig
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Duration
import org.slf4j.LoggerFactory
import spock.lang.Specification
import spock.lang.Timeout

/**
 * FR9, FR10 of add-tracker-port and FR2, FR3 (design D2) of add-factory-serve: how {@code gnomish
 * take} decides WHICH mode it is in, from the ref list alone. Three modes, three different exit
 * behaviours — bare (no refs) walks the queue for one task, explicit (one ref) disposes of that
 * task, and batch (two or more) runs them all and aggregates. Batch also logs its checklist summary
 * BEFORE throwing the aggregate exit code, so the summary is visible however the caller handles it.
 *
 * <p>Driven through ports only (design D13(c) of split-into-modules): the dispatcher is real and
 * the tracker is scripted, so which mode ran is observable from which tracker call it made.
 *
 * <p>Added by task 8.7 of split-into-modules.
 *
 * <p>Class-level {@code @Timeout}: the batch features drive the real {@code TakeBatch} loop over a
 * slot ledger, so a wait of seconds means a permit was never returned — a deadlock, which is
 * precisely what a batch spec should report. Without the bound, the mutants that delete {@code
 * SlotLedger.assign} or {@code release} park this spec forever and PIT reports TIMED_OUT instead
 * of KILLED (task 10.3 of split-into-modules; {@code TakeBatchSpec} carries the same bound for
 * the same reason). Far above any real run, far below PIT's per-mutation budget.
 */
@Timeout(10)
class TakeRefDispatchSpec extends Specification implements RunChainFakes {

    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger(TakeRefDispatchSpec)
    private static final TrackerConfig TRACKER_CONFIG = new TrackerConfig('github', 3)
    private static final ServeProperties SERVE_PROPERTIES = new ServeProperties(
    2, Duration.ofMillis(50), Duration.ofSeconds(30), Duration.ofHours(2), Duration.ofSeconds(5), 14, null, null, null, null)

    Tracker tracker = Mock(Tracker)
    TrackerAdapterFactory factory = Stub(TrackerAdapterFactory)

    /**
     * Captures what the dispatch logged, so the batch summary's presence is assertable. The summary
     * is written through the logger the dispatch is HANDED, not one of its own.
     */
    LogCaptureSupport logged

    def setup() {
        logged = LogCaptureSupport.attach(TakeRefDispatchSpec)
    }

    def cleanup() {
        logged.detach()
    }

    private TakeDispatcher dispatcher(RunAssembly assembly, TakeHeartbeat heartbeat, TaskGit git = bareGit()) {
        new TakeDispatcher(slotWiring(assembly, git, tracker, CLONE, ContainerTakeSupportFixture.hostOnly(),
                heartbeat.tenure()), testProperties(),
                new TrackerWiring(['github': Stub(TrackerAdapterFactory)], MapSecretsProvider.NONE, TrackerValidatorStub.acceptingGithubSource(), VirtualTimeEquipment.create()),
                TakeoverConfirmation.UNAVAILABLE)
    }

    private void dispatch(List<String> refs, TaskGit git = bareGit()) {
        def heartbeat = TakeHeartbeat.forRun(tracker, TRACKER_CONFIG, VirtualTimeEquipment.on(new VirtualClock(), { Duration d -> } as Sleeper))
        TakeRefDispatch.run(dispatcher(assemblyRunning(null), heartbeat, git),
                new TakeArguments(CLONE_DIR, refs, null, false, false),
                new BoundTracker(pipeline(), DEFAULT_TRUSTED_BASE, TRACKER_CONFIG, factory, tracker, INSTANCE, ProviderHoldFixture.ACCOUNTS),
                SERVE_PROPERTIES, LOG)
    }

    // FR10: no refs means BARE mode — the queue is read and one task is walked for. An empty queue
    // is the idle answer, and it still exits through the take exit-code protocol.
    def "no refs walks the ready queue in bare mode"() {
        when:
        dispatch([])

        then: 'the open provider conditions are read once before the queue (FR7, FR9 of add-subscription-limit-gate)'
        1 * tracker.listConditions() >> []
        1 * tracker.listReady(_) >> []
        1 * tracker.listOpen() >> []
        0 * tracker.fetchTask(_)

        and:
        thrown(TakeExitCodeException)
    }

    // FR9: one ref means EXPLICIT mode — that exact task is fetched and disposed of, with no queue
    // read at all, because the operator already said which task they mean.
    def "one ref disposes of exactly that task, without reading the queue"() {
        when:
        dispatch(['github:o/r#1'])

        then:
        1 * tracker.fetchTask(REF) >> readyTask()
        1 * tracker.claim(REF, INSTANCE.value()) >> new ClaimResult.Held('someone-else')
        0 * tracker.listReady(_)

        and:
        thrown(TakeExitCodeException)
    }

    // FR14, D18/D19 of add-sandbox-base-image: a single-shot take whose claimed run meets an
    // operator precondition ends on the typed result: the claim released, no abort written, the
    // command's one coded ERROR naming the kind and the refusal's fix, and exit 8.
    // Scenario: tracker/tracker-take / Operator precondition refused after the claim exits 8
    def "a refused factory clone after the claim exits 8 with one coded line"() {
        given:
        def git = bareGit()
        def refusingGit = new TaskGit(git.store(), [
            requireRefFormat: { Path cloneDir ->
                throw new CloneRefFormatRefusedException(cloneDir.toString(), 'reftable', UntrustedText.subprocess('files'))
            },
            locate: { Path cloneDir, String taskId ->
                throw new CloneRefFormatRefusedException(cloneDir.toString(), 'reftable', UntrustedText.subprocess('files'))
            },
            classifyShape: { Path cloneDir, String taskId ->
                throw new CloneRefFormatRefusedException(cloneDir.toString(), 'reftable', UntrustedText.subprocess('files'))
            },
        ] as TaskBranchGit, git.worktrees(), HostGitRounds.NONE, git.baseRefs(), new ClaimEpochBook())

        when:
        dispatch(['github:o/r#1'], refusingGit)

        then:
        1 * tracker.fetchTask(REF) >> readyTask()
        1 * tracker.claim(REF, INSTANCE.value()) >> new ClaimResult.Acquired(new ClaimEpoch(1))
        1 * tracker.release(REF)
        0 * tracker.recordAbort(_, _)
        0 * tracker.park(_, _, _)

        and:
        def ex = thrown(TakeExitCodeException)
        ex.exitCode() == 8

        and:
        def coded = logged.list.findAll {
            it.formattedMessage.startsWith(OperatorEvent.TAKE_OPERATOR_PRECONDITION_UNMET.head())
        }
        coded.size() == 1
        coded[0].level == Level.ERROR
        coded[0].formattedMessage.contains('CLONE_REF_FORMAT')
        coded[0].formattedMessage.contains('git refs migrate')
    }

    // FR9, FR15 of add-tracker-port; FR15 of add-subscription-limit-gate: a single-shot take that
    // ends skipped writes the skip's reason as the command's one coded WARN before exit 15 — a
    // closed or nonexistent task (a condition task among them) and a finished one alike. The batch
    // path names the skip in its checklist summary instead; serve, in its slot line.
    def "a single-ref take that is skipped writes its reason as one coded line and exits 15 (#state)"() {
        when:
        dispatch(['github:o/r#1'])

        then:
        1 * tracker.fetchTask(REF) >> trackerTask(trackerState)
        0 * tracker.claim(_, _)

        and:
        def ex = thrown(TakeExitCodeException)
        ex.exitCode() == 15

        and:
        def coded = logged.list.findAll {
            it.formattedMessage.startsWith(OperatorEvent.TAKE_SKIPPED.head())
        }
        coded.size() == 1
        coded[0].level == Level.WARN
        coded[0].formattedMessage.contains(reason)

        where:
        state | trackerState || reason
        'gone' | new TrackerTaskState.Gone() || 'Task github:o/r#1 is closed or does not exist.'
        'finished' | new TrackerTaskState.Finished() || 'Task github:o/r#1 is already done (Finished)'
    }

    // FR2, FR3, D2: two or more refs means BATCH mode — every ref goes through the disposition
    // matrix and the run exits with the AGGREGATE code, not the first ref's.
    def "two or more refs run every ref and exit with the aggregate code"() {
        when:
        dispatch([
            'github:o/r#1',
            'github:o/r#2'
        ])

        then: 'both refs were disposed of — neither was dropped'
        1 * tracker.fetchTask(REF) >> readyTask()
        1 * tracker.fetchTask(new TaskRef('github:o/r#2')) >> readyTask('PROJ-2')
        2 * tracker.claim(_, _) >> new ClaimResult.Held('someone-else')

        and: 'the exit code aggregates the real outcomes — both were skipped, so 15, not 0'
        def ex = thrown(TakeExitCodeException)
        ex.exitCode() == 15

        and: 'FR3, NFR-O2, UX3: the checklist summary is logged BEFORE the exit code is thrown'
        logged.list.any {
            it.formattedMessage.contains('PROJ-1') || it.formattedMessage.contains('o/r#1')
        }
    }

    // FR9, design D8: a canonical ref naming a repo the adapter cannot reconcile to the configured
    // binding is refused BEFORE the task is ever fetched — a foreign repo is never touched.
    def "refuses a foreign canonical ref before fetching the task"() {
        given:
        factory = Stub(TrackerAdapterFactory) {
            refuseForeignRef(_, _, _) >> Optional.of('ref names another repository')
        }

        when:
        dispatch(['github:other/repo#7'])

        then:
        0 * tracker.fetchTask(_)
        0 * tracker.claim(_, _)

        and:
        def ex = thrown(TakeExitCodeException)
        ex.exitCode() == 15
    }

    // FR14, D16 "Runner crash is an abort": the dispatcher builds the abort handler the claim chain
    // funnels a crashed run into, over the run's OWN tracker — so a crash is recorded, not lost.
    def "builds the abort handler a crashed run is recorded through"() {
        when:
        dispatch(['github:o/r#1'])

        then:
        2 * tracker.fetchTask(REF) >> readyTask()
        1 * tracker.claim(REF, _) >> new ClaimResult.Acquired(new ClaimEpoch(1))

        and: 'the run crashes inside the claim; the abort re-reads the facts and lands on this tracker'
        1 * tracker.recordAbort(REF, _)

        and:
        thrown(TakeExitCodeException)
    }

    // D2, FR3: the boundary between explicit and batch is exactly two refs — one ref must not take
    // the batch path (it would aggregate a single outcome and log a checklist for one line).
    def "treats exactly one ref as explicit and two as batch"() {
        when:
        dispatch(refs)

        then:
        callsToFetch * tracker.fetchTask(_) >> readyTask()
        tracker.claim(_, _) >> new ClaimResult.Held('someone-else')
        thrown(TakeExitCodeException)

        where:
        refs || callsToFetch
        ['github:o/r#1'] || 1
        [
            'github:o/r#1',
            'github:o/r#2'
        ] || 2
        [
            'github:o/r#1',
            'github:o/r#2',
            'github:o/r#3'
        ] || 3
    }
}
