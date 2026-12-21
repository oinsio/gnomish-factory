package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.branch.BranchQuarantineException;
import com.github.oinsio.gnomish.app.port.console.ConsoleIO;
import com.github.oinsio.gnomish.app.port.git.GitVersionRefusedException;
import com.github.oinsio.gnomish.app.port.git.UnsupportedStateFileVersionException;
import com.github.oinsio.gnomish.app.port.run.ProviderHold;
import com.github.oinsio.gnomish.app.port.run.ProviderHoldLine;
import com.github.oinsio.gnomish.app.port.run.ProviderHoldRefusal;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import java.io.IOException;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * The short-line-instead-of-stack-trace reporting {@code ManualRunRunner#run} (module {@code
 * :bootstrap}, not linkable from here — this module sits below it in the layer stack) wraps its
 * drive call in (UX3): each known exception family prints a calm, single line through the
 * error console — the console owner bound to {@code stderr} by the composition root — (or
 * nothing, when the callee already printed one) before rethrowing unchanged, so {@link
 * RunExitCodeMapper} still maps the exit code. Split out of that runner purely to keep it within
 * the project's file-size target (`.claude/rules/process-invariants.md`).
 *
 * <p>An instance built once by the composition root, holding the error console and the {@link
 * ProviderHoldLine} over the operator's zone: a provider hold's line names its reset time in the
 * operator's zone and in UTC (UX4 of add-subscription-limit-gate), and the zone is read once at the
 * root rather than by the reporter.
 *
 * <p>Implements FR1, FR2, FR4, FR9, FR12, NFR-O1, UX3 of add-manual-run; FR5 of
 * harden-untrusted-text-sinks; NFR-O1, FR16 of fix-operator-blockers; FR7 of add-project-registry;
 * FR4, NFR-O1 of make-run-headless; FR9 of supervise-daemon-loops-and-embed-dashboard; FR5, FR14 of
 * add-sandbox-base-image; FR6 of add-doctor-command; FR18 of define-executor-contract; FR23 of
 * harden-verification-integrity; FR14, UX4 of add-subscription-limit-gate; FR19, UX5 of
 * model-task-run-aggregate.
 */
final class RunExceptionReporting {

    /**
     * The renderer {@link #reports} classifies with: whether a failure gets a line does not depend on
     * the zone its reset time is rendered in, and Spring Boot's reporter has no operator zone in scope.
     */
    private static final ProviderHoldLine CLASSIFYING = new ProviderHoldLine(ZoneOffset.UTC);

    /** The accounts {@link #reports} classifies with: the account named changes no classification. */
    private static final ProviderAccounts CLASSIFYING_ACCOUNTS = ProviderAccounts.gradedAtLoad(Map.of());

    /**
     * Families whose own message is the operator's line — beside the operator precondition
     * refusals, which {@link OperatorPreconditionRefusals} names (design D22 of
     * add-sandbox-base-image) and which print their own message too.
     */
    private static final List<Class<? extends Throwable>> PRINTS_OWN_MESSAGE = List.of(
            UsageException.class,
            PipelineLoadFailedException.class,
            InternalErrorException.class,
            DefaultBranchUnboundException.class,
            GitVersionRefusedException.class, // UX2 of own-git-transfer-argv: a precondition, not a crash
            UnsupportedStateFileVersionException.class, // FR4: clean refusal, no WARN/stack trace
            ConfigurationViolationsException.class, // FR7 of add-project-registry: the loader's report
            UsageTotalsMismatchException.class, // FR18 of define-executor-contract: both figures, no report
            BranchQuarantineException.class); // FR23 of harden-verification-integrity: the diagnosis is the line

    /** Families whose outcome the callee already put on the console. */
    private static final List<Class<? extends Throwable>> ALREADY_REPORTED = List.of(
            TaskNotFoundException.class, // UX3, D15: calm message already on the console
            BranchShapeRefusedException.class, // FR16: diagnosis already on the console
            TakeExitCodeException.class, // D16 of add-tracker-port: exit-code carriers, outcome
            ServeExitCodeException.class, // already reported by the command itself
            RunParkedException.class, // FR1, FR2 of make-run-headless: the stop render is on stdout
            DecisionRequiredException.class, // FR4 of make-run-headless: the question is restated on stdout
            DashboardDisabledException.class, // FR9 of supervise-daemon-loops-and-embed-dashboard: loop's ERROR
            DoctorFailedException.class, // FR6 of add-doctor-command: the report is on stdout
            AdmissionStoppedException.class, // FR22 of harden-verification-integrity: the line is on stdout
            ExecutorVerifyFailedException.class, // FR12, UX2 of define-executor-contract: one line per case on stdout
            BoxesLeftException.class); // FR19, UX5 of model-task-run-aggregate: the report names what was left

    private final ConsoleIO errorConsole;
    private final ProviderHoldLine holdLine;
    private final ProviderAccounts accounts;

    /**
     * @param errorConsole the console owner bound to {@code stderr}; never null. Every line here
     *     goes out on its human path: an exception message can carry subprocess output or a
     *     tracker string, so the operator sees any escape sequence as text (FR5, FR6 of
     *     harden-untrusted-text-sinks)
     * @param holdLine the renderer of a provider hold over the operator's zone; never null
     * @param accounts the factory's accounts, which a hold's line names the account from (UX4 of
     *     add-subscription-limit-gate); never null
     */
    RunExceptionReporting(ConsoleIO errorConsole, ProviderHoldLine holdLine, ProviderAccounts accounts) {
        this.errorConsole = errorConsole;
        this.holdLine = holdLine;
        this.accounts = accounts;
    }

    /** A block that may throw the same checked/unchecked exceptions {@link #run} classifies. */
    @FunctionalInterface
    interface ThrowingAction {
        void run() throws IOException, InterruptedException;
    }

    /**
     * Runs {@code action}, reporting and rethrowing any exception per UX3's classification.
     *
     * @param action the drive call to wrap; never null
     * @param log the logger the generic-fallback branch warns to; never null
     * @throws IOException propagated unchanged from {@code action}
     * @throws InterruptedException propagated unchanged from {@code action} — a {@code gnomish
     *     serve} feed loop interrupted mid-run (FR2 of add-factory-serve); not otherwise
     *     classified, since interruption is a lifecycle signal, not a reportable failure
     */
    void run(ThrowingAction action, Logger log) throws IOException, InterruptedException {
        try {
            action.run();
        } catch (RuntimeException | IOException ex) {
            // NFR-O1 of make-run-headless: the resume command reaches the log as well as stdout, so a
            // reader of either finds it — for a fresh stop and for a resume refused without a decision.
            if (ex instanceof RunParkedException parked) {
                log.info("{}", parked.stopRecord());
            } else if (ex instanceof DecisionRequiredException required) {
                log.info("{}", required.stopRecord());
            }
            String line = calmLine(ex, holdLine, accounts);
            if (heldBy(ex) != null) {
                // FR14 of add-subscription-limit-gate: a hold usually ends by itself, so the operator
                // should look, not act; the line names the account, the executor, the reason and the
                // reset time.
                log.warn(OperatorEvent.RUN_PROVIDER_HELD.head() + "{}", line);
            }
            if (OperatorPreconditionRefusals.kindOf(ex).isPresent()) {
                // throwable-not-subject: the refusal is a precondition, not a defect; its message is
                // the operator's line and the fix, and a stack would only name the check that met it.
                log.error(OperatorEvent.COMMAND_OPERATOR_PRECONDITION_REFUSED.head() + "{}", line);
            }
            if (line == null) {
                log.warn(
                        OperatorEvent.RUN_UNHANDLED_EXCEPTION.head()
                                + "gnomish run terminated with an unhandled exception",
                        ex);
                errorConsole.print("gnomish run failed: " + ex.getMessage() + ConsoleIO.LINE_END);
            } else if (!line.isEmpty()) {
                errorConsole.print(line + ConsoleIO.LINE_END);
            }
            throw ex;
        }
    }

    /**
     * The one classification of a failure that ends a command: the single line the operator gets
     * for it, the empty string when the callee already reported it, or {@code null} for an
     * unclassified fault, which takes the generic WARN-backed fallback. {@link
     * ReportedFailureExceptionReporter} reads the same answer, so a failure reported here is never
     * reported a second time by Spring Boot's own "Application run failed" record (NFR-O1,
     * FR16 of fix-operator-blockers).
     *
     * @param failure what the command ended on; never null
     * @param holdLine the renderer a provider hold's line is written by (FR14, UX4 of
     *     add-subscription-limit-gate); never null
     * @param accounts the accounts the hold's line names its executor's account from; never null
     */
    static @Nullable String calmLine(Throwable failure, ProviderHoldLine holdLine, ProviderAccounts accounts) {
        ProviderHold held = heldBy(failure);
        if (held != null) {
            return holdLine.runLine(held, accounts.keyOf(held.executor()).account());
        }
        if (OperatorPreconditionRefusals.kindOf(failure).isPresent() || isAny(failure, PRINTS_OWN_MESSAGE)) {
            return String.valueOf(failure.getMessage());
        }
        if (isAny(failure, ALREADY_REPORTED)) {
            return "";
        }
        return null;
    }

    /**
     * Whether {@link #calmLine} gives {@code failure} a line or reports it as already reported, which
     * {@link ReportedFailureExceptionReporter} reads.
     */
    static boolean reports(Throwable failure) {
        return calmLine(failure, CLASSIFYING, CLASSIFYING_ACCOUNTS) != null;
    }

    /**
     * The provider hold {@code failure} carries, or {@code null}: a classifier arm, the run-ending
     * refusal named by its concrete type only here and in {@link RunExitCodeMapper}.
     */
    private static @Nullable ProviderHold heldBy(Throwable failure) {
        return switch (failure) {
            case ProviderHoldRefusal refused -> refused.hold();
            default -> null;
        };
    }

    private static boolean isAny(Throwable failure, List<Class<? extends Throwable>> families) {
        return families.stream().anyMatch(family -> family.isInstance(failure));
    }
}
