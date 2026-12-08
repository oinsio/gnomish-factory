package com.github.oinsio.gnomish.app.port.run;

import com.github.oinsio.gnomish.domain.engine.ModelScope;
import com.github.oinsio.gnomish.domain.engine.port.RunEndingRefusal;
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason;
import java.io.Serial;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * A provider hold met by a round, a check or a consult (design D3 of add-subscription-limit-gate):
 * the executor answered {@code failed/infrastructure} with the reason {@code quota} or {@code
 * credit}, so the request may not be issued again here, and the hold is no verdict on the work. It is
 * a {@link RunEndingRefusal}: raised by the one mapping of a contract result into the engine's result
 * before the round is recorded, passed through every catch-all of the engine, the check bindings and
 * the stage executors by that supertype, and classified once, past the engine, by the run's failure
 * dispatch. No attempt is burned, no decision budget is spent and nothing escalates; the next pickup
 * starts the same round under the same attempt number.
 *
 * <p>Declared in the run port, beside the run's other refusals, rather than in {@code :domain}: the
 * reason is the contract's vocabulary, which the engine does not read (design D3, the rejected
 * alternative of carrying the reason into the engine's failure). The engine names the refusal only by
 * its supertype.
 *
 * <p>Its message is the operator's line: the executor, the reason, the reset instant when the
 * provider named one, and the models the hold covers. The provider's own text is not part of it.
 *
 * <p>Implements FR4 of add-subscription-limit-gate.
 */
public final class ProviderHoldRefusal extends RunEndingRefusal {

    @Serial
    private static final long serialVersionUID = 1L;

    private final String executor;
    private final InfrastructureReason reason;
    private final transient @Nullable Instant resetsAt;
    private final transient ModelScope scope;

    /**
     * @param executor the registry name of the executor that reported the hold; never blank
     * @param reason the hold's reason, {@code quota} or {@code credit}, as the mapping read it; never null
     * @param resetsAt the instant the provider said the hold ends, or {@code null} when it named none
     * @param scope the model families the hold covers; {@link ModelScope#ALL} when it named none
     */
    public ProviderHoldRefusal(
            String executor, InfrastructureReason reason, @Nullable Instant resetsAt, ModelScope scope) {
        super(line(executor, reason, resetsAt, scope));
        this.executor = executor;
        this.reason = reason;
        this.resetsAt = resetsAt;
        this.scope = scope;
    }

    /** The registry name of the executor that reported the hold. */
    public String executor() {
        return executor;
    }

    /** The hold's reason, {@code quota} or {@code credit}. */
    public InfrastructureReason reason() {
        return reason;
    }

    /** The instant the hold ends, or {@code null} when the provider named none. */
    public @Nullable Instant resetsAt() {
        return resetsAt;
    }

    /** The model families the hold covers. */
    public ModelScope scope() {
        return scope;
    }

    private static String line(
            String executor, InfrastructureReason reason, @Nullable Instant resetsAt, ModelScope scope) {
        return "executor '" + executor + "' reported a provider hold (" + reason.wire() + ")"
                + (resetsAt == null ? " with no reset time" : " until " + resetsAt)
                + (scope.families().isEmpty() ? " on every model" : " on the models " + scope.families())
                + "; the round is not recorded and is started again at the next pickup";
    }
}
