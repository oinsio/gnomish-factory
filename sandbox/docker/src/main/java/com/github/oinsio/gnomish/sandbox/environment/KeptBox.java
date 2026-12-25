package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.domain.engine.Denial;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A box that already exists, reached only through its stamp (design D12 of
 * harden-verification-integrity; ADR 0021, "A box is never entered again"): it can be stopped, its
 * guard's denials read, its work salvaged and its objects disposed, and nothing else. It has no
 * {@code exec}, no file channel and no start, so no caller can run anything in a box it did not
 * create; a box to run in is only ever created ({@link ContainerTaskExecutionEnvironment#materialize}).
 * Its salvage runs in a {@link SalvageHelper} over its volume (design D20), never in the box.
 *
 * <p>Two ways to obtain one, and no construction anywhere else: {@link KeptBoxes#find}, the finder
 * that lists the objects whose labels a {@link StampSelector} names and groups them by the suffix
 * their creation minted; and {@link #rejected}, the box an environment created a moment ago and keeps
 * because its self-check rejected it. {@code BoxReentryBoundarySpec} pins both.
 *
 * <p>Implements FR9, NFR-R4 of harden-verification-integrity; FR7, FR12, FR16 of fix-egress-denial-channel;
 * FR21 of model-task-run-aggregate.
 */
public final class KeptBox {

    private static final Logger log = LoggerFactory.getLogger(KeptBox.class);

    /** The box's task container was found: one bit per kind of object that matters. */
    static final int CONTAINER = 1;

    /** The box's volume was found. */
    static final int VOLUME = 2;

    private final DockerCli docker;
    private final BoxName name;
    private final int objects;

    /** Built only by {@link KeptBoxes#find} and {@link #rejected}; {@code BoxReentryBoundarySpec} pins both. */
    KeptBox(DockerCli docker, BoxName name, int objects) {
        this.docker = docker;
        this.name = name;
        this.objects = objects;
    }

    /**
     * The box {@code name}, which the calling environment created and whose self-check rejected it:
     * kept for the operator to inspect (FR3 of polish-sandbox-forensics), never entered again.
     */
    static KeptBox rejected(DockerCli docker, BoxName name) {
        return new KeptBox(docker, name, CONTAINER | VOLUME);
    }

    /** The name this box's creation minted. */
    BoxName name() {
        return name;
    }

    /**
     * Stops the box's task container, retaining its volume and network (keep semantics, best-effort).
     *
     * @return whether the runtime accepted the stop; {@code false} for a box with no task container
     */
    boolean stop() {
        return (objects & CONTAINER) != 0 && new ContainerEnvironmentKeeper(docker).stopKeeping(name);
    }

    /**
     * Everything the box's guard put on the findings channel — its denials with their {@code (start,
     * seq)} identities, then its loss markers and its overflow finding — read from its beginning
     * through {@link GuardRecords}, the one reader of a guard (design D5, D10, D13 of
     * fix-egress-denial-channel), from the host, so the box need not run (design D20 of
     * harden-verification-integrity). No position is taken: the caller merges by the identities the
     * branch records.
     *
     * @return the findings, or empty when the log could not be read (a guard gone among the causes)
     */
    Optional<List<Denial>> guardDenials() {
        GuardRecordRead read = new GuardRecords(docker).read(name, GuardLastRead.NONE);
        GuardLogFailure failure = read.failure();
        if (failure instanceof GuardLogFailure.Unreachable unreachable) {
            log.debug(
                    "the kept guard of {} is unreadable; no denials read",
                    FactoryDockerLabels.containerName(name),
                    unreachable.cause());
            return Optional.empty();
        }
        if (failure instanceof GuardLogFailure.Refused refused) {
            log.debug(
                    "the kept guard of {} is unreadable, its log refused; no denials read: {}",
                    FactoryDockerLabels.containerName(name),
                    refused.stderr().forLog());
            return Optional.empty();
        }
        return Optional.of(read.findings());
    }

    /**
     * Salvages the box's un-harvested work through a salvage helper over its volume, then disposes
     * the helper — never the box: its disposal is the settlement's, after its guard's denials are
     * recorded (design D16 of fix-egress-denial-channel), and only when its content is on the branch —
     * constructive before destructive (design D20, D21). A box with no volume has nothing to salvage
     * and settles. A box whose salvage did not settle (superseded by the branch, or not read) is kept,
     * stopped, for the next resume or until its retention age. The caller stopped a container still
     * running first. A salvage that throws — the helper refused included — leaves the box as it is,
     * with its work, for the next resume.
     *
     * @param helpers the creation of the helper, stamped by the present tenure; never null
     * @param work what runs in the helper: the salvage script and the harvest's fetch; never null
     * @return whether the salvage settled, so the box may go
     */
    boolean salvage(SalvageHelpers helpers, KeptWorkSalvage work) {
        boolean settled = true;
        if ((objects & VOLUME) != 0) {
            SalvageHelper helper = helpers.over(name);
            try {
                settled = work.salvage(helper);
            } finally {
                helper.dispose();
            }
        }
        if (!settled) {
            log.info(
                    "kept box {} is kept: its salvage did not reach the branch",
                    FactoryDockerLabels.containerName(name));
        }
        return settled;
    }

    /**
     * Removes the box's container, guard, volume and network by their names (best-effort,
     * idempotent), and reports in one coded warning the objects the runtime still lists afterwards
     * (design D22 of model-task-run-aggregate). Called only by {@link KeptBoxSettlement} and {@link
     * KeptGuardDenials}, once the guard was read ({@code GuardLogReadOwnerSpec}).
     */
    void dispose() {
        new ContainerEnvironmentDisposal(docker).disposeReporting(name);
    }
}
