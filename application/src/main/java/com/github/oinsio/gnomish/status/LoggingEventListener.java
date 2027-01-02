package com.github.oinsio.gnomish.status;

import com.github.oinsio.gnomish.domain.engine.EngineEvent;
import com.github.oinsio.gnomish.domain.engine.PositionChoice;
import com.github.oinsio.gnomish.domain.engine.RecordedConsult;
import com.github.oinsio.gnomish.domain.engine.port.EngineEventListener;
import com.github.oinsio.gnomish.logtext.LogText;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link EngineEventListener} adapter that logs one structured line per {@link EngineEvent} to
 * the rolling file appender (task 8.1) — INFO for every event but a pending check's poll, which is
 * DEBUG, and a transition a limit refused, which is a coded WARN (NFR-O1 of add-signal-transitions);
 * a poll is DEBUG since it is emitted once per poll of a loop (the level table of the logging rule; NFR-O1 of
 * migrate-verify-to-executor-contract), so a "days-horizon post-mortem" (design
 * D9's stated audience) can reconstruct a run's shape straight from the log file without replaying
 * the JSON status contract. Every line is logged through SLF4J with parameterized arguments — never
 * string concatenation — matching the established idiom in {@code
 * com.github.oinsio.gnomish.domain.engine.Events} and {@code
 * com.github.oinsio.gnomish.app.ManualRunRunner}.
 *
 * <p>Because the console appender is WARN+ only (task 8.1), every line this listener logs at INFO
 * lands in the file alone and never reaches the operator's console dialog — exactly what NFR-O2's
 * "stdout belongs to the dialog" requires.
 *
 * <p>The {@code taskId}/{@code stage}/{@code attempt} MDC keys are already set by the time this
 * listener runs (task 8.2, {@link MdcEventListener}), so most lines carry only the payload of their
 * event kind, a short summary rather than a dump of the record. Two spell the key in the message
 * although the MDC carries it: an arbiter consult's line (NFR-O1 of add-decision-arbiter, design D17
 * as amended at task 8.3) and the attempt line, which names the attempt that finished (FR3 of
 * fix-untruthful-operator-reports) — the MDC's {@code attempt} already names the next one.
 *
 * <p>A check's {@code label} is not the factory's own text: {@link
 * com.github.oinsio.gnomish.domain.engine.CheckRef#of} derives it from the target repository's
 * {@code .gnomish/} manifest — {@code command:<command>}, {@code judge:<criteriaFile>} — which a
 * gnome or an untrusted pull request writes. It therefore reaches a line only through {@link
 * LogText}, exactly as {@code ShellCommandCheckRunner} sanitizes the same string for its own
 * identity (FR6 of harden-logging-observability).
 *
 * <p>Every branch here is a plain SLF4J logging call with no I/O beyond the logging framework
 * itself, so — like {@link MdcEventListener} and {@link StatusEventListener} — this class needs no
 * defensive exception handling to satisfy the port's "never throw past {@code onEvent}" contract.
 *
 * <p>Implements NFR-O2 of add-manual-run; NFR-O2, UX3 of define-executor-contract; NFR-O1, UX1 of
 * migrate-verify-to-executor-contract; NFR-C2, UX3 of extract-agent-round-runner; FR6 of
 * harden-verification-integrity (a finished check's line names its severity); NFR-O1 of
 * add-decision-arbiter (an arbiter consult's line); FR3, FR8, FR9 of fix-untruthful-operator-reports;
 * NFR-O1 of add-signal-transitions (the transition lines).
 */
public final class LoggingEventListener implements EngineEventListener {

    private static final Logger log = LoggerFactory.getLogger(LoggingEventListener.class);

    /** How the round line spells a value the round has none of. */
    private static final String ABSENT = "-";

    /** The characters of the gnome's question a consult's line and a decision request's line quote. */
    static final int REQUEST_EXCERPT_CHARS = 512;

    /**
     * Logs one structured line for {@code event} (DEBUG for a poll, WARN for a refused transition, INFO otherwise), with content specific to its kind, by an
     * exhaustive switch over the sealed {@link EngineEvent} variants — no {@code default} arm, so a
     * new variant fails to compile here until its log line is added.
     *
     * <p>Implements NFR-O2 of add-manual-run.
     *
     * @param event the event that just occurred; never null
     */
    @Override
    public void onEvent(EngineEvent event) {
        switch (event) {
            case EngineEvent.RunStarted started ->
                log.info(
                        "run started: position={}, stageAttempts={}",
                        OutcomeLines.position(started.position()),
                        started.attemptsUsed());
            case EngineEvent.AttemptStarted started -> log.info("attempt started: {}", started.key());
            case EngineEvent.ExecutionFinished finished -> logExecutionFinished(finished);
            case EngineEvent.CheckStarted started ->
                log.info("check started: {}", started.check().label().forLog());
            case EngineEvent.PendingPolled polled ->
                log.debug(
                        "pending poll: executor={}, key={}, turn={}, elapsed={}, remaining={}",
                        polled.executor(),
                        polled.keyPrefix().forLog(),
                        polled.turn(),
                        polled.elapsed(),
                        polled.remaining());
            case EngineEvent.PendingTimedOut timedOut -> logTimedOut(timedOut);
            case EngineEvent.CheckFinished finished ->
                log.info(
                        "check finished: {} -> {} ({})",
                        finished.result().checkRef().label().forLog(),
                        finished.result().verdict().getClass().getSimpleName(),
                        finished.result().severity().wire());
            case EngineEvent.AttemptFinished finished -> log.info("{}", OutcomeLines.attemptFinished(finished));
            case EngineEvent.ArbiterConsulted consulted -> logConsulted(consulted);
            case EngineEvent.TransitionTaken taken -> logTaken(taken);
            case EngineEvent.TransitionRefused refused -> logRefused(refused);
            case EngineEvent.TaskFinished finished -> logTaskFinished(finished);
        }
    }

    /**
     * The run's closing line and, for a decision request, the question's line (FR8, FR9 of
     * fix-untruthful-operator-reports), both rendered by {@link OutcomeLines}.
     */
    private void logTaskFinished(EngineEvent.TaskFinished finished) {
        log.info("{}", OutcomeLines.taskFinished(finished.outcome()));
        String question = OutcomeLines.question(finished.taskId(), finished.outcome(), REQUEST_EXCERPT_CHARS);
        if (question != null) {
            log.info("{}", question);
        }
    }

    /**
     * The round's line (NFR-O2, UX3 of define-executor-contract): the executor, the protocol version
     * it was spoken in, the role, the status, the failure class and the bound it reached, in the
     * words {@link RoundOutcomeWords} owns, beside the round's usage; absent values are {@code -}. A
     * round that went {@code pending} names the prefix of the key its {@code start} answered, or of
     * the key a resume took from its pending record, as the ledger does (UX3, NFR-C2 of
     * extract-agent-round-runner): a {@code run} has no ledger, so this line is where its operator
     * reads a re-driven {@code start} or a resumed poll. The executor's version, a reported bound and
     * a key are its own text and leave through their log exit; the usage is {@link UsageText}'s (D9).
     */
    private void logExecutionFinished(EngineEvent.ExecutionFinished finished) {
        var status = finished.status();
        var bound = RoundOutcomeWords.bound(status);
        log.info(
                "execution finished: executor={}, protocolVersion={}, role={}, status={}, class={}, bound={},"
                        + " pendingKey={}, resumedKey={}, wallTime={}, usage={}",
                RoundOutcomeWords.executorForLog(finished.executor()),
                orDash(RoundOutcomeWords.protocolVersion(finished.executor())),
                RoundOutcomeWords.STAGE_ROLE,
                RoundOutcomeWords.status(status),
                orDash(RoundOutcomeWords.failureClass(status)),
                bound == null ? ABSENT : bound.forLog(),
                keyForLog(finished.pendingKey()),
                keyForLog(finished.resumedKey()),
                orDash(finished.usage().wallTime()),
                UsageText.usage(finished.usage().byModel()));
    }

    /**
     * The timeout's line (NFR-O1, UX1 of migrate-verify-to-executor-contract): the executor, the last
     * key's prefix, the elapsed wait, the class the engine resolved the wait to and its details —
     * for an {@code scm-status} check every expected context still absent. INFO, not WARN: a
     * timeout is a verdict the verify chain classifies, and the attempt's own outcome is the line an
     * operator acts on.
     */
    private void logTimedOut(EngineEvent.PendingTimedOut timedOut) {
        var details = timedOut.failure().details();
        log.info(
                "pending poll timed out: executor={}, key={}, elapsed={}, class={}, awaiting={}",
                timedOut.executor(),
                timedOut.keyPrefix().forLog(),
                timedOut.elapsed(),
                timedOut.failure().failureClass(),
                details == null ? ABSENT : details.forLog());
    }

    /**
     * The consult's line (NFR-O1 of add-decision-arbiter; design D17 as amended at task 8.3): one
     * INFO line per consult the engine issued on the live path, as {@code key=value} pairs — the
     * task, the stage, the asking round, the verdict word, the author (the registry name of the
     * consult executor) and the request, the gnome's question as a bounded one-line excerpt. Both
     * texts leave through the log plane's exit: the domain holds the author as a string whose type
     * does not carry its inertness, so it is minted as the law's text it was read from and rendered
     * by {@link UntrustedText#forLog()}. INFO, uncoded: the reader reads it in a post-mortem
     * timeline, and the operator plane is the park that follows a consult that did not decide.
     */
    private void logConsulted(EngineEvent.ArbiterConsulted consulted) {
        var key = consulted.key();
        var consult = consulted.consult();
        log.info(
                "arbiter consulted: task={}, stage={}, round={}, verdict={}, author={}, request={}",
                key.taskId(),
                key.stage(),
                key.attempt(),
                verdict(consult.outcome()),
                UntrustedText.manifest(consult.author()).forLog(),
                consulted.question().excerpt(REQUEST_EXCERPT_CHARS));
    }

    /**
     * The line of a signalled transition taken (NFR-O1 of add-signal-transitions): one INFO line per
     * {@link EngineEvent.TransitionTaken}, naming the task, the rule (its stage and signal), who gave
     * the signal, the target stage and the number of the visit the transition opened. INFO, uncoded:
     * a transition is a state change read in a post-mortem timeline, and the logging rule keeps
     * codes on the operator plane. The stage and signal names are the law's words and leave through
     * the log exit.
     */
    private void logTaken(EngineEvent.TransitionTaken taken) {
        var rule = taken.reason().rule();
        log.info(
                "transition taken: task={}, stage={}, signal={}, source={}, target={}, visit={}",
                taken.taskId(),
                lawWord(rule.stage()),
                lawWord(rule.signal().name()),
                taken.reason().source().wire(),
                lawWord(taken.target()),
                taken.visit());
    }

    /**
     * The line of a signalled transition a limit or the no-progress exit refused (NFR-O1 of add-signal-transitions): one WARN
     * per {@link EngineEvent.TransitionRefused}, coded {@link
     * OperatorEvent#TRANSITION_REFUSED_BY_LIMIT}, naming the task, the rule, who gave the signal, the
     * limit and its resolved value ({@code no-progress} and three for the exit). WARN: the task stops
     * for a human, who should look. The findings of a refusal are an agent's texts, which the report the
     * task parks with names, so the line leaves them out.
     */
    private void logRefused(EngineEvent.TransitionRefused refused) {
        var choice = refused.refused();
        log.warn(
                OperatorEvent.TRANSITION_REFUSED_BY_LIMIT.head()
                        + "transition refused: task={}, stage={}, signal={}, source={}, limit={}, value={}",
                refused.taskId(),
                lawWord(choice.rule().stage()),
                lawWord(choice.rule().signal().name()),
                refused.source().wire(),
                limit(choice.limit()),
                choice.value());
    }

    /** The word a log line spells what refused a transition with, one per kind; an exhaustive switch. */
    static String limit(PositionChoice.Limit limit) {
        return switch (limit) {
            case RULE -> "rule";
            case TASK -> "task";
            case NO_PROGRESS -> "no-progress";
        };
    }

    /** A stage or signal name of the frozen law, which a manifest spelled, through the log exit. */
    private static String lawWord(String word) {
        return UntrustedText.manifest(word).forLog();
    }

    /** The verdict word of a recorded consult outcome, one per kind; an exhaustive switch. */
    static String verdict(RecordedConsult.Outcome outcome) {
        return switch (outcome) {
            case RecordedConsult.Decided ignored -> "decided";
            case RecordedConsult.CannotDecide ignored -> "cannot-decide";
            case RecordedConsult.CannotConsult ignored -> "cannot-consult";
        };
    }

    private static String keyForLog(@Nullable UntrustedText key) {
        return key == null ? ABSENT : key.forLog();
    }

    private static Object orDash(@Nullable Object value) {
        return value == null ? ABSENT : value;
    }
}
