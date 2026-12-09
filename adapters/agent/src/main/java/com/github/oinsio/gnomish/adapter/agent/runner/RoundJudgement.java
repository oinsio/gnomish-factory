package com.github.oinsio.gnomish.adapter.agent.runner;

import com.github.oinsio.gnomish.adapter.agent.RoundAnswerFile;
import com.github.oinsio.gnomish.adapter.agent.RoundScratchDirectory;
import com.github.oinsio.gnomish.adapter.agent.program.AnswerOutcome;
import com.github.oinsio.gnomish.adapter.agent.program.ProgramEnd;
import com.github.oinsio.gnomish.adapter.agent.program.ProgramFailures;
import com.github.oinsio.gnomish.app.port.agent.AnswerFileRead;
import com.github.oinsio.gnomish.app.port.agent.AnswerFileReading;
import com.github.oinsio.gnomish.executorcontract.ExecutorRequest;
import com.github.oinsio.gnomish.executorcontract.ExecutorResult;
import com.github.oinsio.gnomish.executorcontract.FailureClass;
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason;
import com.github.oinsio.gnomish.executorcontract.Status;
import com.github.oinsio.gnomish.executorcontract.Usage;
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * The judgement of one agent round that ended (FR1, FR2, FR8, UX2 of extract-agent-round-runner): its
 * usage and status from the dialect, and for a completed round its answer in the form the dialect
 * declares for the role ({@link AnswerForm}; FR19, design D15 parts 1 and 2), read back from the
 * round's environment through the one answer read ({@link AnswerFileRead#in}) and made the result by
 * the one mapping a snapshot's recovery shares ({@link AnswerOutcome#ofAgent}; FR21, NFR-R5, D15).
 *
 * <p>The dialect's status maps to the contract's: {@link RoundStatus.Completed} to {@code completed};
 * {@link RoundStatus.LimitReached} to {@code failed/limit} whose reason is exactly the bound (the
 * escalation reads {@code budget exhausted: <bound>}); {@link RoundStatus.Broken} to {@code
 * failed/infrastructure} naming the exit code, the dialect's reason and the stderr tail; {@link
 * RoundStatus.ProviderHold} to {@code failed/infrastructure} with the hold's reason, {@code resumeAt}
 * and {@code modelScope} (design D1 of add-subscription-limit-gate). The round's usage rides every
 * judged result, its wall time the factory's when the dialect reports none.
 *
 * <p>An agent round keeps no state past its end (FR9, NFR-R2, design D4 as amended 2026-11-21): a
 * {@code decision-request} answer leaves with its question and options and no continuation key, since
 * the CLI's session lives on the worker and is no record. A file that does not read as an answer, or a
 * final answer the dialect found malformed (its structured-output retries exhausted among the causes),
 * is refused; what a refusal means follows the role, by the one mapping (FR20, design D15 part 3): a
 * {@code transform} round's quality failure, burning one attempt; a {@code verdict} or {@code
 * decision} request's cannot-verify. A declining reply is {@link AnswerOutcome#declined}'s (design D18
 * of add-decision-arbiter).
 *
 * <p>Implements FR1, FR2, FR8, FR9, FR19, FR20, FR21, NFR-R2, UX2 of extract-agent-round-runner; FR1,
 * FR2, FR17 of add-subscription-limit-gate.
 *
 * @param <E> the dialect's own event type
 */
final class RoundJudgement<E> {

    private final String name;
    private final AgentDialect<E> dialect;
    private final TaskExecutionEnvironment environment;
    private final RoundScratchDirectory scratch;
    private final ExecutorRequest request;

    /** The judgement of the executor {@code name}'s rounds of {@code request}, its stderr in {@code scratch}; all non-null. */
    RoundJudgement(
            String name,
            AgentDialect<E> dialect,
            TaskExecutionEnvironment environment,
            RoundScratchDirectory scratch,
            ExecutorRequest request) {
        this.name = name;
        this.dialect = dialect;
        this.environment = environment;
        this.scratch = scratch;
        this.request = request;
    }

    /** The round's {@code failed/infrastructure} for {@code cause}, named {@code why}, quoting its stderr tail. */
    ExecutorResult failure(InfrastructureReason why, String cause) {
        return ProgramFailures.infrastructure(
                ProgramFailures.Subject.AGENT, name, why, cause, scratch.tailForFailure());
    }

    /**
     * Judges a round that ended with no result to read, each end named by its reason (design D13 of
     * add-decision-arbiter): a bound the factory enforces, the post-exit bound included, is a {@code
     * deadline}; an interruption is {@code no-result}.
     *
     * @param end how the round ended, any end but an exit whose reader was joined; never null
     * @param postExitBound the bound the stdout reader was given after the exit; never null
     * @return the round's {@code failed/infrastructure}; never null
     */
    ExecutorResult unfinished(ProgramEnd end, Duration postExitBound) {
        return switch (end) {
            // An interrupt that cut the wait for the reader is the round's interruption, never the
            // bound's expiry (FR6 of fix-round-stdout-drain): the reader's wait keeps the flag set.
            case ProgramEnd.Exited ignored ->
                Thread.currentThread().isInterrupted()
                        ? failure(
                                InfrastructureReason.NO_RESULT,
                                "the round was interrupted while its stdout was still being read")
                        : failure(
                                InfrastructureReason.DEADLINE,
                                "its stdout did not end within the post-exit bound of " + postExitBound);
            case ProgramEnd.BoundExpired expired ->
                failure(
                        InfrastructureReason.DEADLINE,
                        "the " + expired.bound() + " bound of " + expired.value()
                                + " expired and its process tree was killed");
            case ProgramEnd.Interrupted ignored ->
                failure(InfrastructureReason.NO_RESULT, "the round was interrupted and its process tree killed");
        };
    }

    /**
     * Judges a round whose process exited and whose stdout reader was joined.
     *
     * @param exited the exit; never null
     * @param lines the round's line sink, joined; never null
     * @param answerFile the answer path the round's environment was handed; never null
     * @param roundEnd the instant an unfinished tool call is measured to; never null
     * @return the round's result; never null
     */
    ExecutorResult exited(ProgramEnd.Exited exited, DialectLines<E> lines, String answerFile, Instant roundEnd) {
        lines.reportCaps(name);
        ParsedEvents<E> events = lines.events();
        Usage usage = measured(dialect.usage(events, roundEnd), exited.wallTime());
        return switch (dialect.status(exited.exitCode(), events)) {
            case RoundStatus.Completed ignored -> answered(events, answerFile, usage);
            case RoundStatus.LimitReached limit ->
                new ExecutorResult(
                        Status.FAILED,
                        FailureClass.LIMIT,
                        null,
                        UntrustedText.agent(limit.bound()),
                        null,
                        usage,
                        List.of());
            case RoundStatus.Broken broken ->
                failure(
                                InfrastructureReason.NO_RESULT,
                                "exited " + exited.exitCode() + ": "
                                        + broken.reason().excerpt(512) + lines.volume())
                        .withUsage(usage);
            case RoundStatus.ProviderHold hold ->
                ProgramFailures.held(
                                ProgramFailures.Subject.AGENT,
                                name,
                                hold.reason(),
                                "its provider refused the round: "
                                        + hold.detail().excerpt(512),
                                scratch.tailForFailure(),
                                hold.resetsAt(),
                                hold.scope())
                        .withUsage(usage);
        };
    }

    private ExecutorResult answered(ParsedEvents<E> events, String answerFile, Usage usage) {
        return switch (dialect.answerForm(request.role())) {
            case AnswerForm.AgentFile ignored ->
                outcome(AnswerFileRead.in(environment, answerFile, UntrustedText::agent), usage);
            case AnswerForm.SchemaEnforced ignored -> replied(dialect.answer(request, events), answerFile, usage);
        };
    }

    /**
     * A schema-enforced reply, made the round's result (design D15 part 2): an answer is written to the
     * round's answer path by the one factory-side writer ({@link RoundAnswerFile}) before the round
     * closes — so a box round's snapshot carries it as it carried a file the agent wrote — and read
     * back through the one answer
     * read, which judges it against the contract as it judges any file at that path. A declining is no
     * answer file: the one mapping makes it the round's result whole (design D18 of add-decision-arbiter).
     */
    private ExecutorResult replied(DialectAnswer answer, String answerFile, Usage usage) {
        return switch (answer) {
            case DialectAnswer.Replied replied -> {
                RoundAnswerFile.put(environment, answerFile, replied.document());
                yield outcome(AnswerFileRead.in(environment, answerFile, UntrustedText::agent), usage);
            }
            case DialectAnswer.NoReply ignored ->
                outcome(AnswerFileRead.in(environment, answerFile, UntrustedText::agent), usage);
            // No file was written: the dialect's reason is the whole cause, and nothing is quoted.
            case DialectAnswer.Malformed malformed ->
                outcome(
                        new AnswerFileReading.Refused(
                                "its final answer does not match the answer's schema: "
                                        + malformed.reason().excerpt(512),
                                UntrustedText.agent("")),
                        usage);
            case DialectAnswer.Declined declined ->
                AnswerOutcome.declined(request.role(), name, declined.analysis(), scratch.tailForFailure(), usage);
        };
    }

    private ExecutorResult outcome(AnswerFileReading read, Usage usage) {
        return AnswerOutcome.ofAgent(request.role(), name, read, scratch.tailForFailure(), usage);
    }

    private static Usage measured(Usage usage, Duration wallTime) {
        return usage.wallMillis() != null
                ? usage
                : new Usage(usage.provenance(), wallTime.toMillis(), usage.models(), usage.tools());
    }
}
