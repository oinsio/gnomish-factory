package com.github.oinsio.gnomish.adapter.agent.program;

import com.github.oinsio.gnomish.domain.engine.ModelScope;
import com.github.oinsio.gnomish.executorcontract.Denial;
import com.github.oinsio.gnomish.executorcontract.ExecutorResult;
import com.github.oinsio.gnomish.executorcontract.FailureClass;
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason;
import com.github.oinsio.gnomish.executorcontract.ProviderHold;
import com.github.oinsio.gnomish.executorcontract.Status;
import com.github.oinsio.gnomish.executorcontract.Usage;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The {@code failed/infrastructure} results the factory itself reports for a run that produced no
 * readable result (FR2, FR6, NFR-R2 of define-executor-contract; FR1, FR8 of
 * extract-agent-round-runner): an expired bound, a process the environment would not start, a missing
 * or malformed result file, an answer the working-copy check refuses. The executor adapter reports
 * outcomes as results, never as exceptions ({@code Executor}), and decides no class beyond saying the
 * run could not deliver one; the engine's classifier does the rest. The reason is the factory's
 * sentence, naming the executor by its {@link Subject}, the cause and, where the process wrote one,
 * quoting the tail of its stderr through the log exit. A {@code program} run and an agent round are
 * reported alike, by this one class. Every result carries its {@link InfrastructureReason}, a
 * required parameter here (design D13 of add-decision-arbiter), so no producer can leave it out. A
 * request refused before it reached its executor is {@link #notIssued}, with the reported zero as its
 * usage (design D14 of add-decision-arbiter). A run its provider refused carries the hold's reset
 * instant and scope beside its reason ({@link #held}; design D1 of add-subscription-limit-gate).
 *
 * <p>Implements FR2, FR6, NFR-R2 of define-executor-contract; FR1, FR8 of extract-agent-round-runner;
 * FR11 of add-decision-arbiter; FR1 of add-subscription-limit-gate.
 */
public final class ProgramFailures {

    /** How much of the stderr tail a failure's reason quotes. */
    static final int TAIL_QUOTE_CHARS = 2048;

    /** What kind of executor a reason names: the noun before the executor's name. */
    public enum Subject {
        /** A law-declared {@code program} executor. */
        PROGRAM("program executor"),
        /** An agent CLI executor run by the agent round runner. */
        AGENT("agent executor");

        private final String noun;

        Subject(String noun) {
            this.noun = noun;
        }

        /** The head of a reason naming {@code executor}: the noun, the name and a colon. */
        String named(String executor) {
            return noun + " '" + executor + "': ";
        }
    }

    private ProgramFailures() {}

    /**
     * A run that delivered no result.
     *
     * @param subject what kind of executor ran; never null
     * @param executor the executor's name; never blank
     * @param why the reason, named by the component that observed the failure; never null
     * @param cause what went wrong, the factory's own words; never blank
     * @param stderrTail the tail of the process's stderr, possibly empty; never null
     * @return the result; never null
     */
    public static ExecutorResult infrastructure(
            Subject subject, String executor, InfrastructureReason why, String cause, UntrustedText stderrTail) {
        return failed(quoted(subject.named(executor) + cause, stderrTail), Usage.absent(), List.of(), why, null);
    }

    /**
     * A run its provider refused (design D1 of add-subscription-limit-gate): as {@link
     * #infrastructure}, with the hold's reset instant and model scope beside the reason. A hold that
     * names neither carries no {@link ProviderHold}, which the contract refuses empty.
     *
     * @param subject what kind of executor ran; never null
     * @param executor the executor's name; never blank
     * @param why the hold's reason, {@code quota} or {@code credit}; never null
     * @param cause what the provider refused, the factory's own words; never blank
     * @param stderrTail the tail of the process's stderr, possibly empty; never null
     * @param resetsAt the instant the hold ends, or {@code null} when not known
     * @param scope the model families the hold covers; {@link ModelScope#ALL} for every model
     * @return the result; never null
     */
    public static ExecutorResult held(
            Subject subject,
            String executor,
            InfrastructureReason why,
            String cause,
            UntrustedText stderrTail,
            @Nullable Instant resetsAt,
            ModelScope scope) {
        ProviderHold hold = resetsAt == null && scope.families().isEmpty()
                ? null
                : new ProviderHold(resetsAt == null ? null : resetsAt.getEpochSecond(), scope.families());
        return failed(quoted(subject.named(executor) + cause, stderrTail), Usage.absent(), List.of(), why, hold);
    }

    /**
     * A request the factory refused before it reached its executor — a box that could not be
     * materialized, a guard found dead before the request: {@code failed/infrastructure} in the
     * factory's words, with the reported zero ({@link Usage#knownZero()}) as its usage, since nothing
     * was spent. The zero is a fact, not an unknown: summed with a later try of the same request it
     * leaves that try's usage as it is, where an {@code ABSENT} one would make the request's usage
     * unreported (design D14 of add-decision-arbiter, as amended 2026-12-07).
     *
     * @param subject what kind of executor the request was for; never null
     * @param executor the executor's name; never blank
     * @param why the reason, named by the component that refused the request; never null
     * @param cause why the request was not issued, the factory's own words; never blank
     * @return the result; never null
     */
    public static ExecutorResult notIssued(Subject subject, String executor, InfrastructureReason why, String cause) {
        return failed(subject.named(executor) + cause, Usage.knownZero(), List.of(), why, null);
    }

    /**
     * A run whose result the factory refuses after the fact: {@code failed/infrastructure} in the
     * factory's words, its answer discarded, the usage and denials it reported kept, since they were
     * spent and met whatever the factory makes of the answer.
     *
     * @param subject what kind of executor ran; never null
     * @param executor the executor's name; never blank
     * @param why the reason, named by the component that refused the result; never null
     * @param cause why the result is refused, the factory's own words; never blank
     * @param discarded the result refused; never null
     * @return the refusal; never null
     */
    public static ExecutorResult discarded(
            Subject subject, String executor, InfrastructureReason why, String cause, ExecutorResult discarded) {
        return failed(subject.named(executor) + cause, discarded.usage(), discarded.denials(), why, null);
    }

    /** {@code reason}, followed by the quoted tail of the stderr when the process wrote one. */
    private static String quoted(String reason, UntrustedText stderrTail) {
        return stderrTail.isBlank()
                ? reason
                : reason + "; its stderr ended with: " + stderrTail.excerpt(TAIL_QUOTE_CHARS);
    }

    private static ExecutorResult failed(
            String reason, Usage usage, List<Denial> denials, InfrastructureReason why, @Nullable ProviderHold hold) {
        return new ExecutorResult(
                Status.FAILED,
                FailureClass.INFRASTRUCTURE,
                null,
                UntrustedText.factory(reason),
                null,
                usage,
                denials,
                null,
                null,
                null,
                why,
                hold);
    }
}
