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
 * provider named one, and the models the hold covers, rendered by {@link ProviderHoldLine}. The
 * provider's own text is not part of it.
 *
 * <p>Implements FR4, FR8, FR14 of add-subscription-limit-gate.
 */
public final class ProviderHoldRefusal extends RunEndingRefusal {

    @Serial
    private static final long serialVersionUID = 1L;

    private final transient ProviderHold hold;
    private final @Nullable String conditionTask;

    /**
     * @param executor the registry name of the executor that reported the hold; never blank
     * @param reason the hold's reason, {@code quota} or {@code credit}, as the mapping read it; never null
     * @param resetsAt the instant the provider said the hold ends, or {@code null} when it named none
     * @param scope the model families the hold covers; {@link ModelScope#ALL} when it named none
     */
    public ProviderHoldRefusal(
            String executor, InfrastructureReason reason, @Nullable Instant resetsAt, ModelScope scope) {
        this(new ProviderHold(executor, reason, resetsAt, scope));
    }

    private ProviderHoldRefusal(ProviderHold hold) {
        this(hold, ProviderHoldLine.refusalMessage(hold), null);
    }

    private ProviderHoldRefusal(ProviderHold hold, String message, @Nullable String conditionTask) {
        super(message);
        this.hold = hold;
        this.conditionTask = conditionTask;
    }

    /**
     * The refusal of a round the round gate did not start (design D7, D18 of
     * add-subscription-limit-gate): a provider condition in force covers it. The hold's facts are the
     * condition's, and no provider was asked, so the run's failure dispatch marks the task as held by
     * the condition and records no new hold ({@link #byCondition()}).
     *
     * @param hold the condition's facts, as its folded record states them; never null
     * @param conditionTask the reference of the condition task that holds the round; never blank
     * @return the refusal; never null
     */
    public static ProviderHoldRefusal byCondition(ProviderHold hold, String conditionTask) {
        return new ProviderHoldRefusal(hold, ProviderHoldLine.conditionMessage(hold, conditionTask), conditionTask);
    }

    /**
     * Whether a recorded condition refused the round before it started, rather than its executor
     * reporting a hold: such a refusal is no new report of the provider, so it adds no strike and
     * changes no record (FR11).
     */
    public boolean byCondition() {
        return conditionTask != null;
    }

    /**
     * The reference of the condition task that refused the round, which the take line names (UX4 of
     * add-subscription-limit-gate); {@code null} when the executor reported the hold.
     */
    public @Nullable String conditionTask() {
        return conditionTask;
    }

    /**
     * The hold's facts as one value, which the run's failure dispatch carries into {@code
     * TakeResult.ProviderHeld} (design D4; FR14 of add-subscription-limit-gate).
     */
    public ProviderHold hold() {
        return hold;
    }

    /** The registry name of the executor that reported the hold. */
    public String executor() {
        return hold.executor();
    }

    /** The hold's reason, {@code quota} or {@code credit}. */
    public InfrastructureReason reason() {
        return hold.reason();
    }

    /** The instant the hold ends, or {@code null} when the provider named none. */
    public @Nullable Instant resetsAt() {
        return hold.resetsAt();
    }

    /** The model families the hold covers. */
    public ModelScope scope() {
        return hold.scope();
    }
}
