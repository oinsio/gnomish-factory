package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.domain.engine.Denial;
import com.github.oinsio.gnomish.domain.engine.Finding;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The sweep's read of a guard before it removes it (design D17 of fix-egress-denial-channel): the
 * last moment the guard's log exists. Which guards a removal takes follows the removal path of
 * {@link SandboxLifecycleActions}: an unowned guard is removed by its own name, so it is read
 * itself; a box disposed by its key triple takes the guard of every box of that key with it, found
 * by the stamp as the disposal finds them ({@link KeptBoxes}); a helper, a probe or an unrecognized
 * object removed by its own name takes no guard. Every read goes through {@link GuardRecords}, the
 * one reader of a guard (design D13), from its beginning: the sweep holds no position and reads no
 * task branch, so it reports what the guard held, some of which a record may already carry.
 *
 * <p>A guard that held denials writes one coded WARN naming the guard, the task key, the number
 * and the destinations; the destinations go to the factory log only, never to the ledger, which
 * gets the count (NFR-S4). A guard that cannot be read is one DEBUG line and is removed all the
 * same (NFR-R5): a read never keeps an object the matrix decided to remove.
 *
 * <p>Implements FR18, NFR-O3, NFR-S4, NFR-R5 of fix-egress-denial-channel.
 */
final class SweptGuardRead {

    private static final Logger log = LoggerFactory.getLogger(SweptGuardRead.class);

    private final DockerCli docker;
    private final GuardRecords records;

    SweptGuardRead(DockerCli docker) {
        this.docker = docker;
        this.records = new GuardRecords(docker);
    }

    /**
     * Reads the guards the removal of {@code object} takes with it.
     *
     * @return the number of denial records the guards read held, or null when no guard was read
     */
    @Nullable
    Integer beforeRemoval(SandboxLifecycleClassification c, ListedDockerObject object) {
        int held = 0;
        boolean read = false;
        for (BoxName box : guardsTakenBy(c, object)) {
            Optional<Integer> one = readOne(c, box);
            if (one.isPresent()) {
                held += one.get();
                read = true;
            }
        }
        return read ? held : null;
    }

    private List<BoxName> guardsTakenBy(SandboxLifecycleClassification c, ListedDockerObject object) {
        if (c.role() == ObjectRole.GUARD) {
            return guardBox(c, object).map(List::of).orElseGet(List::of);
        }
        if (c.role().removedByOwnName()) {
            return List.of();
        }
        return new KeptBoxes(docker)
                .find(new StampSelector(c.environmentKey(), null)).stream()
                        .map(KeptBox::name)
                        .toList();
    }

    /** The box a guard's own name belongs to, or empty (and its DEBUG line) when the name is no guard's. */
    private static Optional<BoxName> guardBox(SandboxLifecycleClassification c, ListedDockerObject object) {
        String head = FactoryDockerLabels.GUARD_PREFIX + c.environmentKey() + "-";
        String suffix = object.name().startsWith(head) ? object.name().substring(head.length()) : "";
        if (BoxName.SUFFIX.matcher(suffix).matches()) {
            return Optional.of(BoxName.of(c.environmentKey(), suffix));
        }
        log.debug("the guard {} is removed unread: its name names no box of {}", object.name(), c.environmentKey());
        return Optional.empty();
    }

    /** One guard's read: its number of denials, or empty when its log could not be read. */
    private Optional<Integer> readOne(SandboxLifecycleClassification c, BoxName box) {
        String guard = FactoryDockerLabels.guardName(box);
        GuardRecordRead read = records.read(box, GuardLastRead.NONE);
        GuardLogFailure failure = read.failure();
        if (failure instanceof GuardLogFailure.Unreachable unreachable) {
            log.debug("the guard {} is removed unread: the runtime could not be reached", guard, unreachable.cause());
            return Optional.empty();
        }
        if (failure instanceof GuardLogFailure.Refused refused) {
            log.debug(
                    "the guard {} is removed unread: {}",
                    guard,
                    refused.stderr().forLog());
            return Optional.empty();
        }
        List<Denial> denials = read.denials();
        if (!denials.isEmpty()) {
            log.warn(
                    OperatorEvent.SWEPT_GUARD_HELD_DENIALS.head()
                            + "the guard {} of task {} held {} egress denial record(s) when the sweep removed it;"
                            + " the denied destinations, some of which a record of the task may already carry: {}",
                    guard,
                    c.baseTaskKey(),
                    denials.size(),
                    Denial.findings(denials).stream().map(Finding::message).toList());
        }
        return Optional.of(denials.size());
    }
}
