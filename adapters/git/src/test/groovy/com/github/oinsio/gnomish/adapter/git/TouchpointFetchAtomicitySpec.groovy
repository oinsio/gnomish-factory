package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.gittransfer.GitTransfer
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR13, NFR-S2 of tighten-spec-contract (design D13 as amended 2026-10-13) and FR20 of
 * harden-verification-integrity (design D24 as amended 2026-12-03), on real git and a bare origin:
 * the touchpoint fetch's branch refspec is forced, so the rejection that is still possible is the
 * clone failing to write the tracking ref — here a ref standing under its name — and because the
 * fetch is atomic, the forced register beside it does not land either. Without {@code --atomic}
 * git would still write the register, leaving a register newer than the branch the clone holds.
 * Git prints the line of each ref before it gives up (design D2 of fix-torn-pair-read), so the
 * failed fetch also shows that a report counts only after a zero exit.
 *
 * <p>Measured on both ref backends. The touchpoint fetch refuses a clone off the factory's backend
 * before it fetches ({@link FactoryCloneRefFormat}), so on the files backend the spec runs the very
 * transfer the touchpoint fetch built for the reftable clone, recorded as it ran.
 */
class TouchpointFetchAtomicitySpec extends Specification implements BareGitRepoFixture {

    private static final String TASK = 'T-1'
    private static final String BRANCH = 'gnomish/T-1'
    private static final String TRACKING = 'refs/remotes/origin/gnomish/T-1'
    private static final String UNDER_TRACKING = TRACKING + '/x'
    private static final String REGISTER = 'refs/gnomish-factory/T-1'
    private static final String REGISTER_COPY = {
        FactoryRegisterRefs.of(TASK).trackingName()
    }()

    @TempDir
    Path tempDir

    /** A runner that keeps the transfers it ran, so the same argv can be replayed elsewhere. */
    private static final class RecordingRunner implements GitRunner {
        final GitProcessRunner real = new GitProcessRunner()
        final List<GitTransfer> transfers = []

        @Override
        GitCommandResult run(Path cwd, String... args) {
            real.run(cwd, args)
        }

        @Override
        GitCommandResult run(Path cwd, GitTransfer transfer) {
            transfers << transfer
            real.run(cwd, transfer)
        }

        @Override
        GitCommandResult run(Path cwd, RefTransaction transaction) {
            real.run(cwd, transaction)
        }
    }

    /**
     * A clone on {@code format} that fetched origin's pair at {@code tip}, then holds a ref standing
     * under the tracking name in place of the tracking ref itself.
     */
    private Path cloneWithRefUnderTracking(Path origin, String format, String tip, String landedRegister) {
        Path clone = tempDir.resolve("clone-${format}")
        assert gitExitCode(tempDir, 'init', '-q', "--ref-format=${format}", clone.toString()) == 0
        assert gitOutput(clone, 'rev-parse', '--show-ref-format') == format
        FixtureGitConfig.addRemote(clone, 'origin', origin.toString())
        assert fetchFromOrigin(clone, "+refs/heads/${BRANCH}:${TRACKING}").exitCode() == 0
        gitOutput(clone, 'update-ref', landedRegister, tip)
        gitOutput(clone, 'update-ref', '-d', TRACKING)
        gitOutput(clone, 'update-ref', UNDER_TRACKING, tip)
        clone
    }

    // Scenario: git/git-task-persistence / A rejected branch update leaves the register unmoved
    // Scenario: git/git-task-persistence / A fetch that printed its lines and then failed observed nothing
    def "FR13, FR20: a branch update the clone cannot write leaves the tracking name and the register where they were, on both ref backends — #landing"() {
        given: 'origin holds the branch and its register at one commit, and both clones fetched the pair'
        def runner = new RecordingRunner()
        def writer = initTaskWorkingRepo(tempDir, TASK)
        def origin = addConvergedOrigin(writer, tempDir)
        def first = currentHead(writer)
        assert runner.run(writer, 'push', 'origin', "${first}:${REGISTER}").exitCode() == 0
        def landed = landing == TouchpointFetch.Landing.IN_PLACE ? REGISTER : REGISTER_COPY
        def reftable = cloneWithRefUnderTracking(origin, 'reftable', first, landed)
        def files = cloneWithRefUnderTracking(origin, 'files', first, landed)

        and: 'origin moves the branch and the register forward, a fast-forward'
        commit(writer, 'b.txt', 'second')
        def second = currentHead(writer)
        assert runner.run(writer, 'push', 'origin', "${second}:refs/heads/${BRANCH}", "${second}:${REGISTER}").exitCode() == 0

        when: 'the touchpoint fetch runs in the reftable clone, and its own transfer in the files clone'
        def seen = new TouchpointFetch(runner).fetch(reftable, TASK, BRANCH, landing)
        assert runner.transfers.size() == 1
        def onFiles = runner.real.run(files, runner.transfers[0])

        then: 'the fetch reports the rejection with the ref it could not write, and origin was not observed'
        seen instanceof OriginObservation.Unobserved
        def onReftable = (seen as OriginObservation.Unobserved).fetch()
        [onReftable, onFiles].every { result ->
            result.exitCode() != 0 && result.stderr().contains("'${UNDER_TRACKING}' exists; cannot create '${TRACKING}'")
        }

        and: 'FR3 of fix-torn-pair-read: it had printed the values it meant to write, and they were not taken'
        [onReftable, onFiles].every { result ->
            FetchReport.landed(TRACKING, result.stdout()) == Optional.of(second) &&
            FetchReport.landed(landed, result.stdout()) == Optional.of(second)
        }

        and: 'on both backends neither ref moved: no tracking ref, the ref under its name and the register as they were'
        [reftable, files].every { clone ->
            gitExitCode(clone, 'rev-parse', '--verify', '--quiet', TRACKING) != 0 &&
            gitOutput(clone, 'rev-parse', UNDER_TRACKING) == first &&
            gitOutput(clone, 'rev-parse', landed) == first
        }

        where:
        landing << [
            TouchpointFetch.Landing.TRACKING,
            TouchpointFetch.Landing.IN_PLACE
        ]
    }
}
