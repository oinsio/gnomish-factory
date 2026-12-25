package com.github.oinsio.gnomish.app;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.ApplicationArguments;

/**
 * The entrypoint's top-level dispatch: {@code gnomish run} | {@code status} | {@code usage} |
 * {@code admit} | {@code take} | {@code serve} | {@code board} | {@code dashboard} | {@code project} | {@code doctor}
 * | {@code executor} | {@code boxes} (FR13, FR14 of add-git-workflow; FR9 of add-tracker-port; FR2 of add-factory-serve; FR1 of
 * add-board-command; FR1 of add-dashboard-page; FR7 of add-doctor-command). The subcommand is the
 * first raw source argument that is not a Spring Boot option (does not start with {@code --}) —
 * {@link ApplicationArguments} has no built-in concept of a leading positional subcommand, so this
 * reads {@link ApplicationArguments#getSourceArgs()} directly.
 *
 * <p>Absent entirely, {@link #RUN} is implicit: this preserves the flag-only invocation ({@code
 * gnomish --dir=... --task=...}) that predates subcommand dispatch, so existing scripts and specs
 * built against zero-or-flags-only invocations keep working unchanged. An explicit {@code run}
 * token is equivalent. Any other first positional token is a usage error, mapped by {@link
 * RunExitCodeMapper} to exit code 2 like every other {@link UsageException}.
 *
 * <p>Implements FR13, FR14 of add-git-workflow; FR9 of add-tracker-port; FR2, FR4 of
 * add-project-registry; FR7 of add-doctor-command; FR12 of define-executor-contract; FR22, UX6 of
 * harden-verification-integrity; FR18, FR19 of model-task-run-aggregate.
 */
enum Subcommand {
    /** {@code gnomish run ...} or no subcommand at all — the pre-existing manual-run flow. */
    RUN,
    /** {@code gnomish status --dir <dir> [<task>] [--json]} — read-only task inspection. */
    STATUS,
    /** {@code gnomish usage --dir <dir> <task> [--json | --markdown]} — read-only per-round usage report. */
    USAGE,
    /**
     * {@code gnomish admit --dir <dir> <task>} — the operator's admission of commits pushed onto a
     * parked task's branch (FR22 of harden-verification-integrity).
     */
    ADMIT,
    /** {@code gnomish take [<ref>]} — single-task tracker mode, its own flag set entirely. */
    TAKE,
    /** {@code gnomish serve [--dir] [--slots] [--drain]} — the continuous scheduler daemon. */
    SERVE,
    /** {@code gnomish board [--dir] [--json] [--limit]} — read-only tracker board. */
    BOARD,
    /** {@code gnomish dashboard [--dir] [--out] [--watch]} — renders the HTML dashboard page. */
    DASHBOARD,
    /** {@code gnomish project add|list|show} — the project registry (FR2, FR4 of add-project-registry). */
    PROJECT,
    /**
     * {@code gnomish doctor [--dir] [--online] [--json]} — every readiness check in one run,
     * dispatched before the git floor refusal (FR1, FR7, design D2 of add-doctor-command).
     */
    DOCTOR,
    /**
     * {@code gnomish executor verify <program> [--pending-settings=<json>] [--hold-settings=<json>]} —
     * the conformance kit against a candidate program (FR12, UX2 of define-executor-contract; FR3 of
     * add-subscription-limit-gate).
     */
    EXECUTOR,
    /**
     * {@code gnomish boxes [rm] [--task] [--project] [--all] [--older-than] [--include-running]
     * [--dry-run] [--json]} — the boxes the factory left on the Docker host, and their removal; it
     * works in no project (FR18, FR19 of model-task-run-aggregate).
     */
    BOXES;

    private static final String RUN_TOKEN = "run";
    private static final String STATUS_TOKEN = "status";
    private static final String USAGE_TOKEN = "usage";
    private static final String ADMIT_TOKEN = "admit";
    private static final String TAKE_TOKEN = "take";
    private static final String SERVE_TOKEN = "serve";
    private static final String BOARD_TOKEN = "board";
    private static final String DASHBOARD_TOKEN = "dashboard";
    private static final String PROJECT_TOKEN = "project";
    private static final String DOCTOR_TOKEN = "doctor";
    private static final String EXECUTOR_TOKEN = "executor";
    private static final String BOXES_TOKEN = "boxes";

    /**
     * @param args the raw application arguments, as Spring Boot parsed them
     * @return the requested subcommand, or {@link #RUN} when no positional token is present
     * @throws UsageException if the first positional token is present but names none of {@code
     *     run}, {@code status}, {@code usage}, {@code admit}, {@code take}, {@code serve}, {@code board}, {@code
     *     dashboard}, {@code project}, {@code doctor}, {@code executor}, {@code boxes}
     */
    static Subcommand parse(ApplicationArguments args) {
        String token = firstPositionalToken(args);
        if (token == null) {
            return RUN;
        }
        return switch (token) {
            case RUN_TOKEN -> RUN;
            case STATUS_TOKEN -> STATUS;
            case USAGE_TOKEN -> USAGE;
            case ADMIT_TOKEN -> ADMIT;
            case TAKE_TOKEN -> TAKE;
            case SERVE_TOKEN -> SERVE;
            case BOARD_TOKEN -> BOARD;
            case DASHBOARD_TOKEN -> DASHBOARD;
            case PROJECT_TOKEN -> PROJECT;
            case DOCTOR_TOKEN -> DOCTOR;
            case EXECUTOR_TOKEN -> EXECUTOR;
            case BOXES_TOKEN -> BOXES;
            default ->
                throw new UsageException("'" + token + "' is not a gnomish subcommand: accepted forms are"
                        + " 'gnomish run', 'gnomish status', 'gnomish usage', 'gnomish admit', 'gnomish take',"
                        + " 'gnomish serve',"
                        + " 'gnomish board', 'gnomish dashboard', 'gnomish project', 'gnomish doctor',"
                        + " 'gnomish executor', or 'gnomish boxes'");
        };
    }

    /**
     * Whether the invocation names {@code doctor}, without refusing an unknown token: the
     * configuration loader chooses its collect mode by this before it reads anything else, and
     * {@code ManualRunRunner} dispatches {@code doctor} by it before the git floor refusal (design
     * D2 of add-doctor-command). It reads the same token {@link #parse} maps to {@link #DOCTOR},
     * so the two cannot disagree about one command line.
     *
     * <p>Implements FR7 of add-doctor-command.
     */
    static boolean namesDoctor(ApplicationArguments args) {
        return DOCTOR_TOKEN.equals(firstPositionalToken(args));
    }

    private static @Nullable String firstPositionalToken(ApplicationArguments args) {
        for (String raw : args.getSourceArgs()) {
            if (!raw.startsWith("--")) {
                return raw;
            }
        }
        return null;
    }
}
