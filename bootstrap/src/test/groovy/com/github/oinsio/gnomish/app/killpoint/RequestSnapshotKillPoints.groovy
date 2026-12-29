package com.github.oinsio.gnomish.app.killpoint

import com.github.oinsio.gnomish.adapter.agent.ResumeVerificationStageExecutor
import com.github.oinsio.gnomish.adapter.git.RoundBox
import com.github.oinsio.gnomish.adapter.git.RoundSubject
import com.github.oinsio.gnomish.adapter.git.SandboxRoundEnvironmentSource
import com.github.oinsio.gnomish.adapter.git.SnapshotTipCheck
import com.github.oinsio.gnomish.app.git.TaskIdSanitizer
import com.github.oinsio.gnomish.app.port.git.CurrentRound
import com.github.oinsio.gnomish.app.workspace.DirectoryWorkspace
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.EntryExplanation
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.Replies
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.gitobjects.CommitIdentity
import com.github.oinsio.gnomish.gitobjects.CommitMetadata
import com.github.oinsio.gnomish.gitobjects.CommitRequest
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.gitobjects.TreeEdit
import com.github.oinsio.gnomish.sandbox.AdapterBinding
import com.github.oinsio.gnomish.sandbox.BindingNames
import com.github.oinsio.gnomish.sandbox.CapabilityPassport
import com.github.oinsio.gnomish.testfixtures.TestLaws
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger

/**
 * The round-token kill window as a table row (FR15, NFR-R4 of make-checkpoint-gate-durable, design
 * D10), container medium: a round that asked lands 1. its snapshot commit — the request at the
 * token path, the token in the subject — and 2. its state commit. A kill after 1 freezes the
 * {@code PendingVerification} sub-state (a tip whose subject is a snapshot); its recovery owner is
 * {@link ResumeVerificationStageExecutor}, which re-raises the request {@link SnapshotTipCheck}
 * read from the snapshot's tree — roll forward, no agent round, no attempt burned. The state
 * commit after it is D3's window (the stop on the record), owned by the gate rows, so this row has
 * the one kill point.
 *
 * <p>The pickup is the resume path's own pieces, not a re-implementation: the token is minted by
 * {@link SandboxRoundEnvironmentSource#openRound}, the snapshot read by {@link SnapshotTipCheck},
 * the request mapped by {@link ResumeVerificationStageExecutor}; the escalation it records is the
 * engine's park outcome, whose tracker delivery {@link ParkKillPoints} owns. The epilogue answers
 * the question and opens the next round through the same owner: it is handed a path under its own
 * token, and reads nothing, though the answered request may still be on the tip.
 */
final class RequestSnapshotKillPoints {

    static final String STAGE = 'build'

    static final String REQUEST = '{"kind":"decision-request","question":"which db?","options":["pg","sqlite"]}'

    static final String REPLY = 'pg'

    private RequestSnapshotKillPoints() {}

    /**
     * @param medium the branch medium's name, as an assertion message shows it
     * @param world builds a freshly created, claimed task in that medium
     */
    static KillPointTransition transition(String medium, Closure world) {
        // Agent rounds the pickup ran; reset with the world, so no window inherits another's tally.
        def agentRounds = new AtomicInteger()
        new KillPointTransition(
                name: "${medium} decision request in a snapshot",
                steps: [
                    'the snapshot commit carrying the request'
                ],
                world: {
                    agentRounds.set(0)
                    world.call()
                },
                step: { KillPointWorld w, int index -> snapshotAsking(w) },
                shape: { KillPointWorld w -> w.shape() },
                pickup: { KillPointWorld w -> pickup(w, agentRounds) },
                fingerprint: { KillPointWorld w -> w.fingerprint() },
                invariant: { KillPointWorld w ->
                    assert agentRounds.get() == 0: 'the pickup replayed the round instead of re-raising its request'
                    assert w.tipTask().lastEscalation().toString().contains('which db?')
                },
                epilogue: { KillPointWorld w -> answerThenNextRound(w) },
                frozenShapes: ['Created'],
                converged: 'Parked')
    }

    /** The round opens through the token's one owner, the gnome asks, the in-box snapshot lands it. */
    private static void snapshotAsking(KillPointWorld world) {
        def rounds = new CurrentRound()
        def round = roundSource(world, rounds).openRound(request(world, 0))
        String ref = 'refs/heads/' + TaskIdSanitizer.branchName(world.taskId)
        def objects = GitObjects.open(world.repoDir, Files.createDirectories(world.repoDir.resolveSibling('snapshot-index')))
        def tip = objects.resolveRef(ref).get()
        String register = 'refs/gnomish-factory/' + TaskIdSanitizer.sanitize(world.taskId)
        def identity = new CommitIdentity('gnome', 'gnome@sandbox.local')
        def now = Instant.parse('2026-01-01T00:00:00Z')
        objects.commit(new CommitRequest(ref, Optional.of(tip), tip,
                [
                    new TreeEdit.PutFile(round.answerFilePath().toString(), REQUEST.getBytes(StandardCharsets.UTF_8))
                ],
                new CommitMetadata(identity, now, identity, now, RoundSubject.snapshot(STAGE, 0, rounds.opened())),
                // The snapshot is a closing commit: it lands with its register in one transaction,
                // as the admission lands an in-box snapshot (design D13, D18 of tighten-spec-contract).
                new CommitRequest.Alongside(register, objects.resolveRef(register))))
    }

    /**
     * The resume path's interrupted-verification arm: a snapshot tip is re-verified without an agent
     * round, and a request it carries is re-raised and parked as the engine parks a {@code
     * DecisionNeeded}. Any other tip — the parked one included — is not this owner's, so a second
     * pass does nothing.
     */
    private static void pickup(KillPointWorld world, AtomicInteger agentRounds) {
        def pending = new SnapshotTipCheck(world.runner, world.repoDir).inspect(world.taskId)
        if (pending.isEmpty()) {
            return
        }
        def agent = { StageExecutor.Request r ->
            agentRounds.incrementAndGet()
            throw new AssertionError('no agent round may run for a pending verification')
        } as StageExecutor
        def result = new ResumeVerificationStageExecutor(agent, pending.get())
                .execute(request(world, pending.get().round()))
        if (result.answer() instanceof ExecutionResult.DecisionRequest) {
            world.store.apply(world.taskId, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(StartStates.at(STAGE), FinalContextFixture.ANY,
                    new EscalationReport.DecisionNeeded(result.answer().question(), ConsultOptions.ofGnome(result.answer().options())))), TrackerWrite.OWED))
        }
    }

    /**
     * The answer restarts the stage at attempt 0 — the same key as the asking round — and the next
     * round, opened by the owner on the answer's tip, reads exactly its own token path: nothing.
     */
    private static void answerThenNextRound(KillPointWorld world) {
        world.store.apply(world.taskId, Replies.returned(new Decision(REPLY, null, null, null, DecisionScope.TASK), RuleFreeLaw.DEFINITION))
        def rounds = new CurrentRound()
        def next = roundSource(world, rounds).openRound(request(world, 0))
        assert next.environment().readFile(next.answerFilePath().toString(), 1).isEmpty():
        'the next round\'s own path holds the answered request'
        assert next.answerFilePath().toString().endsWith("-${rounds.opened().commit()}.json")
    }

    private static SandboxRoundEnvironmentSource roundSource(KillPointWorld world, CurrentRound rounds) {
        def roundBox = new RoundBox({ RoundToken served ->
            new TipTreeEnvironment(world.repoDir)
        },
        world.runner, world.repoDir, world.taskId, rounds)
        // A tip-tree box is read-only and holds no law tree; the seal is recorded only.
        new SandboxRoundEnvironmentSource(roundBox, TestLaws.recording(), world.runner, world.repoDir, world.taskId, rounds, new VirtualClock())
    }

    private static StageExecutor.Request request(KillPointWorld world, int attempt) {
        new StageExecutor.Request(
                new TaskContext(world.taskId, UntrustedText.tracker('title'), UntrustedText.tracker('body'), []),
                stage(), new DirectoryWorkspace(world.repoDir.parent), attempt, [], new EntryExplanation.NoReason())
    }

    private static StageDefinition stage() {
        new StageDefinition(STAGE, 'purpose', [], [],
        new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'model-x', [:]),
        'instructions.md', [], new AutonomyLimits(3), AdvancementMode.AUTO)
    }
}
