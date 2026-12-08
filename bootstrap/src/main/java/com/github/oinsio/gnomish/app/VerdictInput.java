package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.adapter.agent.JudgeCriteriaPreflight;
import com.github.oinsio.gnomish.adapter.agent.JudgePromptBuilder;
import com.github.oinsio.gnomish.adapter.law.PipelineLaw;
import com.github.oinsio.gnomish.app.port.git.ProtectedAttemptChanges;
import com.github.oinsio.gnomish.domain.engine.TaskContext;
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck;
import com.github.oinsio.gnomish.domain.verification.ProtectedChanges;
import com.github.oinsio.gnomish.executorcontract.ExecutorResult;
import com.github.oinsio.gnomish.executorcontract.FailureClass;
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason;
import com.github.oinsio.gnomish.executorcontract.Status;
import com.github.oinsio.gnomish.executorcontract.Usage;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The {@code verdict} role input of a check round's request, taken from the check (design D2 of
 * extract-agent-round-runner): for a {@code judge} check — a check whose round view carries {@link
 * VerifyCheck.Token#JUDGE} and its criteria file as its identifier — the criteria prompt {@link
 * JudgePromptBuilder} renders from the run's frozen law and the task's briefing; for every other
 * check the text {@code check '<id>'}. The criteria preflight of a judge ({@link
 * JudgeCriteriaPreflight}) runs ahead of its request, before the request's environment is bound.
 *
 * <p>Every request also carries the protected paths the attempt changed (design D3 of
 * harden-verification-integrity), read through the run's one {@link ProtectedAttemptChanges} — the
 * source and matcher {@code diff-scope} judges by — ahead of the request too: a list that cannot be
 * read refuses the request {@code failed/infrastructure} rather than send it as empty (D2 item 5).
 *
 * <p>Holds the run's frozen law and its attempt changes, neither of which changes, so one instance
 * serves every check round of a run.
 *
 * <p>Implements FR4 of extract-agent-round-runner; FR4 of harden-verification-integrity.
 */
final class VerdictInput {

    /**
     * The role input of a run that has no law to render a judge from: a check's identifier only, and
     * no protected path, since a run with no law declares none.
     */
    static final VerdictInput IDENTIFIER_ONLY = new VerdictInput(null, null);

    private final @Nullable PipelineLaw law;
    private final @Nullable ProtectedAttemptChanges changes;

    private VerdictInput(@Nullable PipelineLaw law, @Nullable ProtectedAttemptChanges changes) {
        this.law = law;
        this.changes = changes;
    }

    /**
     * The role input of a run's check rounds over its frozen law.
     *
     * @param law the run's frozen law, the source of a judge's acceptance criteria; never null
     * @param changes the run's attempt changes with the law's matcher, the source of every request's
     *     protected changes; never null
     * @return the role input; never null
     */
    static VerdictInput of(PipelineLaw law, ProtectedAttemptChanges changes) {
        return new VerdictInput(law, changes);
    }

    /**
     * The answer of a judge check whose criteria cannot be read, ahead of its request.
     *
     * @param check the check, in its round view; never null
     * @return the {@code failed/infrastructure} refusal naming the criteria file, or empty for a
     *     readable judge and for every other check
     */
    Optional<ExecutorResult> refusal(VerifyCheck.Executor check) {
        if (check.token() != VerifyCheck.Token.JUDGE) {
            return Optional.empty();
        }
        return JudgeCriteriaPreflight.refusal(judgeLaw(), check.checkId());
    }

    /**
     * The protected paths the current attempt changed, read once for one request, or the {@code
     * failed/infrastructure} answer of a check whose list cannot be read.
     *
     * @param check the check, in its round view; never null
     * @return the read; never null
     */
    ProtectedRead protectedChanges(VerifyCheck.Executor check) {
        if (changes == null) {
            return new ProtectedRead.Known(new ProtectedChanges(List.of()));
        }
        return switch (changes.read()) {
            case ProtectedAttemptChanges.Read.Known known -> new ProtectedRead.Known(known.changes());
            case ProtectedAttemptChanges.Read.Unknown unknown ->
                new ProtectedRead.Refused(new ExecutorResult(
                        Status.FAILED,
                        FailureClass.INFRASTRUCTURE,
                        null,
                        UntrustedText.factory("check '" + check.checkId() + "' sends no verdict request: the"
                                + " protected paths the attempt changed are unknown, since " + unknown.why()),
                        null,
                        Usage.knownZero(),
                        List.of(),
                        null,
                        null,
                        unknown.details(),
                        // No request is sent: a rule the next try meets again (design D13).
                        InfrastructureReason.REFUSED,
                        null));
        };
    }

    /**
     * The role input text of {@code check}'s request.
     *
     * @param check the check, in its round view; never null
     * @param context the task's identity, goal and decisions, a judge's briefing; never null
     * @param stage the name of the stage whose attempt the check grades, which decides the decisions
     *     a judge is briefed with (FR9 of add-decision-arbiter); never null
     * @param protectedChanges the protected paths the attempt changed, a judge's data; never null
     * @return the text; never null
     */
    String text(VerifyCheck.Executor check, TaskContext context, String stage, ProtectedChanges protectedChanges) {
        if (check.token() != VerifyCheck.Token.JUDGE) {
            return "check '" + check.checkId() + "'";
        }
        return new JudgePromptBuilder(judgeLaw()).verdictInput(check.checkId(), context, stage, protectedChanges);
    }

    private PipelineLaw judgeLaw() {
        if (law == null) {
            throw new IllegalStateException("a judge check round needs the run's frozen law, and this one has none");
        }
        return law;
    }

    /** The protected changes of one request, or the answer of a check that sends none. */
    sealed interface ProtectedRead {

        /**
         * The list is known.
         *
         * @param changes the list the request carries, possibly empty; never null
         */
        record Known(ProtectedChanges changes) implements ProtectedRead {}

        /**
         * The list is unknown, and the check sends no request.
         *
         * @param refusal the check's {@code failed/infrastructure} answer; never null
         */
        record Refused(ExecutorResult refusal) implements ProtectedRead {}
    }
}
