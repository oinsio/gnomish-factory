package com.github.oinsio.gnomish.app.condition;

import com.github.oinsio.gnomish.app.port.run.ProviderHold;
import com.github.oinsio.gnomish.app.port.run.ProviderHoldRefusal;
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey;
import com.github.oinsio.gnomish.domain.engine.port.GatedRound;
import com.github.oinsio.gnomish.domain.engine.port.RoundEnd;
import com.github.oinsio.gnomish.domain.engine.port.RoundGate;
import com.github.oinsio.gnomish.domain.pipeline.ExecutorDeclaration;
import com.github.oinsio.gnomish.domain.pipeline.RoundModel;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The round port of a tracker-driven run (design D7, D8, D18 of add-subscription-limit-gate): the
 * provider conditions' gate before a round and their closer after it, over the task's own law.
 *
 * <p><b>Asked.</b> One read of {@link ProviderConditions} per round (D11, NFR-P1). The round's
 * configured model is named by its one owner, {@link RoundModel}, from the round's kind and block and
 * — for a stage round — the task's declarations. A gate that {@linkplain #refusing refuses} ends the
 * run with {@link ProviderHoldRefusal#byCondition} when a condition in force for the round's
 * executor covers that model — any of them, each by its own scope (design D20: one limit, one
 * condition), so a round with no configured model is covered by an all-model condition only; the
 * refusal names the first covering condition's task, and the run's
 * failure dispatch marks the task as held by it. A gate that {@linkplain #admittingAll admits every
 * round} — an explicit {@code take <ref>}, the operator's statement that the hold is over (D8) — asks
 * nothing of the view. Either way the admission holds the open conditions of the round's key the read
 * found. A read that fails admits the round with none read, and says so (one WARN): its executor
 * meets the hold if one stands, and that is recorded as any other.
 *
 * <p><b>Told.</b> The round's end goes to the closer, {@link ProviderConditionCloser}, with the
 * admission: the conditions read before the round that cover its model are closed when the round
 * proved the provider answers (D6, D18). Both modes close — the explicit take's completed round is the
 * one early close (D8); {@code run} binds the engine's no-op and closes nothing.
 *
 * <p>Built per run, by {@link ConditionWiring#gateFor}; holds no lock and no state between rounds.
 * Immutable after construction.
 *
 * <p>Implements FR8, FR10, FR13, NFR-C1, NFR-P1 of add-subscription-limit-gate.
 */
public final class ProviderRoundGate implements RoundGate {

    private static final Logger log = LoggerFactory.getLogger(ProviderRoundGate.class);

    private final ProviderConditions conditions;
    private final List<ExecutorDeclaration> declarations;
    private final boolean refuses;
    private final ProviderConditionCloser closer;

    private ProviderRoundGate(ProviderConditions conditions, List<ExecutorDeclaration> declarations, boolean refuses) {
        this.conditions = conditions;
        this.declarations = List.copyOf(declarations);
        this.refuses = refuses;
        this.closer = new ProviderConditionCloser(conditions.tracker());
    }

    /**
     * The gate of {@code serve} and bare {@code take}: a round a condition in force covers is refused.
     *
     * @param conditions the owner of the folded view, over the task's declared executors; never null
     * @param declarations the task's executor declarations; never null
     * @return the gate; never null
     */
    public static ProviderRoundGate refusing(ProviderConditions conditions, List<ExecutorDeclaration> declarations) {
        return new ProviderRoundGate(conditions, declarations, true);
    }

    /**
     * The gate of an explicit {@code take <ref>} (D8): every round is admitted, whatever is in force.
     *
     * @param conditions the owner of the folded view, over the task's declared executors; never null
     * @param declarations the task's executor declarations; never null
     * @return the gate; never null
     */
    public static ProviderRoundGate admittingAll(
            ProviderConditions conditions, List<ExecutorDeclaration> declarations) {
        return new ProviderRoundGate(conditions, declarations, false);
    }

    @Override
    public Admission admit(GatedRound round) {
        String model = modelOf(round);
        ConditionKey key = conditions.keyOf(round.executor());
        ProviderConditionView view;
        try {
            view = conditions.read();
        } catch (RuntimeException unread) {
            log.warn(
                    OperatorEvent.PROVIDER_CONDITIONS_UNREAD_BEFORE_ROUND.head()
                            + "the provider conditions could not be read before a round of executor '{}';"
                            + " the round runs with none read",
                    round.executor(),
                    unread);
            return new ProviderAdmission(key, model, List.of());
        }
        if (refuses) {
            Optional<ProviderCondition> covering = view.inForce(round.executor()).stream()
                    .filter(condition -> condition.identity().scope().covers(model))
                    .findFirst();
            if (covering.isPresent()) {
                throw refusal(covering.get());
            }
        }
        return new ProviderAdmission(key, model, view.open(key));
    }

    @Override
    public void told(Admission admission, RoundEnd end) {
        closer.told((ProviderAdmission) admission, end);
    }

    /** The round's configured model, named by its kind through the one owner (design D18). */
    private String modelOf(GatedRound round) {
        return switch (round) {
            case GatedRound.Stage stage -> RoundModel.ofStage(stage.block(), declarations);
            case GatedRound.Check check -> RoundModel.ofCheck(check.check());
            case GatedRound.Consult consult -> RoundModel.ofConsult(consult.block());
        };
    }

    /** The refusal naming {@code condition}: its facts, as the fold read them (the reason typed there, D10). */
    private static ProviderHoldRefusal refusal(ProviderCondition condition) {
        ProviderHold hold = new ProviderHold(
                condition.identity().key().executor(),
                condition.reason(),
                condition.resetsAt(),
                condition.identity().scope());
        return ProviderHoldRefusal.byCondition(hold, condition.refs().getFirst().id());
    }
}
