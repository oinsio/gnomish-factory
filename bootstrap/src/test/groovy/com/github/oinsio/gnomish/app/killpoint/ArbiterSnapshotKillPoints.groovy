package com.github.oinsio.gnomish.app.killpoint

import static com.github.oinsio.gnomish.app.killpoint.PendingVerificationKill.commitOf

import com.github.oinsio.gnomish.adapter.git.EnvironmentRoundSnapshot
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.adapter.git.LocalBoxEnvironment
import com.github.oinsio.gnomish.app.git.TaskIdSanitizer
import com.github.oinsio.gnomish.app.port.agent.RoundClose
import com.github.oinsio.gnomish.app.port.git.CurrentRound
import com.github.oinsio.gnomish.domain.branch.EnvelopePaths
import com.github.oinsio.gnomish.domain.engine.*
import com.github.oinsio.gnomish.domain.engine.ConsultOption
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.port.DecisionRound
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.pipeline.*
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path

/**
 * Step 1 of the arbiter's consult as kill-point table rows (NFR-R1, FR4 of add-decision-arbiter;
 * design D12 as amended 2026-12-07, "Step 1 exists on the container medium only"), container
 * medium, daemon-free: the dying instance's round asks, and its in-box snapshot — the decision
 * request at the round token's answer path — is harvested and registered, then the kill. No round
 * of the request is recorded.
 *
 * <p>The pickup is the container resume of {@link ContainerPendingKill} — the one recogniser, the
 * resume decorator, the production persistence — with the stage's arbiter bound in the engine's
 * ports: the resumed round re-raises the request without an agent round and the live transition
 * routes it. With an arbiter it consults once, records the asking round and the decision, and the
 * stage continues: the next round runs on the decision, so the pickup stops at the stage's gate.
 * With none it escalates the request. The outcome is recorded as the take records it; a tip that
 * already records one is the park's owner's ({@link GateKillPoints}).
 */
final class ArbiterSnapshotKillPoints {

    static final String STAGE = 'build'

    static final String REQUEST = '{"kind":"decision-request","question":"keep the endpoint?","options":["keep it","remove it"]}'

    private ArbiterSnapshotKillPoints() {}

    /** One world's pickup, its tally and its arbiter. */
    static final class Pickup {
        ContainerPendingKill kill
        TakeKillPointWorld world
        int consults
        final List<Decision> recorded = []
        TaskOutcome outcome
    }

    /**
     * A stage with an arbiter: the pickup consults once, records the asking round and the decision,
     * and continues to the stage's gate.
     *
     * @param worldFor {@code (Path root, PipelineDefinition) -> TakeKillPointWorld}: a fresh container task
     * @param rootFor {@code () -> Path}: a fresh directory per world
     */
    static KillPointTransition consulted(Closure worldFor, Closure<Path> rootFor) {
        row('container decision request in a snapshot, stage with an arbiter', worldFor, rootFor, true, 'AwaitingApproval') { Pickup p ->
            assert p.kill.agentRounds == 1: 'the interrupted round was re-run, or the next round did not run once'
            assert p.consults == 1: "the pickup consulted ${p.consults} times"
            assert p.recorded*.author() == [author()]: 'the decision was not recorded once'
            // The snapshot, the asking round, the decision commit, then the next round's own two.
            def after = p.world.subjects().dropWhile {
                !it.startsWith('gnomish: snapshot build#0')
            }
            .collect { it.replaceFirst(/ [0-9a-f]{40}$/, '') }
            assert after == [
                'gnomish: snapshot build#0',
                'gnomish: round build#0',
                'gnomish: task resumed',
                'gnomish: snapshot build#0',
                'gnomish: round build#0',
                'gnomish: task paused'
            ]: "the asking round and the decision were not recorded in order: ${after}"
            assert p.world.tipTask().decisions()*.body() == [
                'keep it\n\nRationale: rule 1'
            ]
            assert p.outcome instanceof TaskOutcome.Paused: "the stage did not continue: ${p.outcome}"
        }
    }

    /** A stage with no arbiter: the pickup escalates the request, no consult, no agent round. */
    static KillPointTransition unarbitrated(Closure worldFor, Closure<Path> rootFor) {
        row('container decision request in a snapshot, stage with no arbiter', worldFor, rootFor, false, 'Parked') { Pickup p ->
            assert p.kill.agentRounds == 0 && p.consults == 0 && p.recorded.isEmpty()
            def report = (p.outcome as TaskOutcome.Escalated).report() as EscalationReport.DecisionNeeded
            assert report.question().forLog() == 'keep the endpoint?'
            assert report.consults().isEmpty() && report.capReached() == null
        }
    }

    private static KillPointTransition row(String name, Closure worldFor, Closure<Path> rootFor, boolean arbiter,
            String converged, Closure invariant) {
        def pickup = new Pickup()
        new KillPointTransition(
                name: name,
                steps: [
                    'the in-box snapshot commit carrying the decision request'
                ],
                world: { fresh(pickup, worldFor, rootFor.call(), arbiter) },
                step: { TakeKillPointWorld w, int index ->
                    snapshotAsking(pickup)
                },
                shape: { TakeKillPointWorld w -> w.shape() },
                pickup: { TakeKillPointWorld w -> pickUp(pickup) },
                fingerprint: { TakeKillPointWorld w ->
                    w.fingerprint() + [state: w.tipStateJson()]
                },
                invariant: { TakeKillPointWorld w -> invariant.call(pickup) },
                frozenShapes: ['Created'],
                converged: converged)
    }

    /** One {@code manual} stage, with an arbiter of budget three or none. */
    static PipelineDefinition pipeline(boolean arbiter) {
        def decisions = arbiter
                ? new DecisionsSection(new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'opus', [:]), 'rules.md', 3, DecisionScope.TASK)
                : null
        new PipelineDefinition('1', new AutonomyLimits(1), [
            new StageDefinition(STAGE, 'purpose', [], [],
            new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'model-x', [:]),
            'instructions.md', [], new AutonomyLimits(1), AdvancementMode.MANUAL, false, decisions)
        ])
    }

    private static TakeKillPointWorld fresh(Pickup pickup, Closure worldFor, Path root, boolean arbiter) {
        pickup.world = worldFor.call(root, pipeline(arbiter)) as TakeKillPointWorld
        pickup.kill = new ContainerPendingKill(pickup.world, root)
        pickup.consults = 0
        pickup.recorded.clear()
        pickup.outcome = null
        pickup.kill.arbiter = new DecisionRound() {
                    @Override
                    ConsultOutcome consult(StageExecutor.Request round, Stop.DecisionNeeded request) {
                        pickup.consults++
                        new ConsultOutcome.Decided(new ConsultOption.Gnome(UntrustedText.agent('keep it')), UntrustedText.agent('rule 1'), ExecutorUsage.none(), [])
                    }

                    @Override
                    TaskRun record(String taskId, Decision decision, PipelineDefinition definition) {
                        // The task's one decision append, as ConsultRound#record makes it through the
                        // run's decision log, the run continuing from what the commit records (D17).
                        pickup.recorded << decision
                        (pickup.world.store.apply(taskId, new RunCommand.ArbiterDecided(decision, definition)) as RunChange.Applied).run()
                    }
                }
        pickup.world
    }

    /**
     * The dying instance's round 0: opened over the branch tip in a box seeded there, the gnome's
     * decision request written at the token's answer path, the snapshot harvested and registered —
     * the in-box round's verifiable close — then the kill.
     */
    private static void snapshotAsking(Pickup pickup) {
        def world = pickup.world
        String branch = TaskIdSanitizer.branchName(world.taskId)
        def cell = new CurrentRound()
        def token = RoundToken.of(commitOf(world.repoDir, "refs/heads/${branch}"))
        cell.open(token)
        def box = new LocalBoxEnvironment(world.repoDir, Files.createTempDirectory(world.repoDir.parent, 'dying-box'))
        box.materialize(branch, null)
        def answer = box.workingCopy.resolve(EnvelopePaths.answerFile(new AttemptKey(world.taskId, STAGE, 0), token).relative())
        Files.createDirectories(answer.parent)
        Files.writeString(answer, REQUEST)
        new EnvironmentRoundSnapshot(box, new GitProcessRunner(), world.repoDir, cell).snapshot(world.taskId, STAGE, 0, RoundClose.VERIFIABLE)
    }

    /** The container resume with the arbiter bound, its outcome recorded as the take records it. */
    private static void pickUp(Pickup pickup) {
        if (pickup.world.tipTask().outcome() != null) {
            return
        }
        pickup.outcome = pickup.kill.pickUp()
        pickup.world.store.apply(pickup.world.taskId, new RunCommand.End(RecordedOutcome.of(pickup.outcome), TrackerWrite.OWED))
    }

    private static String author() {
        DescribedExecutors.none().executorOf(pipeline(true).stages().first().decisions()).name()
    }
}
