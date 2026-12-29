package com.github.oinsio.gnomish.domain.pipeline;

import com.github.oinsio.gnomish.domain.engine.ExecutorRole;
import java.util.List;

/**
 * The eight built-in executor names (design D18 of migrate-verify-to-executor-contract, "The six
 * built-in names have one owner"; design D12 of extract-agent-round-runner; design D2 of
 * harden-verification-integrity, {@code diff-scope}): the six verdict built-ins, the {@code command}
 * stage built-in, and {@code claude}, the agent entry an {@code
 * agent-cli} block resolves to — compiled into the factory and registered by it, never declared by a
 * law. This is the one spelling of the set: the law's load validation refuses a declaration under
 * any of the eight, and the executor registry's refusal reads the same set as a safety net behind
 * that load error. A check names a verdict built-in or the {@code command} built-in by name, never
 * {@link #CLAUDE}: an agent reaches a check only through a {@code judge} check's executor block
 * ({@link #CHECK_NAMES}). Each built-in's own {@code NAME} constant refers to its constant here.
 *
 * <p>Implements FR1, FR13 of migrate-verify-to-executor-contract; FR14 of extract-agent-round-runner;
 * FR3 of harden-verification-integrity; FR5 of add-signal-transitions.
 */
public final class BuiltInExecutors {

    /** The built-in a {@code builtin} check maps to: the existence of declared paths. */
    public static final String FILES_EXIST = "files-exist";

    /** The built-in a {@code command} check maps to: a command line judged by its exit and findings. */
    public static final String SHELL = "shell";

    /** The built-in an {@code external} check without a {@code provider} maps to. */
    public static final String GITHUB_ACTIONS = "github-actions";

    /** The built-in reader of named verdicts on the attempt SHA; it needs {@code expected}. */
    public static final String SCM_STATUS = "scm-status";

    /** The built-in status-code probe a {@code provider: http} check maps to. */
    public static final String HTTP = "http";

    /**
     * The built-in judge of what the attempt changed against the task base, over the law's {@code
     * protected:} globs (design D2 of harden-verification-integrity); never pending.
     */
    public static final String DIFF_SCOPE = "diff-scope";

    /** The built-in a {@code command} stage runs: its declared command line. */
    public static final String COMMAND = "command";

    /**
     * The roles the {@link #COMMAND} built-in serves (design D12 of extract-agent-round-runner): its
     * one statement, read by the judge role rule, which refuses a {@code command} judge block unless
     * the list holds {@code verdict}, and by the built-in's own describe and round start, which map it
     * onto the contract's roles. {@code ExecutorRegistryEntrySpec} pins the real entry's describe to
     * this list.
     */
    public static final List<ExecutorRole> COMMAND_ROLES = List.of(ExecutorRole.TRANSFORM);

    /**
     * Whether the {@link #COMMAND} built-in can answer a round with a signal (design D24 of
     * add-signal-transitions): no, because a command round writes no answer. Its one statement, read by
     * the load rule {@link StageSignalExecutorRule}, which refuses a {@code command} stage that holds a
     * rule by the stage, and by the built-in's own describe, which maps it onto the contract's capability
     * {@code signals}. It is a flag and not a list beside {@link #COMMAND_ROLES}: signals are the one
     * capability a rule of the domain asks about, so a list would need a type of one constant. {@code
     * ExecutorRegistryEntrySpec} pins the real entry's describe to this statement.
     */
    public static final boolean COMMAND_GIVES_SIGNALS = false;

    /**
     * The agent entry an {@code agent-cli} executor block resolves to (design D12 of
     * extract-agent-round-runner): the Claude dialect's stage and check halves.
     */
    public static final String CLAUDE = "claude";

    /**
     * The describe version of every built-in (design D12 of extract-agent-round-runner, "The version
     * of a built-in"): one fact, "compiled into this factory". Each built-in's describe reads it, and
     * {@code DescribedExecutors} answers it for a built-in's rounds and checks, so a record reads
     * {@code claude@built-in}. Shown, never pinned: the build that ran is the {@code factoryVersion}
     * every ledger line carries. {@code BuiltInVersionOwnerSpec} keeps this the word's one spelling.
     */
    public static final String VERSION = "built-in";

    /** The eight names, in the order an operator reads them. */
    public static final List<String> NAMES =
            List.of(FILES_EXIST, SHELL, GITHUB_ACTIONS, SCM_STATUS, HTTP, DIFF_SCOPE, COMMAND, CLAUDE);

    /**
     * The built-in names a check may name by its {@code executor} or {@code provider}: every name but
     * {@link #CLAUDE}, which a check reaches only through a {@code judge} check's executor block
     * (design D12 of extract-agent-round-runner rejects a name-only reference).
     */
    public static final List<String> CHECK_NAMES =
            NAMES.stream().filter(name -> !name.equals(CLAUDE)).toList();

    private BuiltInExecutors() {}

    /**
     * Whether {@code name} is one of the eight built-in names.
     *
     * @param name an executor name; never null
     * @return {@code true} for a built-in's name
     */
    public static boolean isBuiltIn(String name) {
        return NAMES.contains(name);
    }
}
