package com.github.oinsio.gnomish.sandbox.environment;

import java.util.List;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The two Docker actions {@link SandboxLifecycleDecision} takes on an unowned object: stop (by the
 * object's own name — safe for any role, never touches a sibling) and dispose. Guard and
 * seed-helper share their environment key's namespace with an unrelated main box (same key), so a
 * bundled {@link KeyDisposal#disposeEach} would wrongly destroy it too. So only the one named
 * object is removed for those two roles, and an {@link ObjectRole#UNRECOGNIZED} object is removed
 * by its own name and kind for the same reason (its name matches no factory pattern, so the key's
 * triple is somebody else's). Judge and verification own an exclusive {@code -j}/{@code -v} key, so
 * every box of the key is disposed whole; a main box owns its key exclusively too.
 *
 * <p>Every action reports whether it actually happened (NFR-R1, `sandbox-lifecycle` "No verdict is
 * distinct from no claims"): a non-zero {@code docker} exit is a failed action, never a silent
 * success the verdict and the ledger would then report as {@code disposed}. The key path takes the
 * answer of every box of the key from the one owner of "is the box gone" (design D22 of
 * model-task-run-aggregate): a box that left an object, or a key of which no box was found, is a
 * disposal that did not take.
 *
 * <p>Before either removal path, the guard the removal takes is read through {@link SweptGuardRead}
 * (design D17 of fix-egress-denial-channel): the guard itself, removed by its own name, or the
 * guard of every box of the key whose triple is disposed. It is the last moment its log exists.
 *
 * <p>Implements FR18, NFR-O3, NFR-R5 of fix-egress-denial-channel; FR21 of model-task-run-aggregate.
 */
final class SandboxLifecycleActions {

    private static final Logger log = LoggerFactory.getLogger(SandboxLifecycleActions.class);

    private final DockerCli docker;
    private final KeyDisposal disposal;
    private final SweptGuardRead guards;
    private final KeptBoxes boxes;

    SandboxLifecycleActions(DockerCli docker, KeyDisposal disposal) {
        this.docker = docker;
        this.disposal = disposal;
        this.guards = new SweptGuardRead(docker);
        this.boxes = new KeptBoxes(docker);
    }

    /**
     * What one dispose did.
     *
     * @param gone whether the object is gone afterwards
     * @param guardDenials the number of denial records read from the guard the removal took, for its
     *     ledger line; null when no guard was read
     */
    record Removal(boolean gone, @Nullable Integer guardDenials) {}

    /**
     * Reads the guard the removal takes, then disposes {@code object}: by its own name for the
     * roles that share a key and as every box of the key otherwise. An unreadable guard is removed
     * all the same (NFR-R5 of fix-egress-denial-channel).
     *
     * @return whether the object is gone afterwards, and the count of the guard's denials: for the
     *     key path, gone only when a box of the key was found and every box found answered gone
     */
    Removal dispose(SandboxLifecycleClassification c, ListedDockerObject object) {
        Integer guardDenials = guards.beforeRemoval(c, object);
        if (c.role().removedByOwnName()) {
            return new Removal(removeByOwnName(object), guardDenials);
        }
        List<Disposal> answers = disposal.disposeEach(c.environmentKey());
        // A box that left an object, or a key of which no box was found, is the collapse of a refused
        // removal: the pass's verdict for this object reaches the operator (FR12 of
        // harden-logging-observability), and the disposal's own DEBUG lines name the failed steps.
        boolean gone = !answers.isEmpty() && answers.stream().allMatch(Disposal.Gone.class::isInstance);
        return new Removal(gone, guardDenials);
    }

    /**
     * Removes the object by its own name and kind, as the sweep removes a guard, a helper, a probe or
     * an unrecognized object; the operator's removal of the whole host removes an unrecognized object
     * the same way (design D21 of model-task-run-aggregate).
     *
     * @return whether the runtime accepted the removal
     */
    boolean removeByOwnName(ListedDockerObject object) {
        return succeeded(() -> docker.run(remove(object)), "removal", object);
    }

    /**
     * Stops the container by its own name.
     *
     * @return whether {@code docker stop} reported success
     */
    boolean stop(ListedDockerObject object) {
        return succeeded(() -> docker.run(DockerCommands.stop(object.name())), "stop", object);
    }

    private boolean succeeded(Supplier<DockerResult> action, String what, ListedDockerObject object) {
        DockerResult result = action.get();
        if (result.ok()) {
            return true;
        }
        // FR12 of harden-logging-observability: a refused action becomes the object's
        // SKIPPED_NO_VERDICT verdict, and the verdict sink is the one owner of the operator line
        // for it — this level carries the runtime's own words for whoever is diagnosing.
        log.debug(
                "{} of {} failed (exit {}): {}",
                what,
                object.name(),
                result.exitCode(),
                result.stderr().forLog());
        return false;
    }

    /**
     * Whether the object is still there, by its own name: the one owner of that question (design D21
     * of model-task-run-aggregate, as amended by the review of task 13.2). It answers "gone" only
     * when the runtime answered a listing by the object's name and kind that does not name it; a
     * listing the runtime refuses or cannot answer means the object is still there. Its readers: the
     * sweep, which tells an object it could not <em>read</em> from one that is no longer there (a
     * remnant this pass already reclaimed with the boxes of its key, or one another instance
     * removed); the inventory's reading of a container whose state it could not read; and the
     * operator's removal of an object no box holds.
     */
    boolean stillExists(ListedDockerObject object) {
        return boxes.stillListed(object);
    }

    private static List<String> remove(ListedDockerObject object) {
        return switch (object.kind()) {
            case CONTAINER -> DockerCommands.removeContainer(object.name());
            case VOLUME -> DockerCommands.removeVolume(object.name());
            case NETWORK -> DockerCommands.removeNetwork(object.name());
        };
    }
}
