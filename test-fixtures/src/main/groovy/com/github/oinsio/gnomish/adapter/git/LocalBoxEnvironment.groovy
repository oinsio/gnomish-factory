package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.sandbox.CapabilityPassport
import com.github.oinsio.gnomish.sandbox.DenialCursor
import com.github.oinsio.gnomish.sandbox.DenialRead
import com.github.oinsio.gnomish.sandbox.DenialRestoration
import com.github.oinsio.gnomish.sandbox.ExecCommand
import com.github.oinsio.gnomish.sandbox.ExecHandle
import com.github.oinsio.gnomish.sandbox.LawDir
import com.github.oinsio.gnomish.sandbox.SealedTree
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.sandbox.environment.HostExecHandle
import com.github.oinsio.gnomish.sandbox.environment.HostTaskExecutionEnvironment
import com.github.oinsio.gnomish.testfixtures.TestChildEnvironment
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import org.jspecify.annotations.Nullable

/**
 * A daemon-free {@link TaskExecutionEnvironment} test double with container semantics over local
 * directories: materialize is a real {@code git clone --no-hardlinks} from the factory clone, exec
 * runs a local subprocess in the box working copy, the file channel is plain files, and harvest is a
 * real fetch from the box into the factory clone's quarantine — the same git transport contract as
 * the container adapter, minus Docker, so the round protocol runs as fast local-bare-repo specs with
 * the git mechanics the Docker-gated suite proves end-to-end. Shared from {@code :test-fixtures}
 * (task 7.7 of make-checkpoint-gate-durable) by the {@code adapters/git} and {@code :bootstrap} specs.
 */
class LocalBoxEnvironment implements TaskExecutionEnvironment, SeedTransferFixture {

    /**
     * The start stamp every exec reports: a fixed instant, not the wall clock (FR21 of
     * supervise-daemon-loops-and-embed-dashboard). A spec whose executor measures a round's wall
     * time against it sets that executor's virtual clock ahead of this instant.
     */
    static final Instant EXEC_STAMP = Instant.parse('2026-01-01T00:00:00Z')

    private final GitProcessRunner runner = new GitProcessRunner()
    private final Path cloneDir
    private final Path boxRoot

    Path workingCopy
    /** The denial cursor this box reports, if a spec scripted one. */
    DenialCursor denialCursor
    private Path scratch
    private String branch
    /** The last seal's directory, handed to every child as the production adapters hand it. */
    private volatile LawDir sealed
    /** How many times this double was materialized: each materialize is a box of its own. */
    private int materialized
    /** Stopped since its last materialize (D13 of harden-verification-integrity): runs and receives nothing. */
    boolean stopped

    LocalBoxEnvironment(Path cloneDir, Path boxRoot) {
        this.cloneDir = cloneDir
        this.boxRoot = boxRoot
    }

    /**
     * A box created for one round (design D11 of harden-verification-integrity): a fresh clone in a
     * directory of its own, so a fixture that hands one double to every round of a run — the round
     * box asks its factory again for each new round token — still gives each round a new box, never
     * the working copy an earlier round left. The first materialize keeps the {@code work} directory.
     */
    @Override
    void materialize(String branch, @Nullable String commitPin) {
        this.branch = branch
        stopped = false
        sealed = null
        String suffix = materialized++ == 0 ? '' : '-' + materialized
        workingCopy = boxRoot.resolve('work' + suffix)
        seedClone(boxRoot, cloneDir.toString(), workingCopy, '--no-hardlinks', '--single-branch', '--branch', branch)
        // The box's own configuration, as the seed script writes it in a container (NG6 of
        // own-git-invocation-policy) — a fixture write, so not through the refusing runner.
        FixtureGitConfig.removeRemote(workingCopy, 'origin')
        FixtureGitConfig.set(workingCopy, 'user.name', 'gnome')
        FixtureGitConfig.set(workingCopy, 'user.email', 'gnome@sandbox.local')
        FixtureGitConfig.set(workingCopy, 'gc.auto', '0')
        if (commitPin != null) {
            runner.run(workingCopy, 'reset', '--hard', commitPin)
        }
        scratch = Files.createDirectories(boxRoot.resolve('scratch' + suffix))
    }

    @Override
    ExecHandle exec(ExecCommand command) {
        assert !stopped: 'a stopped box runs nothing'
        def builder = new ProcessBuilder(command.command())
        builder.directory(workingCopy.toFile())
        command.stderr().applyTo(builder)
        // The production host adapter's composition, not a copy of it (D14 of make-checkpoint-gate-durable):
        // nothing of the test JVM's environment is inherited; then the sealed law directory (D8 as amended).
        builder.environment().clear()
        def composed = TestChildEnvironment.hostAllowlist().compose(HostTaskExecutionEnvironment.BASE_ENV_NAMES, command.env())
        builder.environment().putAll(LawDir.carried(composed, sealed))
        def process = builder.start()
        if (command.stdin() != null) {
            process.outputStream.withStream {
                it.write(command.stdin().getBytes(StandardCharsets.UTF_8))
            }
        } else {
            process.outputStream.close()
        }
        new HostExecHandle(process, EXEC_STAMP)
    }

    @Override
    void putFile(String path, byte[] content) {
        assert !stopped: 'a stopped box receives nothing'
        def resolved = workingCopy.resolve(path)
        Files.createDirectories(resolved.parent)
        Files.write(resolved, content)
    }

    @Override
    Optional<byte[]> readFile(String path, long sizeCap) {
        def resolved = workingCopy.resolve(path)
        Files.isRegularFile(resolved) ? Optional.of(Files.readAllBytes(resolved)) : Optional.<byte[]> empty()
    }

    /**
     * The sealed tree as plain files under the scratch root's law directory, replaced whole on every
     * call (FR1 of harden-verification-integrity). Unsealed: the double's directories die with the
     * spec's temporary directory, which a read-only tree would outlive; the seal itself is the
     * adapters' and is held by {@code SealedTreeContractSpec}.
     */
    @Override
    LawDir sealTree(SealedTree tree) {
        def dir = scratch.resolve(LawDir.NAME)
        dir.toFile().deleteDir()
        tree.paths().each { path ->
            def file = dir.resolve(path)
            Files.createDirectories(file.parent)
            Files.write(file, tree.content(path))
        }
        Files.createDirectories(dir)
        sealed = new LawDir(dir.toAbsolutePath().toString())
    }

    /**
     * The harvest the container adapter performs, over a local path instead of the {@code ext::}
     * transport: the box's branch lands in the task's quarantine, forced, and never on the task
     * branch — the admission moves the branch (design D18 of tighten-spec-contract). The refspec is
     * the transfer owner's own ({@link ContainerHarvestFetch#quarantine}).
     */
    @Override
    void harvest() {
        assert !stopped: 'nothing is fetched from a stopped box'
        def refspec = ContainerHarvestFetch.quarantine(branch).harvestRefspec(branch).value()
        def fetch = seedFetch(cloneDir, workingCopy.toString(), refspec, '--no-recurse-submodules')
        if (fetch.exitCode() != 0) {
            throw new HarvestFailedException(branch, fetch.stderr())
        }
    }

    @Override
    void stop() {
        stopped = true
    }

    @Override
    void dispose() {}

    @Override
    String scratchRoot() {
        scratch.toString()
    }

    @Override
    CapabilityPassport passport() {
        CapabilityPassport.container()
    }

    /** Whatever a spec scripted as this box's denial read position (FR5 of fix-denial-report-attachment). */
    @Override
    Optional<DenialCursor> denialCursor() {
        Optional.ofNullable(denialCursor)
    }

    /**
     * Positions this box's denial source at the offered cursor, the way a live guard does when the
     * offer names its own source — so a spec can observe a restore that actually landed, rather
     * than only that a call was made (FR6 of fix-denial-attribution-durability).
     */
    @Override
    void restoreDenials(DenialRestoration restoration) {
        restoration.position().ifPresent { denialCursor = it }
    }

    /**
     * This box's denial read, paired with whatever position a spec scripted (design D7 of
     * fix-denial-attribution-durability): a local box has no egress guard, so the findings are
     * always empty while the position is the one under test.
     */
    @Override
    DenialRead readDenials() {
        new DenialRead(List.of(), denialCursor())
    }
}
