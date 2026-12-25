package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.adapter.git.RegisteredBranchFixture
import com.github.oinsio.gnomish.adapter.git.ServiceCommitMessages
import com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper
import com.github.oinsio.gnomish.adapter.git.state.TaskStateJson
import com.github.oinsio.gnomish.app.git.TaskIdSanitizer
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.serve.SandboxLifecyclePass
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import com.github.oinsio.gnomish.sandbox.environment.ScriptedSandboxDocker
import com.github.oinsio.gnomish.sandbox.environment.StampFixture
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

/**
 * The kill of D20 of model-task-run-aggregate as kill-point rows use it: a kept box left by the
 * round that parked, still standing when the lifecycle commit of the return or the approval lands
 * (no step removes a kept box before a lifecycle write), and the settlement after it (FR17, NFR-R3).
 *
 * <p>The kept guard holds two denials: {@link #UNREPORTED}, which no record reports, and, when the
 * row says so, {@link #CLOSED}, which the closed round's record already carries. The return's
 * commit empties the round list, so only the task's history still records {@link #CLOSED}; the
 * settlement must record {@link #UNREPORTED} alone, once.
 *
 * <p>The three facts of NFR-R3 each row asserts: the box is settled once (its guard read once, its
 * container removed once, every planted object gone), each denial is recorded exactly once (one
 * denials commit, whose list holds {@link #UNREPORTED} alone), and a second pass changes nothing
 * ({@link #footprint} is part of the row's fingerprint).
 *
 * <p>It lives in this package because {@link ContainerRunSupport}'s constructor and {@link
 * ContainerResumePreparation} are package-private.
 */
final class KeptBoxKill implements BareGitRepoFixture, RegisteredBranchFixture {

    /** The start of the kept guard, shared with the scripted probe record. */
    static final String GUARD_START = 'f' * 32

    /** The kept guard's denial no record reports: the one the settlement records. */
    static final String UNREPORTED = '{"gnomish":"egress","v":1,"start":"' + GUARD_START +
    '","seq":2,"type":"deny","kind":"connect","host":"paste.example.com","port":443}\n'

    /** The kept guard's denial the closed round's record already carries. */
    static final String CLOSED = '{"gnomish":"egress","v":1,"start":"' + GUARD_START +
    '","seq":3,"type":"deny","kind":"connect","host":"leak.example.com","port":443}\n'

    /** {@link #CLOSED} as the closed round's record carries it. */
    static final Denial CLOSED_DENIAL = new Denial(new Finding('egress denied: leak.example.com:443', null, null),
    new DenialIdentity(GUARD_START, '3'))

    private static final SandboxProperties SANDBOX =
    new SandboxProperties('gnomish/img', null, null, null, [], false, null, null, null, null, null, null)

    private static final KeptBoxKill FIXTURE = new KeptBoxKill()

    private KeptBoxKill() {}

    /** The kept box's objects for {@code taskId}: box, guard, volume and network of an earlier run. */
    static List<String> objects(String taskId) {
        String key = TaskIdSanitizer.sanitize(taskId)
        [
            "gnomish-box-${key}-old1",
            "gnomish-guard-${key}-old1",
            "gnomish-vol-${key}-old1",
            "gnomish-net-${key}-old1"
        ].collect { it.toString() }
    }

    /** The round that parked left its box kept, its guard holding {@link #UNREPORTED} (and {@link #CLOSED}). */
    static void plant(ScriptedSandboxDocker docker, String taskId, boolean closedRoundDenial) {
        docker.objects.plant(TaskIdSanitizer.sanitize(taskId), *objects(taskId))
        docker.guardRecords = ScriptedSandboxDocker.PROBE_RECORD + UNREPORTED + (closedRoundDenial ? CLOSED : '')
    }

    /** A closed round of {@code build} that failed its check and recorded {@link #CLOSED}. */
    static TaskState closedRound() {
        StartStates.at('build').recordQualityFailure(AttemptRecords.of(0, AttemptRecord.Result.QUALITY_FAILURE,
                Instant.parse('2026-10-08T09:00:00Z'), [], ExecutorUsage.none(), [CLOSED_DENIAL], Stop.none()),
                ExecutorVersions.none())
    }

    /** Commits {@code state} on the task branch of {@code clone}, as a closed round would have, and registers it. */
    static void commitRound(Path clone, String taskId, TaskState state) {
        FIXTURE.commitState(clone, taskId, state)
    }

    /**
     * The settlement a continuation runs after the write: the preparation at the tip's position, in
     * a fresh per-run support over the production supplier of recorded identities, as the next
     * process builds it. It runs no round.
     */
    static Object settle(ScriptedSandboxDocker docker, Path clone, String taskId, ClaimEpochSource epochs, Position position) {
        def runner = new GitProcessRunner()
        def environments = docker.environments(TaskIdSanitizer.sanitize(taskId), clone, SANDBOX,
                clone.resolveSibling('guard'), StampFixture.manual(ScriptedSandboxDocker.PROJECT),
                ContainerTipReader.recordedDenials(runner, clone, taskId))
        def support = new ContainerRunSupport(runner, clone, taskId, environments, SandboxLifecyclePass.NONE, epochs)
        ContainerResumePreparation.prepare(support, false, position, taskId)
    }

    /**
     * What a second pass of the settlement could change: the kept objects still standing, the kept
     * guard's reads and the kept box's removals, and the identities each denials commit recorded.
     */
    static Map footprint(ScriptedSandboxDocker docker, Path clone, String taskId) {
        def kept = objects(taskId)
        [
            keptObjects: docker.objects.of(TaskIdSanitizer.sanitize(taskId)).findAll {
                kept.contains(it)
            } as Set,
            guardReads: guardReads(docker, taskId),
            boxRemovals: docker.runs.count { it == ['rm', '-f', kept[0]] },
            recorded: FIXTURE.recordedByDenialsCommits(clone, taskId),
        ]
    }

    /** The three facts of NFR-R3 after the first pickup; the row's fingerprint holds the third. */
    static void assertSettledOnce(ScriptedSandboxDocker docker, Path clone, String taskId) {
        def footprint = footprint(docker, clone, taskId)
        assert footprint.keptObjects.isEmpty(): 'the kept box was not removed'
        assert footprint.guardReads == 1: "the kept guard was read ${footprint.guardReads} times, not once"
        assert footprint.boxRemovals == 1: "the kept box was removed ${footprint.boxRemovals} times, not once"
        assert footprint.recorded == [['2']]: "the denials were not recorded exactly once: ${footprint.recorded}"
    }

    private static int guardReads(ScriptedSandboxDocker docker, String taskId) {
        String guard = objects(taskId)[1]
        docker.runs.count { it[0] == 'logs' && it.contains(guard) } as int
    }

    /** The denial sequence numbers each denials commit of the branch recorded, oldest first. */
    private List<List<String>> recordedByDenialsCommits(Path clone, String taskId) {
        String subject = ServiceCommitMessages.subject(TaskLifecycleEvent.INTERRUPTED_DENIALS)
        gitOutput(clone, 'log', '--reverse', '--format=%H %s', 'refs/heads/' + TaskIdSanitizer.branchName(taskId))
                .readLines().findAll {
                    it.substring(41) == subject
                }.collect { String line ->
                    String json = gitOutput(clone, 'show', line.substring(0, 40) + ':.gnomish-task/task.json')
                    TaskJsonMapper.readDto(UntrustedText.branchDocument(json)).interruptedRoundDenials().collect {
                        it.identity().at()
                    }
                }
    }

    private void commitState(Path clone, String taskId, TaskState state) {
        def originalBranch = gitOutput(clone, 'rev-parse', '--abbrev-ref', 'HEAD').trim()
        gitOutput(clone, 'checkout', TaskIdSanitizer.branchName(taskId))
        Files.writeString(clone.resolve('.gnomish-task/state.json'),
                TaskStateJson.mapper().writeValueAsString(StateJsonMapper.toDto(state)))
        gitOutput(clone, 'add', '.gnomish-task/state.json')
        gitOutput(clone, '-c', 'user.email=g@b.c', '-c', 'user.name=g', 'commit', '-m', 'state')
        gitOutput(clone, 'checkout', originalBranch)
        registerTip(clone, taskId)
    }
}
