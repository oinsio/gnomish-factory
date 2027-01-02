package com.github.oinsio.gnomish.app.killpoint

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import spock.lang.Specification

/**
 * The kill-point harness of design D13 of harden-task-branch-contract, driven as the table it is:
 * every multi-step transition of the branch medium, in both modes, killed after each of its durable
 * steps, picked up, and picked up again (M1, NFR-R1, UX1).
 *
 * <p>Creation is a row like the rest rather than a premise the others start from — see {@link
 * CreationKillPoints} for why the branch's first push earns its own windows.
 *
 * <p>What each row asserts, per kill window: the frozen state classifies to the shape the
 * `task-branch-contract` capability names for it, the pickup converges it to the transition's
 * settled shape, and the second recovery pass changes nothing durable. The rows run against real
 * git repositories and the real lifecycle writers of both media, so the host/container pair
 * (`.claude/rules/manual-sync-pairs.md`) is checked rather than assumed.
 *
 * <p>The claim row is the one that crosses media ({@link ClaimKillPoints}): its window sits between
 * a tracker write and the first branch write, so neither medium alone can name it. It classifies in
 * both and converges through the tracker's recovery owner, the reaper.
 *
 * <p>Deliberately NOT covered here: the tracker's own kill windows. The in-memory reference adapter
 * is atomic, so a frozen half-written tracker sequence cannot exist against it; those windows are
 * covered by fault injection in the GitHub adapter's own suite (FR19, task 9.1b).
 */
class TransitionKillPointSpec extends Specification implements KillPointWorlds, TakeKillPointWorlds {

    // Static, not @TempDir: the where-block closures are evaluated on Spock's data-provider
    // instance and run on the per-iteration one, so a per-instance temp directory would be unset
    // in exactly one of the two.
    private static final Path ROOT = Files.createTempDirectory('gnomish-kill-points')

    private static final AtomicInteger WORLDS = new AtomicInteger()

    def cleanupSpec() {
        Files.walk(ROOT).sorted(Comparator.reverseOrder()).forEach {
            Files.deleteIfExists(it)
        }
    }

    /** A fresh directory per world, so no kill window inherits another's repository. */
    private static Path nextRoot() {
        Path root = ROOT.resolve("world-${WORLDS.incrementAndGet()}")
        Files.createDirectories(root)
        root
    }

    /** {@code (PipelineDefinition) -> TakeKillPointWorld}: a fresh claimed task on the host, in a directory of its own. */
    private Closure hostTake() {
        return { d -> takeHostWorld(nextRoot(), d) }
    }

    /** {@link #hostTake} in the container medium. */
    private Closure containerTake() {
        return { d -> takeContainerWorld(nextRoot(), d) }
    }

    // Scenario: git/git-task-persistence / A checkpoint continuation clears the park
    // Scenario: git/git-task-persistence / A reply-less return clears the park
    // Scenario: git/git-task-persistence / A stale worktree does not change what resume reads
    // Scenario: git/git-task-persistence / Cleanup follows every constructive receipt
    // Scenario: git/git-task-persistence / Kill between outcome and cleanup does not re-run the final stage
    // Scenario: git/git-task-persistence / A host worktree already missing .gnomish-task/ does not affect the cleanup
    // Scenario: tracker/tracker-take / A finish that already landed is not posted twice
    // Scenario: tracker/tracker-take / A gate killed before its park is delivered, not run
    // Scenario: tracker/tracker-take / A kill during the finish leaves the recoverable shape
    // Scenario: tracker/tracker-take / Bare return of an exhausted stage resets once
    // Scenario: tracker/tracker-take / Kill between Completed and cleanup costs no re-run
    // Scenario: tracker/tracker-take / Returned checkpoint is approved before the run continues
    // Scenario: tracker/tracker-take / A landed park with a lost receipt is not re-driven
    // Scenario: tracker/tracker-take / A lost park is re-driven
    // Scenario: sandbox/execution-environment / Kill between intent and receipt converges
    // Scenario: lifecycle/task-branch-contract / Recovering a recovered state is a no-op
    // Scenario: lifecycle/task-branch-contract / Kill mid-recovery converges on the next pickup
    // Scenario: lifecycle/task-branch-contract / The instance that froze the state converges it
    // Scenario: lifecycle/task-branch-contract / A transition is durable at its push
    // Scenario: pipeline/decision-arbiter / Kill before the asking round is recorded
    // Scenario: pipeline/decision-arbiter / Kill between the asking round and the decision commit
    // Scenario: pipeline/decision-arbiter / A lost park after an undecided consult keeps the arbiter's reason
    // Scenario: pipeline/decision-arbiter / Kill after commit
    // Scenario: pipeline/decision-arbiter / A run on a task branch continues from the run its decision commit records
    // Scenario: pipeline/decision-arbiter / Kill between the decision commit and the note
    // Scenario: pipeline/decision-arbiter / Notify comment posted, work continues
    // Scenario: executor/agent-executor / Pending decision survives factory death
    // Scenario: sandbox/execution-environment / A kill between the write and the settlement converges
    // Scenario: pipeline/stage-transitions / A kill after the transition commit resumes at the target
    // Scenario: pipeline/stage-transitions / A second recovery pass changes nothing
    def "M1, NFR-R1: #transition.name converges from every kill window, twice over"() {
        expect:
        KillPointHarness.verify(transition)

        where:
        transition << [
            // The park and the finish are picked up by a real take (design D3 of
            // fix-terminal-receipt-convergence): a second instance claims after the reaper or the
            // human, and the routes or the finished-task disposition run under its order.
            ParkKillPoints.transition('host', hostTake()),
            ParkKillPoints.transition('container', containerTake()),
            // Container only: the drained read position exists where an egress guard does, and host
            // mode has no guard — its lifecycle rewrites are specced for preservation in
            // GitTaskRepositorySpec instead (FR5 of fix-denial-attribution-durability).
            ParkKillPoints.denialTransition('container', containerTake()),
            FinishKillPoints.transition('host', hostTake()),
            FinishKillPoints.transition('container', containerTake()),
            DecisionKillPoints.transition('host', { hostWorld(nextRoot()) }),
            // The container row carries the kept box of D20 of model-task-run-aggregate: the asking
            // round's box stands at the decision commit, and the pickup settles it after the write.
            DecisionKillPoints.keptBox(containerTake()),
            // One row, not a host/container pair: creation's windows are about publication to
            // origin, and both media publish the same way — a branch nobody but its author can see
            // is the same fact whichever writer built the STARTED commit.
            CreationKillPoints.transition('shared', {
                creationWorld(nextRoot())
            }),
            // The row before creation's: the tracker claim, and the stretch of pure reads — base
            // discovery, refresh fetch, resolution — that runs before anything durable is cut from
            // it (design D8 of add-base-ref-resolution). Medium-crossing, so it classifies in both:
            // the tracker's own shape and the branch medium's emptiness.
            ClaimKillPoints.transition({ claimWorld(nextRoot()) }),
            // The same window entered through its other route (NFR-R3): the base refresh meets an
            // unreachable origin, and the release that answers it is the next durable write. The
            // middle kill point is the requirement itself — a failed fetch is a read, so it freezes
            // no new shape and needs no new recovery owner.
            ClaimKillPoints.outageTransition({ claimOutageWorld(nextRoot()) }),
            // The two reclaim cycles (FR6 of fix-claim-epoch-fence). They add no window: the park
            // and round windows above already own these states. What they add is the reader — a
            // SECOND instance, holding its own live tenure, picking up a tip stamped by one that
            // ended. That read was the production defect: every legitimate reclaim quarantined,
            // with a green build, because no spec's branch carried a stamp at all.
            ReclaimKillPoints.parkedTransition('host', {
                hostWorld(nextRoot())
            }),
            ReclaimKillPoints.salvagedTransition('host', {
                hostWorld(nextRoot())
            }),
            // Container only (FR15, NFR-R4 of make-checkpoint-gate-durable, design D10): the request
            // rides the in-box snapshot under the round's token, and host mode has no snapshot commit
            // — its round is one worktree commit, so this window does not exist there.
            RequestSnapshotKillPoints.transition('container', {
                containerWorld(nextRoot())
            }),
            // The gate and its two continuations (NFR-R1 of make-checkpoint-gate-durable, design D8),
            // picked up by a real `take`: a stop's round commit, then its park, in both media.
            GateKillPoints.paused('host', hostTake()),
            GateKillPoints.paused('container', containerTake()),
            GateKillPoints.lastStage('host', hostTake()),
            GateKillPoints.lastStage('container', containerTake()),
            GateKillPoints.decisionNeeded('host', hostTake()),
            GateKillPoints.decisionNeeded('container', containerTake()),
            ApprovalKillPoints.transition('host', hostTake()),
            // The container row carries the gate round's kept box (D20 of model-task-run-aggregate).
            ApprovalKillPoints.keptBox(containerTake()),
            // The arbiter's consult (NFR-R1 of add-decision-arbiter, design D12 as amended
            // 2026-12-07), host medium: the asking round and the decision commit, and a lost park
            // after a consult that could not decide; the pickup is the engine's resume from the tip.
            ArbiterKillPoints.decided(hostTake()),
            ArbiterKillPoints.undecided(hostTake()),
            // D12 step 5 (task 6.1 of add-decision-arbiter): the advisory note, posted live after a
            // roll-forward and re-posted by the pickup of an Answered tip, once, before the next round.
            ArbiterNoteKillPoints.lostNote(hostTake()),
            // Step 1 of D12 (container only: the host takes no snapshot of an asking round): the
            // in-box snapshot carrying the request, resumed with the stage's arbiter, or with none.
            ArbiterSnapshotKillPoints.consulted({ Path root, d ->
                takeContainerWorld(root, d)
            }, { nextRoot() }),
            ArbiterSnapshotKillPoints.unarbitrated({ Path root, d ->
                takeContainerWorld(root, d)
            }, { nextRoot() }),
            // The host's recovery runs a real round; the container's ends at the preparation, which
            // settles the parked round's kept box (see ResumedKillPoints).
            ResumedKillPoints.transition('host', hostTake()),
            ResumedKillPoints.keptBox(containerTake()),
            // The transitions by a signal (NFR-R1, NFR-R2, M3 of add-signal-transitions, design D7): the
            // numbers are the rows of that change's state table. The pickup is a take that dies as the
            // target's round opens, so the second pass is a whole recovery that writes nothing.
            *[
                host: hostTake(),
                container: containerTake()
            ].collectMany { medium, take ->
                [
                    SignalKillPoints.stageSignal(medium, take),
                    RefusedRoundKillPoints.refusedStageSignal(medium, take),
                    RefusedRoundKillPoints.refusedForNoProgress(medium, take),
                    GateSignalKillPoints.pendingSignal(medium, take),
                    SignalKillPoints.arbiterSignal(medium, take),
                    SignalKillPoints.refusedArbiterSignal(medium, take),
                    HumanSignalKillPoints.atEscalation(medium, take),
                    HumanSignalKillPoints.atGate(medium, take)
                ]
            },
        ]
    }
}
