package com.github.oinsio.gnomish.app.port.run;

import com.github.oinsio.gnomish.domain.engine.ModelScope;
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * The facts of one provider hold, as the one mapping of a contract result read them (design D3, D4
 * of add-subscription-limit-gate): the executor that reported it, the reason, the reset instant when
 * the provider named one, and the models it covers. {@link ProviderHoldRefusal} carries it out of the
 * run, and {@code TakeResult.ProviderHeld} carries it to the sinks of a take, so a later recorder
 * reads the hold from the result rather than from a message.
 *
 * <p>Inert value data compared by content.
 *
 * <p>Implements FR4, FR14 of add-subscription-limit-gate.
 *
 * @param executor the registry name of the executor that reported the hold; never blank
 * @param reason the hold's reason, {@code quota} or {@code credit}; never null
 * @param resetsAt the instant the provider said the hold ends, or {@code null} when it named none
 * @param scope the model families the hold covers; {@link ModelScope#ALL} when it named none
 */
public record ProviderHold(
        String executor,
        InfrastructureReason reason,
        @Nullable Instant resetsAt,
        ModelScope scope) {}
