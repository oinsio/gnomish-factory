package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.DoNotMutate;
import com.github.oinsio.gnomish.domain.engine.EscalationReport.DecisionNeeded;
import com.github.oinsio.gnomish.domain.pipeline.Signal;
import java.time.Instant;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * A single human decision recorded for a task. Decisions are context, never
 * commands (design D6): the engine carries the free-text {@code body} verbatim
 * through to executor and judge requests and never parses directives out of it.
 * The optional metadata locates the decision — which stage it pertains to, who
 * made it, and when — but the engine never interprets any of it either.
 *
 * <p>Inert value data compared by content; a blank {@code body} is rejected
 * because a decision with no message is meaningless context.
 *
 * <p>A decision that answers a decision request records the request it answers — the question and
 * its options, as the {@code UntrustedText} they were minted in — so the next round's briefing can
 * render them with the reply from the branch record alone (design D4 as amended 2026-11-21 of
 * extract-agent-round-runner). It is built only by {@link DecisionBuilder#answering}; the branch
 * document's reader rebuilds it as recorded ({@code DecisionOwnerSpec}).
 *
 * <p>Every decision carries its {@link DecisionScope} (design D8 as amended 2026-12-07 of
 * add-decision-arbiter): no constructor takes a decision without one, so the reach of a record is
 * decided where it is built — {@link DecisionBuilder#answering} stamps {@link DecisionScope#TASK}, a
 * human's decision always being task-wide, and {@link DecisionBuilder#consulted} takes the scope the
 * recorded consult carries.
 *
 * <p>A {@link DecisionScope#STAGE} decision names its stage: the two fields are only true together,
 * so a {@code stage} scope with an absent or blank {@code stage} is refused here (design D8 as amended
 * 2026-12-07 of add-decision-arbiter, task 5.3a). No producer builds one — {@link
 * DecisionBuilder#consulted} always has the consult's stage — and the branch document's reader reads
 * such a hand-edited entry as {@link DecisionScope#TASK}, so the rendering never meets one.
 *
 * <p>A decision may overrule an earlier one by its <em>number</em>: the earlier record's position in
 * the task's append-only decision list, counted from one (design D8, second amendment of 2026-12-07,
 * of add-decision-arbiter). The number is optional — {@code null} when the decision overrules none —
 * and, when present, at least one. Its one producer is a human's reply whose first line is exactly
 * {@code Supersedes: #<n>}, read by {@link DecisionBuilder#answering}; an arbiter's decision never
 * overrules.
 *
 * <p>The {@code answers} component names its type by the imported simple name, not as {@code
 * EscalationReport.@Nullable DecisionNeeded}: javac (measured on JDK 27) drops that qualified form's
 * annotation from the compact canonical constructor's parameter in the class file (it lands as a
 * stray {@code FIELD} entry), so NullAway in another module read the parameter as non-null and
 * refused a {@code null} answer. The simple-name form lands on the parameter.
 *
 * <p>A decision may give a {@link Signal} (design D7 of add-signal-transitions): the signal a
 * human's {@code Signal: <name>} line or an arbiter's choice of a rule's option names travels in the
 * decision to {@link TaskRun#handle}, which follows the stage's rule for it when the law has one
 * that allows the decision's source. The body is still carried verbatim; the signal is read from it
 * by the one decision builder, never by the engine.
 *
 * <p>Implements FR7 of add-stage-engine; FR9, NFR-R2 of extract-agent-round-runner; FR9 of
 * add-decision-arbiter; FR6 of add-signal-transitions.
 *
 * @param body the free-text decision message, carried verbatim; never blank
 * @param stage the stage the decision pertains to, or {@code null} if unscoped; never absent or
 *     blank when {@code scope} is {@link DecisionScope#STAGE}
 * @param author who made the decision, or {@code null} if unattributed
 * @param time when the decision was recorded, or {@code null} if unknown
 * @param answers the decision request this decision answers, or {@code null} when it answers none
 * @param scope how far the decision reaches into later rounds' briefings; never null
 * @param supersedes the number of the earlier record this decision overrules, counted from one, or
 *     {@code null} when it overrules none
 * @param signal the signal the decision gives; empty when it gives none
 */
public record Decision(
        String body,
        @Nullable String stage,
        @Nullable String author,
        @Nullable Instant time,
        @Nullable DecisionNeeded answers,
        DecisionScope scope,
        @Nullable Integer supersedes,
        Optional<Signal> signal) {

    public Decision {
        body = requireNonBlank(body, "body");
        requireStageOfStageScope(scope, stage);
        supersedes = requirePositive(supersedes);
    }

    /** A decision that gives no signal. */
    public Decision(
            String body,
            @Nullable String stage,
            @Nullable String author,
            @Nullable Instant time,
            @Nullable DecisionNeeded answers,
            DecisionScope scope,
            @Nullable Integer supersedes) {
        this(body, stage, author, time, answers, scope, supersedes, Optional.empty());
    }

    /** A decision that overrules no earlier record and gives no signal. */
    public Decision(
            String body,
            @Nullable String stage,
            @Nullable String author,
            @Nullable Instant time,
            @Nullable DecisionNeeded answers,
            DecisionScope scope) {
        this(body, stage, author, time, answers, scope, null, Optional.empty());
    }

    /**
     * A decision that answers no decision request — a reply to another escalation, or one written
     * before decisions recorded their question — and overrules no earlier record and gives no signal.
     */
    public Decision(
            String body, @Nullable String stage, @Nullable String author, @Nullable Instant time, DecisionScope scope) {
        this(body, stage, author, time, null, scope, null, Optional.empty());
    }

    /**
     * Fails fast on a blank {@code body}: a decision that carries no message is
     * useless context (FR7). Kept as an explicit static method rather than inline
     * in the compact constructor: PIT's record filter suppresses all mutations
     * inside a record's canonical constructor, which would silently exempt this
     * validation from the 100% mutation gate.
     *
     * <p>PIT M4 documented exception (build.gradle has the full rationale):
     * {@code @DoNotMutate} because PIT's Gregor engine crashes its own minion JVM
     * (RUN_ERROR, not a real test gap) mutating some bytecode shapes of this
     * record's component-adjacent private methods on JDK 17+
     * (hcoles/pitest#1285, a JVMTI RedefineClasses restriction on
     * NestHost/NestMembers/Record attributes — not fixable via PIT config).
     * Otherwise fully covered by DecisionSpec.
     */
    @DoNotMutate
    private static String requireNonBlank(String value, String component) {
        if (value.isBlank()) {
            throw new IllegalArgumentException("Decision." + component + " must not be blank");
        }
        return value;
    }

    /**
     * Fails fast on a {@code stage} scope that names no stage: such a record has no stage to be
     * rendered in (D8 as amended 2026-12-07). A static method rather than inline in the compact
     * constructor for the same reason as {@link #requireNonBlank}.
     *
     * <p>{@code @DoNotMutate} for the JVMTI redefinition limit (hcoles/pitest#1285), as {@link
     * #requireNonBlank}: measured 2026-12-07 on {@code -PpitScope=…Decision}, three runs, the
     * negated-conditional mutant of the {@code scope == STAGE} test ends the minion with RUN_ERROR on
     * every run, while the negated-conditional mutants of the null and blank tests are killed. Covered
     * by DecisionSpec (null, empty and blank stages refused under a stage scope; a named stage
     * accepted; a task scope with null, empty or named stage accepted).
     */
    @DoNotMutate
    private static void requireStageOfStageScope(DecisionScope scope, @Nullable String stage) {
        if (scope == DecisionScope.STAGE && (stage == null || stage.isBlank())) {
            throw new IllegalArgumentException("Decision.stage must name a stage when the scope is stage");
        }
    }

    /**
     * Fails fast on a number below one: a record's number counts from one (D8, second amendment of
     * 2026-12-07). A static method rather than inline in the compact constructor for the same
     * reason as {@link #requireNonBlank}: PIT's record filter would exempt it from the gate.
     *
     * <p>{@code @DoNotMutate} for the JVMTI redefinition limit (hcoles/pitest#1285), as {@link
     * #requireNonBlank}: measured 2026-12-07 on {@code -PpitScope=…Decision}, the conditional-boundary
     * mutant and one negated-conditional mutant of the {@code supersedes < 1} test end the minion with
     * RUN_ERROR on every run, while the other negated-conditional and the return-value mutants of this
     * method are killed. Covered by DecisionSpec (numbers 1, 2, 41, none accepted; 0, -1 and the minimum
     * rejected).
     */
    @DoNotMutate
    private static @Nullable Integer requirePositive(@Nullable Integer supersedes) {
        if (supersedes != null && supersedes < 1) {
            throw new IllegalArgumentException("Decision.supersedes must be at least 1, was " + supersedes);
        }
        return supersedes;
    }
}
