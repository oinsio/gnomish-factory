package com.github.oinsio.gnomish.sandbox;

import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The single opaque port through which the factory owns a task's working-copy
 * lifecycle, runs every gnome-product process, and moves factory-authored files
 * to and from the environment (design D1). One host adapter and one container
 * adapter (later task group) implement it today; Colima-VM, k8s, and microVM
 * adapters follow as swaps behind the same contract.
 *
 * <p>The contract is host-agnostic: it speaks git transport and streams, and
 * SHALL NOT assume a filesystem shared between factory and environment. A
 * "volume path on disk" is a private detail of the local adapter, never part of
 * this interface. There is deliberately <em>no</em> snapshot operation — an
 * image of a gnome-touched environment must be impossible by construction (D1).
 *
 * <p>File operations ({@link #putFile}, {@link #readFile}) are valid only
 * between rounds, never mid-round, and their paths are factory-chosen strings
 * that resolve under one of two environment-owned roots: the working copy, or
 * the per-environment scratch area exposed by {@link #scratchRoot()}. Content
 * received from the environment is inert data — never executed, never
 * interpolated into commands, refspecs, or paths, never materialized as a
 * factory-owned file (NFR-S3).
 *
 * <p>Implements FR1, FR2, FR3, FR4, FR14 of add-sandbox-core; FR1 of
 * harden-verification-integrity ({@link #sealTree}).
 */
public interface TaskExecutionEnvironment {

    /**
     * Prepares the working copy on {@code branch}, pinned at {@code commitPin}
     * when given (default: the branch tip) — the single operation behind
     * fresh-box verification, sandboxed judge environments, and
     * {@code --discard-work}. The pin is always factory-chosen; a caller SHALL
     * never pass a name or SHA that originated inside an environment.
     *
     * <p>An adapter that preserves the pre-change host protocol MAY already hold
     * the working copy checked out on {@code branch} at {@code commitPin} (the
     * factory git runner did so before constructing the environment); in that
     * case {@code branch}/{@code commitPin} assert the state the working copy is
     * expected to already be in, and materialize adopts it rather than fetching
     * afresh. The container and other isolated adapters materialize from the
     * branch alone (they share no filesystem with the factory), so for them the
     * arguments drive the checkout. See {@code HostTaskExecutionEnvironment}.
     *
     * @param branch the task branch to prepare; never null
     * @param commitPin a factory-chosen commit to pin the working copy at, or
     *     {@code null} for the branch tip
     */
    void materialize(String branch, @Nullable String commitPin);

    /**
     * Runs {@code command} against the working copy and returns a live handle to
     * the started process (streamed output, exit control). This is the sole
     * process-launch seam: no factory code path may spawn a gnome-product
     * process over a working copy directly (FR4).
     *
     * @param command the process to run; never null
     * @return a handle to the started process; never null
     * @throws ProcessStartException if the process could not be started
     */
    ExecHandle exec(ExecCommand command);

    /**
     * Writes a factory-authored file at the factory-chosen {@code path}, which
     * SHALL resolve under the working copy or the scratch root. Runs as the
     * in-box task user, never root.
     *
     * @param path the factory-chosen path, under the working copy or scratch
     *     root; never null
     * @param content the exact bytes to write; never null
     */
    void putFile(String path, byte[] content);

    /**
     * Reads at most {@code sizeCap} bytes of the file at the factory-chosen
     * {@code path} (under the working copy or scratch root), returning empty
     * when the file is absent. The content is bounded and never materialized as
     * a factory-owned file (NFR-S3).
     *
     * @param path the factory-chosen path to read; never null
     * @param sizeCap the maximum number of bytes to return; must be positive
     * @return the bounded content, or empty when the file is absent
     */
    Optional<byte[]> readFile(String path, long sizeCap);

    /**
     * Writes the whole {@code tree} under the adapter's factory-owned law directory, outside the
     * working copy, and seals it before returning: afterwards the task
     * user can read and execute every entry and write none — no file changes, none is added or
     * removed (design D1 of harden-verification-integrity). The directory then holds exactly the
     * tree's files, byte for byte; whatever an earlier seal left there is replaced, so a re-run with
     * the same tree finds the same content (NFR-R1). Valid between rounds, like {@link #putFile},
     * which this operation leaves unchanged: the sealing is what {@code putFile}'s channel cannot do.
     *
     * <p>Host adapter: the directory is {@link LawDir#NAME} of the host scratch area, outside the
     * working copy, every entry at mode 0555. Container adapter: the directory is the fixed {@code
     * /gnomish-law}, outside {@code /gnomish}, whose parent is owned by root, so no directory on its
     * path is writable by the task user; the tree is written and sealed by one exec running as root
     * that creates and writes only that directory (NFR-S3), every entry owned by root at mode 0555,
     * while every other exec runs as the task user.
     *
     * <p>Implements FR1, NFR-S1, NFR-S3, NFR-R1 of harden-verification-integrity.
     *
     * @param tree the files to seal; never null, may be empty
     * @return the sealed directory, as a path valid within the environment; never null
     */
    LawDir sealTree(SealedTree tree);

    /**
     * Makes the task branch fetchable by the factory (container adapter: a
     * fast-forward-only fetch from the environment; host adapter: a no-op, the
     * branch is already in the factory clone). Precedes any push (FR5).
     */
    void harvest();

    /**
     * Stops the environment and keeps it (design D13 of harden-verification-integrity, as amended
     * 2026-12-02; ADR 0021, AwaitingVerdict): no process of it runs any more, and what it holds stays
     * for {@link #dispose()} or for the keep. A second call is a no-op, and a stopped environment is
     * never started again: the factory writes nothing into it and runs nothing in it afterwards.
     *
     * <p>Container adapter: the box's container is stopped, its volume and network kept, as the keep
     * stops one box. Host adapter: nothing to do — a host round leaves no process behind its exec.
     *
     * <p>Implements FR8, NFR-R5 of harden-verification-integrity.
     */
    void stop();

    /** Tears the environment down; SHALL be idempotent and remove all scratch content (NFR-R2). */
    void dispose();

    /**
     * The per-environment scratch root — a factory-writable location outside the
     * working copy for protocol files (e.g. findings) that must never dirty the
     * working copy or be harvested. The factory composes paths under this root
     * to hand to {@link #putFile}/{@link #readFile}. Scratch content dies with
     * {@link #dispose()}.
     *
     * @return the scratch root as a path string valid within the environment;
     *     never null
     */
    String scratchRoot();

    /**
     * This adapter's capability passport, reconciled fail-closed against a
     * stage's declared needs before the stage runs (FR14).
     *
     * @return the passport; never null
     */
    CapabilityPassport passport();

    /**
     * Confirms the egress guard still runs, without restarting it (design D14 of
     * tighten-spec-contract): called at each round's close and before the next round in the same
     * environment, so a round whose guard died is an infrastructure failure, never graded. The
     * restart stays with the next materialize (NFR-R1 of add-sandbox-core). Not
     * {@link #readDenials()}: that read is fail-open, and a dead guard reads like a quiet one.
     * An environment without a guard has nothing to probe and returns.
     *
     * @throws RuntimeException an infrastructure failure naming the guard, when it is not running
     */
    default void probeGuard() {
        // No egress guard: nothing to probe. Overridden by guarded environments.
    }

    /**
     * The egress denials this environment recorded since the previous call —
     * the per-round delta, so a consumer asking at round close receives exactly
     * that round's denials and never an earlier round's again — together with
     * the read position that stands after it.
     *
     * <p>Findings and position come back as one value on purpose (design D7 of
     * fix-denial-attribution-durability): the position may become durable only
     * through the same call that persists the record carrying these findings, so
     * it can lag that record but never lead it. A caller that persists the
     * findings without the position degrades to a re-read; a caller that could
     * persist the position without the findings would lose them silently, and
     * this shape denies it the chance.
     *
     * <p>Host-agnostic by construction: an environment without an egress guard
     * has nothing to report and answers with {@link DenialRead#none()}, which is
     * a truthful answer rather than a missing capability. Read-back is
     * best-effort — an unreadable or missing denial source yields no findings and
     * SHALL never fail the round, the attempt, or the report (NFR-R1); denial
     * observability must not take a healthy round down.
     *
     * <p>Implements FR1, NFR-R1 of fix-denial-report-attachment; FR3 of
     * fix-denial-attribution-durability.
     *
     * @return the denials recorded since the previous call and the position after
     *     it; never null, possibly empty
     */
    default DenialRead readDenials() {
        return DenialRead.none();
    }

    /**
     * The environment's current denial read position — the position the last
     * {@link #readDenials()} left behind, unchanged by asking. Read by a writer
     * that persists a record whose denials were drained earlier in the round (the
     * {@code cannotExecute} escalation park, FR3 of
     * fix-denial-attribution-durability), so the position rides that record's own
     * commit; a fresh read here would consume denials no record is going to carry
     * ({@link #restoreDenials}).
     *
     * <p>Empty when the environment has no denial source, or has not read one yet
     * — there is then no position a later lease could resume from, and reading
     * from the source's beginning is the correct start.
     *
     * <p>Implements FR5 of fix-denial-report-attachment.
     *
     * @return the current cursor; never null, possibly empty
     */
    default Optional<DenialCursor> denialCursor() {
        return Optional.empty();
    }

    /**
     * Offers what an earlier lease already recorded on the task branch — the read
     * position it committed and the identities of the denials it committed with it
     * — so this lease reports its own denials instead of replaying every denial the
     * source still holds. Valid only before the first {@link #readDenials()} call of
     * this environment.
     *
     * <p>An offer is not an instruction: the environment SHALL apply the position
     * only if {@link DenialCursor#source()} identifies its own live denial source,
     * and SHALL ignore it otherwise (a resume on another machine, or onto a
     * recreated source) — a foreign position could silently filter out real
     * denials. When the position does not apply, the recorded identities still do:
     * the read falls back to the source's whole tail and merges away exactly the
     * events already recorded (FR7, design D3), so a lost position costs a re-read
     * rather than a duplicated report. An environment without a denial source
     * ignores the offer entirely.
     *
     * <p>Implements FR5 of fix-denial-report-attachment; FR4, FR7 of
     * fix-denial-attribution-durability.
     *
     * @param restoration what the branch tip records about denials already reported; never null
     */
    default void restoreDenials(DenialRestoration restoration) {
        // No denial source: nothing to position and nothing to merge against. Overridden by
        // guarded environments.
    }
}
