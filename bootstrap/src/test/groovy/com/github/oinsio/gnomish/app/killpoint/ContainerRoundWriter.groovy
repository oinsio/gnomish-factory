package com.github.oinsio.gnomish.app.killpoint

import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.adapter.git.BestEffortClosingPush
import com.github.oinsio.gnomish.adapter.git.EnvironmentAttemptPersistence
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.adapter.git.LocalBoxEnvironment
import com.github.oinsio.gnomish.adapter.git.PushBestEffortAttemptPersistence
import com.github.oinsio.gnomish.adapter.git.RoundBox
import com.github.oinsio.gnomish.adapter.git.SandboxRoundEnvironmentSource
import com.github.oinsio.gnomish.adapter.law.PipelineLaw
import com.github.oinsio.gnomish.app.ClaudeStageFixture
import com.github.oinsio.gnomish.app.HandAssembledCheckDispatch
import com.github.oinsio.gnomish.app.KillPointTakeRoutes
import com.github.oinsio.gnomish.app.git.TaskIdSanitizer
import com.github.oinsio.gnomish.app.port.git.CurrentRound
import com.github.oinsio.gnomish.app.workspace.DirectoryWorkspace
import com.github.oinsio.gnomish.domain.engine.*
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.fake.*
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.port.EngineEventListener
import com.github.oinsio.gnomish.domain.engine.port.RoundIdentity
import com.github.oinsio.gnomish.domain.engine.time.TimeEquipment
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist
import com.github.oinsio.gnomish.testfixtures.TestLaws
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.util.Optional

/**
 * The container medium's round writer of a {@link TakeKillPointWorld}: the whole production round,
 * driven one layer down the way {@code ContainerContinuationMedium} drives it — the domain {@link
 * Engine} over the {@code claude} entry's stage half ({@link ClaudeStageFixture}), {@link SandboxRoundEnvironmentSource} and {@link
 * EnvironmentAttemptPersistence} in a {@link LocalBoxEnvironment} — because a box over the scripted
 * docker never closes a round; the engine's outcome is dropped, which is the kill before the park
 * commit (design D8 of make-checkpoint-gate-durable).
 */
final class ContainerRoundWriter {

    private static final PipelineLaw TAKE_LAW = PipelineLaw.ofContent(['instructions.md': 'build it\n'])

    private final TakeKillPointWorld world
    private final Path root
    private final GitObjects objects
    private final TimeEquipment roundTime

    /**
     * @param world the world whose task the round is written for
     * @param root the world's directory, where the box and the workspace are made
     * @param objects the clone's objects, which the round's persistence writes through
     * @param roundTime the time the fake agent's rounds are waited for and measured on
     */
    ContainerRoundWriter(TakeKillPointWorld world, Path root, GitObjects objects,
    TimeEquipment roundTime = VirtualTimeEquipment.on(new VirtualClock(LocalBoxEnvironment.EXEC_STAMP.plusSeconds(3600)))) {
        this.world = world
        this.root = root
        this.objects = objects
        this.roundTime = roundTime
    }

    /**
     * One production container round of the world's first stage, the fake agent playing the gnome
     * {@code expected} describes — asking when its last round carries a stop, giving the signal its
     * last round names (the one the fake agent knows, {@code needs-revision}), passing otherwise —
     * and the tip it leaves checked against {@code expected}'s position. A followed signal is the
     * end of the one round: the process dies once its commit landed, before the next visit's round.
     */
    void write(TaskState expected) {
        def round = expected.attempts().last()
        if (round.stop() instanceof Stop.DecisionNeeded) {
            run(true)
        } else if (round.signal().isPresent()) {
            assert round.signal().get().name() == 'needs-revision': 'the fake agent gives no other signal'
            try {
                play('signal-declared-then-signalless', new KilledAfterTransition())
            } catch (KilledProcess ignored) {
                // The followed signal's commit is on the tip; nothing after it ran.
            }
        } else if (world.definition.stages().first().transitionRules().any {
                    SignalSource.STAGE in it.sources()
                }) {
            // A stage that may signal must answer with a signal or with the word that there is none.
            play('signalless-round', new RecordingEventListener())
        } else {
            run()
        }
        assert world.tipState().position() == expected.position(): 'the container round left another position'
        assert world.tipState().attempts().last().stop().class == expected.attempts().last().stop().class
    }

    /**
     * The world's whole pipeline as production runs it in a box, the fake agent passing every round
     * (or asking, when {@code asks}), from the first stage's start — every round committed and
     * registered as production's do; the engine's outcome handed back, never recorded.
     */
    TaskOutcome run(boolean asks = false) {
        play(asks ? 'decision-needed' : 'plain-round', new RecordingEventListener())
    }

    private TaskOutcome play(String scenario, EngineEventListener listener) {
        def rounds = new CurrentRound()
        def box = new LocalBoxEnvironment(world.repoDir, Files.createTempDirectory(root, 'box'))
        def roundBox = new RoundBox({ RoundToken served ->
            box
        }, new GitProcessRunner(), world.repoDir, world.taskId, rounds)
        def source = new SandboxRoundEnvironmentSource(roundBox, TestLaws.empty(), new GitProcessRunner(), world.repoDir, world.taskId, rounds,
                new VirtualClock())
        def executor = ClaudeStageFixture.executorOn(roundTime, FakeAgentSupport.propertiesFor(scenario), ChildEnvAllowlist.none(), TAKE_LAW, source)
        // Behind the closing push, as ContainerRunSupport#persistence assembles it: the state commit
        // becomes the factory register (design D13 of tighten-spec-contract).
        def persistence = new PushBestEffortAttemptPersistence(
                new EnvironmentAttemptPersistence({
                    -> Optional.of(box)
                }, new GitProcessRunner(), world.repoDir, objects, rounds, world.epochs, new VirtualClock()),
                new BestEffortClosingPush(new GitProcessRunner()), world.repoDir)
        def clock = new VirtualClock()
        // The engine's check rounds through the run's check dispatch, as the run assembly routes them
        // (task 4.2f of migrate-verify-to-executor-contract).
        def ports = new EnginePorts(HandAssembledCheckDispatch.routed(executor, world.definition, world.repoDir), listener, persistence,
                VirtualTimeEquipment.on(clock), source.identity())
        new Engine().run(world.definition, context(),
                TaskState.atStart(world.definition),
                new DirectoryWorkspace(Files.createTempDirectory(root, 'workspace')), ports)
    }

    /** The task context the rounds run with: the one the world created the task with. */
    TaskContext context() {
        new TaskContext(world.taskId, UntrustedText.tracker('title'), UntrustedText.tracker('body'), [])
    }

    /** The death of the process, which no guard of the engine catches. */
    private static final class KilledProcess extends Error {}

    /** The engine reports a followed transition right after the commit that landed it. */
    private static final class KilledAfterTransition implements EngineEventListener {

        @Override
        void onEvent(EngineEvent event) {
            if (event instanceof EngineEvent.TransitionTaken) {
                throw new KilledProcess()
            }
        }
    }
}
