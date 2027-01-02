package com.github.oinsio.gnomish.app.killpoint

import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper
import com.github.oinsio.gnomish.adapter.tracker.inmemory.CorrespondenceEntry
import com.github.oinsio.gnomish.app.take.TrackerAdvisoryNote
import com.github.oinsio.gnomish.domain.engine.ConsultOption
import com.github.oinsio.gnomish.domain.engine.DecisionBuilder
import com.github.oinsio.gnomish.domain.engine.RecordedConsult
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.untrustedtext.UntrustedText

/**
 * The advisory note of an arbiter's decision as a kill-point row (FR8, NFR-R1 of add-decision-arbiter,
 * design D9, D12 step 5), host medium. Two windows: after the asking round's commit, where the pickup
 * rolls the decision forward and the live path announces it, and after the decision commit with the
 * note unposted, where the pickup's re-drive ({@link TrackerAdvisoryNote#repostIfOwed}, the take's
 * loaded-branch route) posts it before the next round. Either way the tracker carries exactly one note,
 * naming the decision's number and the commit that appended it, the next round runs without a park,
 * and a second pickup posts nothing more: the tip is no longer {@code Answered}.
 */
final class ArbiterNoteKillPoints {

    private ArbiterNoteKillPoints() {}

    /** @param worldFor {@code (PipelineDefinition) -> TakeKillPointWorld}: a fresh host task */
    static KillPointTransition lostNote(Closure worldFor) {
        def pickup = new ArbiterResumePickup()
        new KillPointTransition(
                name: 'host arbiter decision announced by its advisory note',
                steps: [
                    'the asking round commit with the decided consult and the count',
                    'the decision commit with its attempt reset, the note not yet posted',
                ],
                world: { noted(worldFor, pickup) },
                step: { TakeKillPointWorld w, int index ->
                    def asking = ArbiterKillPoints.asked(w.taskId, new RecordedConsult.Decided(new ConsultOption.Gnome(UntrustedText.agent('keep it')), UntrustedText.agent('rule 1')))
                    if (index == 0) {
                        w.roundCommit(asking)
                    } else {
                        def stop = asking.attempts().last().stop() as Stop.DecisionNeeded
                        pickup.append(w, DecisionBuilder.consulted(ArbiterKillPoints.STAGE, stop).get())
                    }
                },
                shape: { TakeKillPointWorld w -> w.shape() },
                pickup: { TakeKillPointWorld w -> pickup.run(w) },
                fingerprint: { TakeKillPointWorld w ->
                    w.fingerprint() + [state: w.tipStateJson(), notes: notes(w)]
                },
                invariant: { TakeKillPointWorld w ->
                    def posted = notes(w)
                    assert posted.size() == 1: "the tracker carries ${posted.size()} advisory notes"
                    assert pickup.decisionCommits.size() == 1: 'the decision was not appended once'
                    assert posted[0].contains("- Decision commit: `${pickup.decisionCommits[0]}`"):
                    'the note does not name the decision commit'
                    assert posted[0].startsWith('**Advisory decision #1**')
                    assert posted[0].contains('Supersedes: #1')
                    assert pickup.gnomeRounds == 1: 'the next round did not run once'
                    assert pickup.outcome instanceof TaskOutcome.Paused: "the stage was parked: ${pickup.outcome}"
                },
                frozenShapes: ['InProgress', 'Answered'],
                converged: 'AwaitingApproval')
    }

    private static TakeKillPointWorld noted(Closure worldFor, ArbiterResumePickup pickup) {
        def world = ArbiterKillPoints.fresh(worldFor, pickup)
        def note = new TrackerAdvisoryNote(world.tracker, world.ref, world.ownGit.store(), world.repoDir)
        pickup.note = note
        pickup.redrive = { TakeKillPointWorld w ->
            def tip = TaskJsonMapper.fromDto(w.tipTask())
            note.repostIfOwed(w.taskId, tip.context(), w.tipState(), tip.outcome())
            // D12 step 5: the note owed by the frozen tip is on the tracker before any round runs.
            assert pickup.gnomeRounds == 0
        }
        world
    }

    /** The advisory notes on the task's tracker thread, in order. */
    static List<String> notes(KillPointWorld world) {
        world.trackerHarness.thread(world.ref).findAll {
            it.kind() == CorrespondenceEntry.Kind.NOTE && it.text().startsWith('**Advisory decision')
        }*.text()
    }
}
