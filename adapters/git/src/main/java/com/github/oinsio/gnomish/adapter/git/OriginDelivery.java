package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.port.git.OperatorAdmission.Delivery;
import java.nio.file.Path;

/**
 * The pair push of the operator's admission (design D25, D27 of harden-verification-integrity): the
 * branch and the register in one atomic push ({@link ClosingPush}), its result turned into the
 * {@link Delivery} the command prints. A clone with no {@code origin} has nothing to deliver to; a
 * push that did not land is reported with git's words and is never forced or retried here — the
 * next run of the command, or the next touchpoint's reconciliation, delivers it.
 *
 * <p>Implements FR22 of harden-verification-integrity.
 */
final class OriginDelivery {

    private final OriginRemote origin;
    private final ClosingPush push;
    private final Path cloneDir;

    OriginDelivery(GitRunner runner, Path cloneDir) {
        this.origin = new OriginRemote(runner);
        this.push = new ClosingPush(runner);
        this.cloneDir = cloneDir;
    }

    /** Pushes the pair of {@code taskId} as the clone holds it. */
    Delivery deliver(String taskId) {
        if (!origin.isConfigured(cloneDir)) {
            return new Delivery.NoOrigin();
        }
        GitCommandResult result = push.push(cloneDir, taskId);
        return result.succeeded()
                ? new Delivery.Delivered()
                : new Delivery.Undelivered(result.failureDetail("atomic push of the branch and its register"));
    }
}
