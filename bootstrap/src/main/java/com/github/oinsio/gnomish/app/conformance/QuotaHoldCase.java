package com.github.oinsio.gnomish.app.conformance;

import com.github.oinsio.gnomish.executorcontract.ExecutorResult;
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason;
import com.github.oinsio.gnomish.executorcontract.ProviderHold;
import java.util.List;
import org.jspecify.annotations.NullMarked;

/**
 * How the conformance kit judges its quota-hold case (FR3 of add-subscription-limit-gate, design D2):
 * a start under the hold settings — the command's {@code --hold-settings}, the settings under which
 * the candidate reports that its provider's account is out of a quota — must answer a provider hold
 * the factory reads whole. A breach of the result schema first, whatever the factory's lenient reader
 * made of the document (a {@code resumeAt} it reads as absent, a scope it reads as every model); then
 * the reason {@code quota} on a {@code failed/infrastructure} result; then a {@code resumeAt} and a
 * non-empty {@code modelScope} as the factory reads them.
 *
 * <p>Implements FR3 of add-subscription-limit-gate.
 */
@NullMarked
final class QuotaHoldCase {

    private QuotaHoldCase() {}

    /**
     * The verdict on {@code result}, a start's answer under the hold settings.
     *
     * @param result what the candidate answered; never null
     * @param breaches the schema breaches of the run's documents; never null
     * @return the case's verdict; never null
     */
    static CaseVerdict judge(ExecutorResult result, List<WireBreach> breaches) {
        if (!breaches.isEmpty()) {
            return new CaseVerdict.Failed(breaches.getFirst().detail());
        }
        if (result.infrastructureReason() != InfrastructureReason.QUOTA) {
            InfrastructureReason reason = result.infrastructureReason();
            return new CaseVerdict.Failed("a start under the hold settings answered " + CaseJudgement.outcome(result)
                    + (reason == null ? " with no reason" : " with the reason " + reason.wire())
                    + " instead of failed/infrastructure with the reason quota");
        }
        ProviderHold hold = result.providerHold();
        if (hold == null || hold.resumeAt() == null) {
            return new CaseVerdict.Failed("reported a quota hold with no resumeAt the factory can read");
        }
        if (hold.modelScope().isEmpty()) {
            return new CaseVerdict.Failed("reported a quota hold with no modelScope the factory can read");
        }
        return new CaseVerdict.Passed();
    }
}
