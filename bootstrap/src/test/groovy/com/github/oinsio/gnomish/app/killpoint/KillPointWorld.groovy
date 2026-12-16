package com.github.oinsio.gnomish.app.killpoint

import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.adapter.git.ServiceCommitMessages
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonDto
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTracker
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTrackerHarness
import com.github.oinsio.gnomish.app.RunOrder
import com.github.oinsio.gnomish.app.TakeOrder
import com.github.oinsio.gnomish.app.TaskGitFixture
import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleStore
import com.github.oinsio.gnomish.app.port.tracker.*
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.pipeline.*
import com.github.oinsio.gnomish.testfixtures.standin.StandIn
import com.github.oinsio.gnomish.testfixtures.standin.StandInLog
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
/**
 * One task under a kill-point run: the branch medium its transition writes to, the tracker its
 * external effect lands on, and the two readings the harness compares — the classified shape and
 * the durable fingerprint.
 *
 * <p>Medium-agnostic on purpose (FR2, M1 of harden-task-branch-contract): the host worktree
 * repository and the container bare-objects repository are two {@link TaskLifecycleStore}
 * implementations of the same write protocol, so the same transition table runs against both and
 * the pair they are declared as (`.claude/rules/manual-sync-pairs.md`) is checked rather than
 * assumed.
 */
class KillPointWorld implements BareGitRepoFixture {

    private static final String TASK_JSON = '.gnomish-task/task.json'

    /** The repository shapes are classified in: the factory clone (host) or the bare repo (box). */
    Path repoDir

    /** The lifecycle writer under test — the medium's own realization of the write protocol. */
    TaskLifecycleStore store

    /**
     * This world's tenure record, holding the epoch its seeded claim was issued (FR4, FR6 of
     * fix-claim-epoch-fence) — the same book {@link #store} stamps from, so every commit the world
     * lands carries the tenure that wrote it. A reclaim row reads it to prove the tip it hands the
     * next instance really is stamped by an ended tenure.
     */
    ClaimEpochBook epochs

    /**
     * The host medium's materialized worktree, where a round is persisted and salvaged from;
     * {@code null} for the container medium, whose rounds are written inside a box.
     */
    Path worktree

    /**
     * The recording git stand-in of the instance whose pickup a row bounds, or {@code null} where
     * nothing is recorded. Only a row making a cost claim reads its record (NFR-P1 of
     * fix-envelope-medium): the host finish row, over {@link TakeKillPointWorld#SECOND}'s git.
     */
    Path gitStandIn

    /**
     * The runner {@link #store} writes through — shared so a row's own git calls land in the same
     * log the store's do, and a cost claim covers the whole pickup rather than the store's half.
     */
    GitProcessRunner runner = new GitProcessRunner()

    /**
     * {@code (TaskState expected) -> void}: lands one round commit through this medium's own round
     * writer, leaving the tip at {@code expected}'s position with its last round's stop (design D8 of
     * make-checkpoint-gate-durable, step 1). Null in a world whose rows record no round.
     */
    Closure roundWriter

    String taskId

    TaskRef ref

    InstanceId instanceId

    InMemoryTracker tracker

    InMemoryTrackerHarness trackerHarness

    /**
     * The take order a terminal effect's recovery is driven under: this world's {@link #tracker},
     * {@link #ref} and {@link #instanceId}, for {@link #taskId} (introduce-take-order). The run
     * half is inert here — a park or finish effect reads only the tracker and the identities.
     */
    TakeOrder takeOrder() {
        def stage = new StageDefinition('build', 'purpose', [], [],
        new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'model-x', [:]),
        'instructions.md', [], new AutonomyLimits(1), AdvancementMode.AUTO)
        def run = new RunOrder(repoDir, null, new PipelineDefinition('1', new AutonomyLimits(1), [stage]),
        false)
        def task = new TrackerTask(ref, new TaskSnapshot(taskId, UntrustedText.tracker('title'), UntrustedText.tracker('body')),
                new TrackerTaskState.Working(instanceId.value()), AbortFacts.none(), false)
        new TakeOrder(run, task, tracker, instanceId)
    }

    /** The classified shape's label, read through the production classifier over the real tip. */
    String shape() {
        TaskGitFixture.realClaimless().branches().classifyShape(repoDir, taskId).label()
    }

    /**
     * The claim epoch stamped on the branch tip, or {@code null} when the tip carries no trailer —
     * read through the shared fixture's single owner of the trailer's test-side read ({@code
     * BareGitRepoFixture.stampOf}); this world only binds it to its own medium's repository.
     */
    ClaimEpoch tipEpoch() {
        stampOf(repoDir, "gnomish/${taskId}")
    }

    /** The round commit of {@link #roundWriter}: the round a manual pass or an asking gnome records. */
    void roundCommit(TaskState expected) {
        roundWriter.call(expected)
    }

    /** The tip's {@code state.json} verbatim, or {@code null} once the cleanup commit removed it. */
    String tipStateJson() {
        String blob = "gnomish/${taskId}:.gnomish-task/state.json"
        gitExitCode(repoDir, 'cat-file', '-e', blob) == 0 ? gitOutput(repoDir, 'show', blob) : null
    }

    /** The tip's {@code task.json}, or {@code null} once the cleanup commit removed the envelope. */
    TaskJsonDto tipTask() {
        String blob = "gnomish/${taskId}:${TASK_JSON}"
        gitExitCode(repoDir, 'cat-file', '-e', blob) == 0
                ? TaskJsonMapper.readDto(UntrustedText.branchDocument(gitOutput(repoDir, 'show', blob)))
                : null
    }

    /**
     * Whether the tip's {@code task.json} carries a denial read position, which no writer records
     * any more (FR10 of fix-egress-denial-channel); {@code false} once the envelope is gone.
     */
    boolean tipCarriesReadPosition() {
        String blob = "gnomish/${taskId}:${TASK_JSON}"
        gitExitCode(repoDir, 'cat-file', '-e', blob) == 0 && gitOutput(repoDir, 'show', blob).contains('egressCursor')
    }

    /** Every invocation {@link #gitStandIn} recorded, argv per line, in call order. */
    List<String> gitArgv() {
        gitStandIn == null ? [] : StandInLog.blocks(gitStandIn).findResults {
            it.argv
        }
    }

    /**
     * The envelope reads among {@code argv}: the {@code show} and {@code cat-file -e} invocations
     * addressed at {@code HEAD:} — the worktree's own tip, which is the medium the host readers
     * moved to. Reads at the branch ref (what the classifier spends) are deliberately outside it:
     * this is the budget of one pickup's worktree reads (NFR-P1 of fix-envelope-medium). The
     * leading {@code -c} pairs every runner command line opens with (the invocation policy, FR1 of
     * own-git-invocation-policy) are skipped before the subcommand is read.
     */
    static List<String> envelopeReads(List<String> argv) {
        argv.collect { it.replaceFirst(/^(-c \S+ )*/, '') }.findAll {
            it.contains('HEAD:') && (it.startsWith('show ') || it.startsWith('cat-file '))
        }
    }

    /**
     * Everything a second recovery pass must leave untouched: the branch's non-service commit
     * subjects, the tip's recorded outcome and pending marker, the decisions it carries, the
     * tracker state the effect landed on, and the replies still
     * pending there.
     *
     * <p>Service commits are excluded deliberately — a conservatively classified interrupt may cost
     * one re-run service commit and never paid work (design D13, NFR-C1).
     */
    Map fingerprint() {
        def tip = tipTask()
        [
            commits: substantiveSubjects(),
            outcome: tip?.outcome()?.toString(),
            pending: tip?.trackerWritePending(),
            decisions: tip?.decisions()?.collect { it.body() },
            tracker: tracker.fetchTask(ref).state().toString(),
            replies: tracker.collectDecisions(ref).collect { it.body() },
        ]
    }

    private List<String> substantiveSubjects() {
        def service = [
            ServiceCommitMessages.subject(TaskLifecycleEvent.WRITE_CONFIRMED),
            ServiceCommitMessages.salvage()
        ]
        gitOutput(repoDir, 'log', '--format=%s', "gnomish/${taskId}").readLines()
                .findAll { !service.contains(it) }
    }
}
