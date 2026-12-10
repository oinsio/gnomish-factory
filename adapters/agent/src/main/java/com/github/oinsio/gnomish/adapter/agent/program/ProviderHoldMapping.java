package com.github.oinsio.gnomish.adapter.agent.program;

import com.github.oinsio.gnomish.app.port.run.ProviderHoldRefusal;
import com.github.oinsio.gnomish.domain.engine.ModelScope;
import com.github.oinsio.gnomish.executorcontract.ExecutorResult;
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason;
import com.github.oinsio.gnomish.executorcontract.ProviderHold;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * How a provider hold leaves the contract-to-engine mapping (design D3 of add-subscription-limit-gate):
 * a {@code failed} result whose reason is {@code quota} or {@code credit} is no failure of the round but
 * the run's {@link ProviderHoldRefusal}, carrying the hold's facts as the contract read them — the
 * wire's epoch seconds as an {@link Instant}, its family words as a {@link ModelScope}, and {@link
 * ModelScope#ALL} when the hold named no scope. The switch over the reasons is exhaustive, so a reason
 * the contract adds is classified here before it compiles.
 *
 * <p>Called by {@link ProgramResultMapping#failed} alone, before a failure is mapped, so the round
 * mapping and the consult mapping, which shares it, raise the refusal by one road ({@code
 * ProviderHoldOwnerSpec} pins both the spelling of the two reasons and the one call).
 *
 * <p>Implements FR4 of add-subscription-limit-gate.
 */
final class ProviderHoldMapping {

    private ProviderHoldMapping() {}

    /**
     * Raises the refusal when {@code result} is a provider hold; returns otherwise.
     *
     * @param executor the executor's registry name, for the refusal; never blank
     * @param result a {@code failed} contract result; never null
     * @throws ProviderHoldRefusal when the result's infrastructure reason is {@code quota} or {@code credit}
     */
    static void refuse(String executor, ExecutorResult result) {
        @Nullable InfrastructureReason reason = result.infrastructureReason();
        if (reason == null) {
            return;
        }
        boolean hold =
                switch (reason) {
                    case QUOTA, CREDIT -> true;
                    case ENVIRONMENT, NO_RESULT, DEADLINE, REFUSED -> false;
                };
        if (!hold) {
            return;
        }
        @Nullable ProviderHold detail = result.providerHold();
        @Nullable Long resumeAt = detail == null ? null : detail.resumeAt();
        throw new ProviderHoldRefusal(
                executor,
                reason,
                resumeAt == null ? null : Instant.ofEpochSecond(resumeAt),
                detail == null ? ModelScope.ALL : new ModelScope(detail.modelScope()));
    }
}
