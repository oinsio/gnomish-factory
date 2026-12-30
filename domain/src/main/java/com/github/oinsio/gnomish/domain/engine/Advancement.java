package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.domain.pipeline.Signal;
import com.github.oinsio.gnomish.domain.pipeline.SignalSource;
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition;
import com.github.oinsio.gnomish.domain.pipeline.StageExit;
import com.github.oinsio.gnomish.domain.pipeline.TransitionLimits;
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The one chooser of a position in a pipeline (FR8): where a task starts ({@link #start}), the
 * exit of a stage ({@link #afterGate}), the {@link Position} a pass of a stage leaves the task at
 * ({@link #positionAfter}), where a signal leads ({@link #positionOn}), and where an approval leads
 * ({@link #afterApproval}). Kept out of {@link Engine} so the driver loop stays small and under the
 * file-size cap; a stateless bag of static helpers, holding nothing.
 *
 * <p>{@link #start} is the single owner of the start position (design D5 of
 * model-task-run-aggregate): the first stage of the pipeline, or the stage a manual run names. Every
 * way of starting a task — the tracker claim, the manual run, and the readers that resume a branch
 * with no recorded state yet — takes it from here, through {@link TaskState#atStart} or, where only
 * the stage is wanted, directly; nothing else spells the pipeline's first stage.
 *
 * <p>{@link #positionAfter} is the single owner of "what a pass leaves as position" (design D7 of
 * make-checkpoint-gate-durable): the round commit records it, and the approval of a gate reaches
 * its {@code AUTO} branch, {@link #afterGate}, only through {@link #afterApproval}; the
 * pass with no signal reaches it only through {@link TaskState#recordPassAndAdvance}.
 *
 * <p>{@link #positionOn} is the single owner of "where a signal leads" (design D16 of
 * add-signal-transitions): a chosen position, a refusal naming what stops the transition, or no
 * rule. The pass transition of {@link TaskState} and {@link TaskRun#handle} take its answer;
 * {@link TaskState}'s {@code signalled} transitions take their position from its {@link
 * PositionChoice.Chosen}.
 *
 * <p>{@link #afterApproval} is the single owner of "where an approval leads" (design D16, D21 of
 * add-signal-transitions): the target of the gate's pending signal, or the stage's exit. The
 * approval transition, {@link TaskState#approved}, takes its answer, and {@link TransitionStanding}
 * reports it. {@link #holds} is the one answer to "does the law still hold this rule" (FR15 of
 * add-signal-transitions), over the lookup {@link #positionOn} and {@link #afterApproval} use.
 *
 * <p>Implements FR8 of add-stage-engine; FR1, FR3 of make-checkpoint-gate-durable; FR8 of
 * model-task-run-aggregate; FR2, FR6, FR7, FR14, FR15, FR16 of
 * add-signal-transitions.
 */
public final class Advancement {

    /**
     * How many firings of one rule in a row may not carry the same blocking finding (design D10 of
     * add-signal-transitions). A constant of the domain and no setting of the law: a rule's limit
     * already bounds the loop.
     */
    private static final int NO_PROGRESS_FIRINGS = 3;

    private Advancement() {}

    /**
     * The position a new task starts at: the first stage of {@code definition}'s declared order
     * (FR8 of model-task-run-aggregate, design D5).
     *
     * @param definition the pipeline the task runs; never null, never without a stage
     * @return the start position; never null
     */
    public static Position.AtStage start(PipelineDefinition definition) {
        return new Position.AtStage(definition.stages().getFirst().name());
    }

    /**
     * The position a manual run that names {@code stageName} starts at: that stage of {@code
     * definition} (FR8 of model-task-run-aggregate, design D5). The caller reports a name the
     * pipeline does not declare to its operator in its own words; this refuses one that reaches it.
     *
     * @param definition the pipeline the task runs; never null
     * @param stageName the stage the run names; must be a stage of {@code definition}
     * @return the start position at the named stage; never null
     * @throws IllegalArgumentException if {@code definition} declares no stage of that name
     */
    public static Position.AtStage start(PipelineDefinition definition, String stageName) {
        for (StageDefinition stage : definition.stages()) {
            if (stage.name().equals(stageName)) {
                return new Position.AtStage(stage.name());
            }
        }
        throw new IllegalArgumentException("the pipeline declares no stage named '" + stageName + "'");
    }

    /**
     * Where a pass of {@code stage} leaves the task, decided by the stage's advancement mode. A
     * {@code MANUAL} stage leaves the task <em>at the gate</em>, {@link Position.AwaitingApproval}
     * naming the stage that passed, never past it: the position is the gate, so no tip ever says
     * "continue" before the approval that allows it is recorded (FR1 of
     * make-checkpoint-gate-durable, design D1, which reversed the earlier mode-blind rule). An
     * {@code AUTO} stage leaves it at its exit ({@link #afterGate}). The pass transition, {@link
     * TaskState#recordPassAndAdvance}, asks this to decide what a passing round's own commit records
     * (FR4 of harden-task-branch-contract; D6 of model-task-run-aggregate); no other caller does.
     *
     * @param definition the pipeline whose main line and side stages are read; never null
     * @param stage the stage that just passed; never null
     * @return the position the pass leaves the task at; never null
     */
    static Position positionAfter(PipelineDefinition definition, StageDefinition stage) {
        return switch (stage.advancement()) {
            case MANUAL -> new Position.AwaitingApproval(stage.name());
            case AUTO -> afterGate(definition, stage);
        };
    }

    /**
     * The exit of {@code stage}: where a pass with no signal leaves the task, the stage's own
     * advancement mode aside (row 2 of add-signal-transitions; FR8). A side stage leaves by its
     * declared {@code exit:}, to {@link Position.AtStage} the stage it names or the explicit {@link
     * Position.PipelineEnd}; a main-line stage to the next stage of the main line, or the pipeline
     * end when it is the last (design D2 of add-signal-transitions). This is the {@code AUTO} branch
     * of {@link #positionAfter} and the position an approved gate with no pending signal moves to.
     * Private: an approval asks {@link #afterApproval}, since the exit alone would drop the signal a
     * gate holds (design D16 of add-signal-transitions; D2, D7 of make-checkpoint-gate-durable).
     * Matches by name, so it resolves against the pipeline the run is driving even if {@code stage}
     * is a different instance; a stage the pipeline does not declare has nothing after it.
     *
     * @param definition the pipeline whose main line and side stages are read; never null
     * @param stage the stage the task moves past; never null
     * @return the following position; never null and never a gate
     * @throws IllegalStateException when {@code stage} is a side stage that declares no exit, which
     *     the load checks refuse
     */
    private static Position afterGate(PipelineDefinition definition, StageDefinition stage) {
        for (StageDefinition side : definition.sideStages()) {
            if (side.name().equals(stage.name())) {
                return exitOf(side);
            }
        }
        var stages = definition.stages();
        for (int i = 0; i + 1 < stages.size(); i++) {
            if (stages.get(i).name().equals(stage.name())) {
                return new Position.AtStage(stages.get(i + 1).name());
            }
        }
        return new Position.PipelineEnd();
    }

    private static Position exitOf(StageDefinition side) {
        return switch (side.exit()
                .orElseThrow(
                        () -> new IllegalStateException("the side stage '" + side.name() + "' declares no exit"))) {
            case StageExit.ToStage(var target) -> new Position.AtStage(target);
            case StageExit.End ignored -> new Position.PipelineEnd();
        };
    }

    /**
     * The position a signal given at {@code stage} by {@code source} chooses, judged against {@code
     * counts} (design D1, D6 of add-signal-transitions): the rule of the stage for the signal that
     * allows the source, looked up over the main line and the side stages, leads to its target
     * ({@link PositionChoice.Chosen}) unless something stops it ({@link PositionChoice.Refused}); with
     * no such rule the answer is {@link PositionChoice.NoRule}. Three things stop a transition, and the
     * first that holds is named (D10):
     *
     * <ol>
     *   <li>no progress: the rule's last three firings, this one included, carry one blocking finding
     *       ({@link RepeatedFindings}). It is named even when a limit is spent too, because the defect
     *       tells a human more than a number does;
     *   <li>one more transition would exceed the rule's limit, {@link TransitionLimits#ruleLimitFor};
     *   <li>one more would exceed the task limit.
     * </ol>
     *
     * <p>The one answer to "where does this signal lead" (design D16): the pass transition of {@link
     * TaskState} asks it for a stage's signal (rows 13 and 14), {@link TaskRun#handle} for the signal
     * of an arbiter's decision (rows 17, 18) and of a human's reply (rows 19, 22). The stage's
     * advancement mode does not enter: a signalled pass of a {@code manual} stage stops at its gate
     * (row 15), which is the pass transition's concern.
     *
     * @param definition the pipeline whose law and limits are read; never null
     * @param stage the name of the stage the signal is given at; never null
     * @param signal the signal given; never null
     * @param source who gave it; never null
     * @param counts the transition counts the transition is judged against: for a human's signal,
     *     the counts after the reset its act makes; never null
     * @param findings the findings given with the signal, empty for a decision's; never null
     * @return the chosen target, the refusal naming what stops it, or no rule; never null
     */
    static PositionChoice positionOn(
            PipelineDefinition definition,
            String stage,
            Signal signal,
            SignalSource source,
            TransitionCounts counts,
            List<VerdictAnswer.Result> findings) {
        var ref = new RuleRef(stage, signal);
        var rule = ruleFor(definition, ref, source);
        if (rule == null) {
            return new PositionChoice.NoRule();
        }
        var repeated = RepeatedFindings.of(counts, ref, findings, NO_PROGRESS_FIRINGS);
        if (!repeated.isEmpty()) {
            return new PositionChoice.Refused(ref, PositionChoice.Limit.NO_PROGRESS, NO_PROGRESS_FIRINGS, repeated);
        }
        var limits = definition.transitionLimits();
        int ruleLimit = limits.ruleLimitFor(rule);
        if (counts.ofRule(ref) >= ruleLimit) {
            return new PositionChoice.Refused(ref, PositionChoice.Limit.RULE, ruleLimit);
        }
        if (counts.task() >= limits.taskLimit()) {
            return new PositionChoice.Refused(ref, PositionChoice.Limit.TASK, limits.taskLimit());
        }
        return new PositionChoice.Chosen(new Position.AtStage(rule.target()), new EntryReason(ref, source));
    }

    /**
     * Where the approval of {@code gate} leads (row 21 of add-signal-transitions; design D16, D21):
     * the target of the pending signal's rule, or, with no signal pending, the exit of the gate's
     * stage ({@link #afterGate}). A pending signal whose rule the law no longer holds, or whose rule
     * no longer allows the signal's source, answers {@link ApprovalTarget.RuleGone}; a gate that
     * left the law took its rules with it.
     *
     * <p>No limit is judged: an approval is a human act, which sets both working counts to zero
     * (design D6), and a limit is at least one.
     *
     * @param definition the pipeline whose law is read; never null
     * @param gate the name of the stage whose gate is approved; never null
     * @param pending the signal recorded at the gate, empty when none is; never null
     * @return the position the approval moves to, or that the pending signal's rule is gone; never null
     * @throws IllegalStateException when no signal is pending and the pipeline does not declare
     *     {@code gate}, so there is no stage whose exit to take
     */
    static ApprovalTarget afterApproval(PipelineDefinition definition, String gate, Optional<PendingSignal> pending) {
        if (pending.isPresent()) {
            var reason = reasonAt(gate, pending.get());
            var rule = ruleFor(definition, reason.rule(), reason.source());
            return rule == null
                    ? new ApprovalTarget.RuleGone(reason.rule())
                    : new ApprovalTarget.Leads(new Position.AtStage(rule.target()));
        }
        var stage = definition.findStage(gate);
        if (stage == null) {
            throw new IllegalStateException(
                    "the pipeline declares no stage named '" + gate + "', so its gate has no exit");
        }
        return new ApprovalTarget.Leads(afterGate(definition, stage));
    }

    /**
     * Whether {@code definition} holds the rule {@code ref} names and the rule allows {@code source}
     * to give its signal: the condition every recorded signal is read under (FR15 of
     * add-signal-transitions). No limit is judged, since a transition already taken may have spent one.
     *
     * @param definition the pipeline whose law is read; never null
     * @param ref the rule's name; never null
     * @param source who gave the recorded signal; never null
     */
    static boolean holds(PipelineDefinition definition, RuleRef ref, SignalSource source) {
        return ruleFor(definition, ref, source) != null;
    }

    /**
     * Why a visit that follows {@code pending} runs: the rule of the stage whose gate holds the
     * signal, and who gave it.
     *
     * @param gate the name of the stage whose gate holds the signal; never null
     * @param pending the signal the gate holds; never null
     * @return the reason; never null
     */
    static EntryReason reasonAt(String gate, PendingSignal pending) {
        return new EntryReason(new RuleRef(gate, pending.signal()), pending.source());
    }

    /**
     * The rule {@code ref} names in {@code definition}, over the main line and the side stages,
     * whoever may give its signal. The one lookup of a recorded rule in a law.
     *
     * @param definition the pipeline whose law is read; never null
     * @param ref the rule's name; never null
     * @return the rule, or null when the law no longer holds it
     */
    static @Nullable TransitionRule ruleNamed(PipelineDefinition definition, RuleRef ref) {
        var stage = definition.findStage(ref.stage());
        if (stage == null) {
            return null;
        }
        for (TransitionRule rule : stage.transitionRules()) {
            if (rule.signal().equals(ref.signal())) {
                return rule;
            }
        }
        return null;
    }

    /** The rule {@code ref} names, when it allows {@code source} to give its signal; else null. */
    private static @Nullable TransitionRule ruleFor(PipelineDefinition definition, RuleRef ref, SignalSource source) {
        var rule = ruleNamed(definition, ref);
        return rule != null && rule.sources().contains(source) ? rule : null;
    }
}
