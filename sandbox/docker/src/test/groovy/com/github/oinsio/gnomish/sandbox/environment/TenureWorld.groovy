package com.github.oinsio.gnomish.sandbox.environment

import com.github.oinsio.gnomish.app.git.TaskIdSanitizer
import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.lease.EpochRecordingTracker
import com.github.oinsio.gnomish.app.port.tracker.ClaimResult
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * The world of the tenure specs ({@code TenureOrderSpec}, {@code TenureGrainSpec}; design D15 as
 * amended 2026-11-30 of harden-verification-integrity, task 3.1a): one task's boxes created through
 * the production creation owner over the scripted daemon, every object stamped from one tenure book
 * that the production claim writer ({@link EpochRecordingTracker}) fills and empties, and a pass that
 * lists the objects first and reads the book after, the order D15 gives the sweep.
 */
abstract class TenureWorld extends Specification {

    static final String TASK_ID = 'org/repo#7'
    static final String KEY = TaskIdSanitizer.sanitize(TASK_ID)
    static final TaskRef REF = new TaskRef(TASK_ID)
    static final ClaimEpoch EPOCH = new ClaimEpoch(41L)
    static final long BOUND_SECONDS = 10

    @TempDir
    Path tempDir

    def docker = new ScriptedSandboxDocker()
    def book = new ClaimEpochBook()

    /** The production claim writer over a tracker that issues {@link #EPOCH} and releases quietly. */
    def tracker = new EpochRecordingTracker([
        claim: { TaskRef ref, String instance ->
            new ClaimResult.Acquired(EPOCH)
        },
        release: { TaskRef ref -> },
    ] as Tracker, book)

    /** The scripted daemon with its holds, and the helpers in flight a listing sees. */
    TenureGatedDaemon daemon

    def setup() {
        daemon = new TenureGatedDaemon(docker, BOUND_SECONDS)
    }

    protected def roundBox() {
        environments().roundEnvironment(RoundToken.of('c0ffee'))
    }

    protected ContainerEnvironments environments() {
        def sandbox = new SandboxProperties('gnomish/img', null, null, null, null, false, null, null, null, null, null, null)
        def ownership = RunOwnership.of(OwnershipMode.TRACKED, ScriptedSandboxDocker.PROJECT, StampFixture.INSTANCE, TASK_ID, book)
        docker.environments(KEY, tempDir.resolve('clone'), sandbox, tempDir.resolve('guards'), ownership)
    }

    /** The pass: the objects first — the task's round, judge and verification boxes — the book after. */
    protected TenurePass pass() {
        Map<String, Map<String, String>> listed = [
            KEY,
            KEY + ObjectRoleClassifier.JUDGE_SUFFIX,
            KEY + ObjectRoleClassifier.VERIFICATION_SUFFIX
        ]
        .collectEntries {
            docker.objects.stampsOf(it)
        } + daemon.inFlightNow()
        new TenurePass(listed, book.liveTenures())
    }
}
