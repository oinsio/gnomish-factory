package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.app.serve.TaskEnvironmentDisposal;
import java.util.List;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The two Docker actions {@link SandboxLifecycleDecision} takes on an unowned object: stop (by the
 * object's own name — safe for any role, never touches a sibling) and dispose. Guard and
 * seed-helper share their environment key's namespace with an unrelated main box (same key), so a
 * bundled {@link TaskEnvironmentDisposal#dispose} would wrongly destroy it too — only the one named
 * object is removed for those two roles, and an {@link ObjectRole#UNRECOGNIZED} object is removed
 * by its own name and kind for the same reason (its name matches no factory pattern, so the key's
 * triple is somebody else's). Judge and verification own an exclusive {@code -j}/{@code -v} key, so
 * the whole triple is disposed together; a main box owns its key exclusively too.
 *
 * <p>Every action reports whether it actually happened (NFR-R1, `sandbox-lifecycle` "No verdict is
 * distinct from no claims"): a non-zero {@code docker} exit is a failed action, never a silent
 * success the verdict and the ledger would then report as {@code disposed}. The key-triple path
 * runs through the best-effort port, which reports nothing, so its outcome is read back from the
 * object itself — still present means the dispose did not take.
 *
 * <p>Before either removal path, the guard the removal takes is read through {@link SweptGuardRead}
 * (design D17 of fix-egress-denial-channel): the guard itself, removed by its own name, or the
 * guard of every box of the key whose triple is disposed. It is the last moment its log exists.
 *
 * <p>Implements FR18, NFR-O3, NFR-R5 of fix-egress-denial-channel.
 */
final class SandboxLifecycleActions {

    private static final Logger log = LoggerFactory.getLogger(SandboxLifecycleActions.class);

    private final DockerCli docker;
    private final TaskEnvironmentDisposal disposal;
    private final SweptGuardRead guards;

    SandboxLifecycleActions(DockerCli docker, TaskEnvironmentDisposal disposal) {
        this.docker = docker;
        this.disposal = disposal;
        this.guards = new SweptGuardRead(docker);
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
     * roles that share a key and by the whole key triple otherwise. An unreadable guard is removed
     * all the same (NFR-R5 of fix-egress-denial-channel).
     *
     * @return whether the object is gone afterwards, and the count of the guard's denials
     */
    Removal dispose(SandboxLifecycleClassification c, ListedDockerObject object) {
        Integer guardDenials = guards.beforeRemoval(c, object);
        if (c.role().removedByOwnName()) {
            return new Removal(succeeded(() -> docker.run(remove(object)), "removal", object), guardDenials);
        }
        bestEffort(() -> disposal.dispose(c.environmentKey()), "dispose of " + c.environmentKey());
        return new Removal(gone(object), guardDenials);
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
     * Whether the object is still there, by its own name. Used to tell an object the pass could
     * not <em>read</em> from one that is simply no longer there — a remnant this same pass already
     * reclaimed through its key triple, or one another instance removed between the listing and
     * the inspect. The first leaves work undone and needs a verdict; the second does not.
     */
    boolean stillExists(ListedDockerObject object) {
        return docker.run(DockerLifecycleCommands.inspectExists(object.kind(), object.name()))
                .ok();
    }

    /** Whether the object is gone: its own {@code inspect} no longer resolves the name. */
    private boolean gone(ListedDockerObject object) {
        if (!docker.run(DockerLifecycleCommands.inspectExists(object.kind(), object.name()))
                .ok()) {
            return true;
        }
        // Same collapse: the pass's verdict for this object is what reaches the operator (FR12).
        log.debug("dispose of {} left it in place", object.name());
        return false;
    }

    private static List<String> remove(ListedDockerObject object) {
        return switch (object.kind()) {
            case CONTAINER -> DockerCommands.removeContainer(object.name());
            case VOLUME -> DockerCommands.removeVolume(object.name());
            case NETWORK -> DockerCommands.removeNetwork(object.name());
        };
    }

    private void bestEffort(Runnable action, String what) {
        try {
            action.run();
        } catch (RuntimeException e) {
            log.debug("best-effort {} failed", what, e);
        }
    }
}
