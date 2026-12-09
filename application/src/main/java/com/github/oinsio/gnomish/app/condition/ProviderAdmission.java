package com.github.oinsio.gnomish.app.condition;

import com.github.oinsio.gnomish.app.port.tracker.ConditionKey;
import com.github.oinsio.gnomish.domain.engine.port.RoundGate;
import java.util.List;

/**
 * What the round gate read before a round it admitted (design D18 of add-subscription-limit-gate):
 * the round's condition key, its configured model and the open conditions of that key in the one
 * read made for the round, one per limit (design D20). Handed back to {@link ProviderRoundGate#told} at the round's end, so a
 * condition recorded while the round ran is not part of it and is never closed by it.
 *
 * <p>Inert value data; built by {@link ProviderRoundGate} only.
 *
 * <p>Implements FR10, NFR-P1 of add-subscription-limit-gate.
 *
 * @param key the round's executor under this factory's account for it; never null
 * @param model the round's configured model, blank when none ({@code RoundModel}); never null
 * @param open the open conditions of {@code key} the read found; empty when it found none or the
 *     read failed
 */
public record ProviderAdmission(ConditionKey key, String model, List<ProviderCondition> open)
        implements RoundGate.Admission {

    public ProviderAdmission {
        open = List.copyOf(open);
    }
}
