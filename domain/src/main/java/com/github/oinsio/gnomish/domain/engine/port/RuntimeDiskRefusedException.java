package com.github.oinsio.gnomish.domain.engine.port;

import java.io.Serial;
import java.util.Locale;

/**
 * The container runtime has too little free space for a box (design D17 as amended 2026-12-02 of
 * harden-verification-integrity): the typed operator-precondition refusal of the runtime-disk
 * condition, thrown before a box is created when the free bytes or inodes stay under the
 * thresholds after the factory disposed its own unowned leftovers.
 *
 * <p>A {@link RunEndingRefusal}: the engine's catch sites rethrow it by that supertype before they
 * classify anything (the round runner, the verify orchestrator, and the check bindings one layer
 * out; design D3 of add-subscription-limit-gate): met anywhere in a run it ends the run as an unmet
 * operator precondition, never as a round's or a check's infrastructure failure.
 * {@code OperatorPreconditionRefusals} names it, by this concrete type, the {@code RUNTIME_DISK}
 * precondition.
 *
 * <p>Its message is the operator's line: the free and the required space, and the command that
 * shows what holds it.
 *
 * <p>Implements FR14, UX3 of harden-verification-integrity; FR4 of add-subscription-limit-gate.
 */
public final class RuntimeDiskRefusedException extends RunEndingRefusal {

    @Serial
    private static final long serialVersionUID = 1L;

    /** The command the operator line names: what holds the runtime's space, by object kind. */
    public static final String COMMAND = "docker system df";

    private static final double GIB = 1024.0 * 1024 * 1024;

    private final transient DiskHeadroom headroom;

    /** @param headroom the reading that fell under its thresholds; never null */
    public RuntimeDiskRefusedException(DiskHeadroom headroom) {
        super(line(headroom));
        this.headroom = headroom;
    }

    /** The reading the refusal was made on. */
    public DiskHeadroom headroom() {
        return headroom;
    }

    private static String line(DiskHeadroom headroom) {
        return String.format(
                Locale.ROOT,
                "the container runtime has too little free space for a box: %.1f GiB free of %.1f GiB (%d %% required,"
                        + " %.1f GiB), %d inodes free of %d (%d %% required, %d) — run `%s` to see what holds the"
                        + " space and remove what is not needed",
                headroom.freeBytes() / GIB,
                headroom.totalBytes() / GIB,
                headroom.thresholds().freeBytesPercent(),
                headroom.requiredBytes() / GIB,
                headroom.freeInodes(),
                headroom.totalInodes(),
                headroom.thresholds().freeInodesPercent(),
                headroom.requiredInodes(),
                COMMAND);
    }
}
