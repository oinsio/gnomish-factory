package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.sandbox.StderrPolicy;
import com.github.oinsio.gnomish.subprocess.ChildOutput;
import com.github.oinsio.gnomish.subprocess.CutCaptureException;
import com.github.oinsio.gnomish.subprocess.Drain;
import com.github.oinsio.gnomish.subprocess.ProcessSupervisor;
import com.github.oinsio.gnomish.subprocess.StdinSource;
import com.github.oinsio.gnomish.subprocess.Supervision;
import com.github.oinsio.gnomish.subprocess.Termination;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.UncheckedIOException;
import java.time.Duration;

/**
 * One bounded factory exec into a task container that the factory waits out and reads whole — the
 * file channel's writes and reads ({@link ContainerFileChannel}) and the sealed tree's one root exec
 * ({@link ContainerSealedTree}) — as opposed to a gnome-product process, which the caller streams.
 *
 * <p>Both exec pipes are read as non-parking {@link ChildOutput}s on {@link Drain}s, concurrently
 * with the wait (design D2 of bound-subprocess-commands; D1, D2 of make-pipe-reads-non-parking): a
 * read to the end on the calling thread would let a hung in-box command hold the operation ahead of
 * any supervision. The drains are joined with the {@link DockerCli} supervisor's post-exit bound, and
 * one a holder still feeds there is stopped — no pipe is closed (D3, D4) — and judged by {@link
 * CutCaptureException#refuses} (design D15 as amended 2026-10-17, D17 of
 * fix-terminal-receipt-convergence).
 *
 * <p>The exec's wait and kill go through the shared subprocess supervisor (design D11 of
 * bound-subprocess-commands), so an interrupted operation ends as a named {@link Termination},
 * reported as an {@link InterruptedIOException}, never as an exit code an in-box script could
 * choose. Moved out of {@code ContainerFileChannel} when the sealed tree became its second user
 * (FR1 of harden-verification-integrity).
 *
 * <p>Implements FR11 of bound-subprocess-commands; FR17, FR19, FR23 of
 * fix-terminal-receipt-convergence; FR1, FR3 of make-pipe-reads-non-parking.
 */
final class InBoxExec {

    private final DockerCli docker;

    InBoxExec(DockerCli docker) {
        this.docker = docker;
    }

    /**
     * Starts {@code launch}, drains both pipes concurrently with the supervised wait, and joins them
     * under the supervisor's post-exit bound. An interrupted wait kills and reaps the tree and leaves
     * the flag set; the flag is read after the joins, so a join it cut short fails the operation too
     * rather than handing back a prefix (FR11 of bound-subprocess-commands). A drain stopped at the
     * bound is judged by {@link CutCaptureException#refuses}: after a clean exit with code zero the
     * operation fails, the stream named in {@link CutCaptureException#notice}; otherwise the cut
     * rides the failure's stderr.
     *
     * @param launch the exec, built by the environment's {@link ContainerExecLaunches}
     * @param stdin the exec's input, the one {@code launch} was built for
     * @param what the operation, as its failures name it
     */
    Result run(DockerExecLaunch launch, StdinSource stdin, String what) {
        Process process = docker.start(launch, StderrPolicy.PIPED, stdin);
        Drain stdout = Drain.start(ChildOutput.stdout(process), "channel-stdout");
        Drain stderr = Drain.start(ChildOutput.stderr(process), "channel-stderr");
        ProcessSupervisor supervisor = docker.supervisor();
        Supervision supervision = supervisor.await(process, null);
        Duration bound = supervisor.postExitBound();
        boolean cut = Drain.joinAll(bound, stdout, stderr);
        HostSweep.after(process, what); // D19: the docker client's group, on every termination
        if (supervision.termination() != Termination.EXITED
                || Thread.currentThread().isInterrupted()) {
            throw new UncheckedIOException(new InterruptedIOException(
                    what + " did not complete: the wait was interrupted and the exec was killed"));
        }
        int code = supervision.exitCode();
        IOException broken = stdout.failure();
        if (broken != null) {
            // A stopped drain fails nothing (no pipe is closed, D3): a failure is a stream that broke.
            throw new UncheckedIOException("could not read " + what + " output", broken);
        }
        String diagnostics = stderr.captured();
        if (cut) {
            String notice = CutCaptureException.notice(stdout, stderr, bound);
            if (CutCaptureException.refuses(Termination.EXITED, code, cut)) {
                throw new UncheckedIOException(what + " " + notice, new IOException(notice));
            }
            diagnostics = CutCaptureException.withNotice(diagnostics, notice);
        }
        return new Result(code, stdout, diagnostics);
    }

    /**
     * The nonzero-exit failure, carrying whatever the in-box command wrote to stderr — without it,
     * "failed with exit 1" left an operator to re-run the exec by hand to learn which command refused,
     * and why (NFR-O1 of bound-subprocess-commands).
     */
    static IOException failure(String what, Result exec) {
        String detail = exec.stderr().strip();
        String suffix = detail.isEmpty() ? "" : "; stderr: " + detail;
        return new IOException(what + " failed with exit " + exec.code() + suffix);
    }

    /**
     * One finished exec: the code it chose, its joined stdout drain, and its stderr as diagnostics.
     *
     * @param code the exit code
     * @param stdout the joined stdout drain
     * @param stderr the stderr, with a cut notice when one applies
     */
    record Result(int code, Drain stdout, String stderr) {}
}
