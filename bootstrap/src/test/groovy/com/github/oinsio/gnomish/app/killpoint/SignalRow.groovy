package com.github.oinsio.gnomish.app.killpoint

import com.github.oinsio.gnomish.app.BranchHistory
import com.github.oinsio.gnomish.app.RoundKills
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.domain.engine.Position

/**
 * What every kill-point row of a signalled transition has in common (NFR-R1, NFR-R2, M3 of
 * add-signal-transitions; design D7): the pickup, and what must hold after it. The rows themselves are
 * {@link SignalKillPoints}', {@link HumanSignalKillPoints}' and {@link GateSignalKillPoints}'.
 *
 * <p>The pickup is a real {@code take} by the second instance, which dies as the engine opens the
 * target's round. So the harness's second pass is a whole recovery over the same tip: the dead claim is
 * reaped, the task claimed again, the branch loaded and routed, and nothing may be written. A pickup
 * that ran the round would park the task at the target, and the second pass would find nothing to take.
 * The epilogue is the {@code take} that lives, and runs the target's round.
 */
final class SignalRow {

    /** The row's name, as an assertion message shows it. */
    String name
    List<String> steps
    /** {@code () -> TakeKillPointWorld}: the task right before the first step. */
    Closure world
    /** {@code (TakeKillPointWorld, int) -> void} */
    Closure step
    List<String> frozen
    /** The shape per window after the pickup. */
    List<String> converged
    /** The stage the signal's rule leads to. */
    String target
    /** {@code (TaskState before, TaskState after) -> boolean}: what the commit that moved the task changed. */
    Closure moved
    /** The texts of the decisions the branch holds once the task moved. */
    List<String> decisions = []

    /** The stages at whose round each pickup of a world died; {@code null} for one that ended by itself. */
    private final Map<TakeKillPointWorld, List<String>> reached = new IdentityHashMap<>()

    KillPointTransition transition() {
        new KillPointTransition(
                name: name,
                steps: steps,
                world: {
                    def w = world.call() as TakeKillPointWorld
                    reached[w] = []
                    w
                },
                step: step,
                shape: { TakeKillPointWorld w -> w.shape() },
                pickup: { TakeKillPointWorld w ->
                    reached[w] << pickUpToTheRound(w)
                },
                fingerprint: { TakeKillPointWorld w ->
                    w.fingerprint() + [state: w.tipStateJson(), local: w.subjects(), origin: history(w).tip()]
                },
                invariant: { TakeKillPointWorld w ->
                    assert w.agentRounds.call() == 0: 'the pickup ran an agent round'
                    if (reached[w] == [null]) {
                        assert history(w).state(history(w).tip()).transitions().lifetime() == 0: 'the task moved before its human answered'
                    } else {
                        assert reached[w] == [target]: 'the pickup went on at another stage'
                        assertMovedOnce(w)
                    }
                },
                epilogue: { TakeKillPointWorld w -> live(w) },
                frozenShapes: frozen,
                convergedShapes: converged)
    }

    /** One {@code take} that dies as a round opens; the stage of that round, or {@code null} when none opened. */
    static String pickUpToTheRound(TakeKillPointWorld world) {
        reapSecond(world)
        def living = world.secondRoutes
        world.secondRoutes = living.dyingAtRound.call()
        try {
            world.pickUpAfterKill()
            null
        } catch (RoundKills.KilledBeforeRound killed) {
            killed.stage
        } finally {
            world.secondRoutes = living
        }
    }

    /** The {@code take} that lives, over the claim of a pickup that died. */
    static void takeOver(TakeKillPointWorld world) {
        reapSecond(world)
        world.takeAsSecondInstance()
    }

    /** The row's epilogue: a {@link #takeOver} that runs the target's round; a park its human has not answered yet is returned first. */
    private void live(TakeKillPointWorld world) {
        assert reached[world].unique(false).size() == 1: 'the second pass went elsewhere than the first'
        def before = world.tipState()
        boolean held = world.parked()
        if (held) {
            world.trackerHarness.returnToReady(world.ref)
        }
        takeOver(world)
        assert world.agentRounds.call() == 1: 'the target did not run its one round'
        assertMovedOnce(world)
        if (!held) {
            assert world.tipState().transitions() == before.transitions(): 'the counts changed after the recovery'
            assert world.tipState().visit() == before.visit(): 'the target was entered again'
        }
    }

    /** Over the whole branch at origin exactly one commit raised a count, and the tip still records what it did. */
    private void assertMovedOnce(TakeKillPointWorld world) {
        def history = history(world)
        def raising = history.commits().findAll {
            it != history.commits().first() && lifetime(history, it) > lifetime(history, history.parent(it))
        }
        assert raising.size() == 1: "${raising.size()} commits took a transition: ${world.subjects()}"
        def landed = history.state(raising.first())
        assert moved.call(history.state(history.parent(raising.first())), landed)
        def tip = history.state(history.tip())
        assert tip.position() == new Position.AtStage(target)
        assert tip.transitions() == landed.transitions()
        assert tip.visit() == landed.visit()
        assert history.decisionBodies(history.tip()) == decisions
        assert world.tracker.collectDecisions(world.ref).isEmpty(): 'a reply is still pending'
    }

    private static int lifetime(BranchHistory history, String commit) {
        history.state(commit)?.transitions()?.lifetime() ?: 0
    }

    private static BranchHistory history(TakeKillPointWorld world) {
        new BranchHistory(world.repoDir.resolveSibling('origin.git'), world.taskId)
    }

    /** The reaper's write over the claim of a second instance that died. */
    private static void reapSecond(TakeKillPointWorld world) {
        if (world.tracker.fetchTask(world.ref).state() == new TrackerTaskState.Working(TakeKillPointWorld.SECOND.value())) {
            world.reap()
        }
    }
}
