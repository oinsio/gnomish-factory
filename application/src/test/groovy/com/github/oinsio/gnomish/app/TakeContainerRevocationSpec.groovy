package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.lease.ClaimLossFlag
import com.github.oinsio.gnomish.app.port.git.BranchAdoption
import com.github.oinsio.gnomish.app.port.git.RevocationLeftovers
import com.github.oinsio.gnomish.app.port.git.TaskBranchGit
import com.github.oinsio.gnomish.app.port.git.TaskStoreGit
import com.github.oinsio.gnomish.app.port.run.SandboxRunPieces
import com.github.oinsio.gnomish.app.port.run.SandboxRunSupport
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.app.take.AbortFuse
import com.github.oinsio.gnomish.app.take.AbortHandler
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.fake.FakeWorkspace
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryAttemptPersistence
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedExecutor
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeRetries
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * `tracker-take` "Revocation detected at round boundaries", container mode: what a revoked
 * sandboxed run leaves behind. The salvage commit is made inside the environment and harvested,
 * the push runs factory-side after it ({@link SandboxRunSupport#revocationSalvageAndPush} does
 * both, in that order), and the environment is then left as the claim loss found it — neither
 * kept stopped nor disposed by the run — for the lifecycle sweep, which classifies it unowned and
 * stops it (design D3).
 *
 * <p>Driven on port fakes over the real {@link TakeContainerEngineExecution}, as its sibling
 * {@code TakeContainerEngineExecutionSpec} is.
 *
 * <p>FR15 of add-tracker-port; FR1 of add-serve-sandbox-lifecycle.
 */
class TakeContainerRevocationSpec extends Specification implements RunChainFakes {

    // FR15: the round-boundary check finds the task no longer ours (Gone), so the run is revoked.
    // F75: scenario text aligned to what this test asserts
    // Scenario: tracker/tracker-take / Revoked sandboxed task keeps a stopped environment
    def "a revoked sandboxed run salvages, pushes after the harvest, and leaves the environment to the sweep"() {
        given:
        def tracker = Mock(Tracker)
        tracker.fetchTask(_) >> trackerTask(new TrackerTaskState.Gone())
        def support = Mock(SandboxRunSupport) {
            persistence() >> new InMemoryAttemptPersistence()
            workspace() >> new FakeWorkspace()
            pieces(_, _) >> new SandboxRunPieces(null, null, null, null, null, null, null, null, null)
        }
        def execution = new TakeContainerEngineExecution(
                assemblyRunning(new ScriptedExecutor([completedRound()])),
                Stub(TaskBranchGit),
                Stub(TaskStoreGit),
                new TakeOutcomeDispatch(VirtualTimeRetries.terminalWrite(), new AbortFuse(new AbortHandler(tracker, FIXED_CLOCK), 3), RecordedHistoryFixtures.none()),
                [], new ClaimLossFlag(), new ClaimEpochBook(), OpenedLaws.of(LawBinding.atRevision(CLONE_DIR, GitObjects.HEAD)))

        when:
        def result = execution.run(
                takeOrder(heldByUs(), tracker, runOrder(completingPipeline())), support, new BranchAdoption.AlreadyLocal('PROJ-1'),
                new TaskContext('PROJ-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), []),
                StartStates.at('build'), null)

        then: 'leftovers are salvage-committed in the environment, harvested, and pushed factory-side'
        1 * support.revocationSalvageAndPush('PROJ-1') >> new RevocationLeftovers.Salvaged()

        then: 'the environment is left for the sweep to stop — neither stopped nor disposed by the run'
        0 * support.keepStopped()
        0 * support.completeAndDispose(_)
        0 * support.disposeExistingEnvironment()

        and:
        result instanceof TakeResult.Revoked
    }

    // FR19 of migrate-verify-to-executor-contract (design D22): over a registered snapshot or pending
    // commit the box's stop salvages nothing — the support answers that the leftovers were kept out —
    // still pushes, and the one stop note names the discard instead of a salvage commit.
    def "a sandboxed run revoked during a verification names what became of the leftovers in its stop note, #leftovers"() {
        given:
        def tracker = Mock(Tracker)
        tracker.fetchTask(_) >> trackerTask(new TrackerTaskState.Gone())
        def support = Mock(SandboxRunSupport) {
            persistence() >> new InMemoryAttemptPersistence()
            workspace() >> new FakeWorkspace()
            pieces(_, _) >> new SandboxRunPieces(null, null, null, null, null, null, null, null, null)
        }
        def execution = new TakeContainerEngineExecution(
                assemblyRunning(new ScriptedExecutor([completedRound()])),
                Stub(TaskBranchGit),
                Stub(TaskStoreGit),
                new TakeOutcomeDispatch(VirtualTimeRetries.terminalWrite(), new AbortFuse(new AbortHandler(tracker, FIXED_CLOCK), 3), RecordedHistoryFixtures.none()),
                [], new ClaimLossFlag(), new ClaimEpochBook(), OpenedLaws.of(LawBinding.atRevision(CLONE_DIR, GitObjects.HEAD)))

        when:
        def result = execution.run(
                takeOrder(heldByUs(), tracker, runOrder(completingPipeline())), support, new BranchAdoption.AlreadyLocal('PROJ-1'),
                new TaskContext('PROJ-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), []),
                StartStates.at('build'), null)

        then:
        1 * support.revocationSalvageAndPush('PROJ-1') >> leftovers
        1 * tracker.postNote(_, { String note -> note.contains(sentence) })
        1 * tracker.release(_)
        (result as TakeResult.Revoked).note().contains(sentence)

        where:
        leftovers || sentence
        new RevocationLeftovers.KeptOverVerification() || 'its leftovers were kept out of every commit, no salvage commit landed'
        new RevocationLeftovers.Salvaged() || 'Uncommitted work was salvage-committed'
        new RevocationLeftovers.StoppedAfterHarvest() || 'already harvested onto the branch and its box stopped'
    }
}
