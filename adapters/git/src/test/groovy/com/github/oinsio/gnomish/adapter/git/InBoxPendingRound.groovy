package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.git.TaskIdSanitizer
import com.github.oinsio.gnomish.app.port.agent.RoundClose
import com.github.oinsio.gnomish.app.port.git.CurrentRound
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.PendingPollRecord
import com.github.oinsio.gnomish.domain.engine.PendingSubject
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.fake.RoundStates
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.pendingkey.PendingKey
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.Optional

/**
 * The open sandboxed round both in-box pending commit specs drive (design D21 of
 * migrate-verify-to-executor-contract): a factory clone with a registered branch, a local box over it,
 * the round snapshotted by the production snapshot step over the run's cell, and the production
 * persistence over the same cell.
 */
trait InBoxPendingRound implements BareGitRepoFixture {

    static final String TASK = 'PEND-1'
    static final String BRANCH = TaskIdSanitizer.branchName(TASK)
    static final String STATE = '.gnomish-task/state.json'
    /**
     * The seed's {@code state.json}: it carries the denial read position an earlier contract wrote,
     * so every writer in these specs runs over a tip whose document still holds the field (FR10 of
     * fix-egress-denial-channel).
     */
    static final String SEED_STATE =
    '{"stateVersion":1,"egressCursor":{"source":"sha256:guard","position":"2026-11-30T10:00:00.000000001Z"}}'

    abstract Path getTempDir()

    GitProcessRunner runner = new GitProcessRunner()
    Path cloneDir
    LocalBoxEnvironment box
    CurrentRound rounds = new CurrentRound()
    EnvironmentRoundSnapshot snapshotStep
    String snapshot

    /** The round snapshotted under {@code close}: verifiable for a check's pending, pending for the round's own. */
    void setupPendingRound(RoundClose close = RoundClose.VERIFIABLE) {
        cloneDir = initWorkingRepo(tempDir, 'factory-clone')
        Files.createDirectories(cloneDir.resolve('.gnomish-task'))
        Files.writeString(cloneDir.resolve(STATE), SEED_STATE)
        new File(cloneDir.toFile(), 'seed.txt').text = 'seed'
        commitAll(cloneDir)
        gitOutput(cloneDir, 'branch', BRANCH)
        gitOutput(cloneDir, 'update-ref', registerRef(), 'refs/heads/' + BRANCH)
        box = boxOver(new LocalBoxEnvironment(cloneDir, Files.createDirectories(tempDir.resolve('box'))))
        snapshotStep = new EnvironmentRoundSnapshot(box, runner, cloneDir, OpenedRound.reopen(rounds, cloneDir, BRANCH))
        new File(box.workingCopy.toFile(), 'work.txt').text = 'gnome work'
        snapshot = snapshotStep.snapshot(TASK, 'implement', 1, close)
    }

    LocalBoxEnvironment boxOver(LocalBoxEnvironment environment) {
        environment.materialize(BRANCH, null)
        environment
    }

    static String registerRef() {
        'refs/gnomish-factory/' + BRANCH.substring('gnomish/'.length())
    }

    EnvironmentAttemptPersistence persistence(LocalBoxEnvironment environment = box) {
        def gitObjects = GitObjects.open(cloneDir.resolve('.git'), Files.createDirectories(tempDir.resolve('tmp')))
        new EnvironmentAttemptPersistence({
            -> Optional.of(environment)
        }, runner, cloneDir, gitObjects, rounds, ClaimEpochSource.NONE, new VirtualClock())
    }

    TaskState pendingState(String... keys) {
        StartStates.at('implement').withPendingPolls(keys.toList().withIndex().collect { String key, int i ->
            new PendingPollRecord(new PendingSubject.Check(new CheckRef(i, UntrustedText.factory('executor:ci'))), 1, rounds.opened(),
            new PendingKey(key), Instant.parse('2026-11-12T09:00:00Z'), [])
        })
    }

    /** The round's own pending write (design D11 of extract-agent-round-runner): one {@code Round} entry. */
    TaskState roundPendingState(String key) {
        StartStates.at('implement').withPendingPolls([
            new PendingPollRecord(PendingSubject.ROUND, 1, rounds.opened(), new PendingKey(key), Instant.parse('2026-11-24T09:00:00Z'), [])
        ])
    }

    String tip() {
        gitOutput(cloneDir, 'rev-parse', 'refs/heads/' + BRANCH)
    }

    String registered() {
        gitOutput(cloneDir, 'rev-parse', registerRef())
    }

    String parentsOf(String commit) {
        gitOutput(cloneDir, 'rev-list', '--parents', '-n', '1', commit).split(' ').drop(1).join(' ')
    }

    List<String> changedIn(String commit) {
        gitOutput(cloneDir, 'diff-tree', '-r', '--name-only', '--no-commit-id', commit + '^', commit).readLines()
    }
}
