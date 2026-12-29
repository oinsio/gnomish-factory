package com.github.oinsio.gnomish.executorcontract;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The inputs of a request that differ by role: instructions for {@link Role#TRANSFORM}, criteria
 * for {@link Role#VERDICT}, a question and at least two options for {@link Role#DECISION};
 * {@link Role#EFFECT} takes none in this version. Which inputs a role requires is the role's to say ({@link
 * Role#accepts}). Wire shape: {@code {"instructions"?, "criteria"?, "question"?, "options"?,
 * "protectedChanges"?, "signals"?}}.
 *
 * <p>{@code protectedChanges} is the optional input of a {@code verdict} request (design D3 of
 * harden-verification-integrity): the protected paths the attempt changed, each with the glob that
 * protects it and its change kind. It is additive: an empty list is not written, and an absent one
 * reads as empty, so an executor built before it reads the request unchanged. The factory never sends
 * an empty list for one it could not compute; such a request is not sent at all.
 *
 * <p>{@code signals} is the optional input of a {@code transform} request (design D23 of
 * add-signal-transitions): the names the law lets the stage give as a {@code signal} answer, in the
 * law's order. It is additive the same way. It tells the executor what it may answer and judges
 * nothing: the engine holds the answer against the law. In a request of another role it means nothing
 * and is not refused, as {@code protectedChanges} is not in a {@code transform}.
 *
 * <p>Implements FR1, FR11 of define-executor-contract; FR4, NFR-O1 of harden-verification-integrity;
 * FR5, NFR-S1 of add-signal-transitions.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record RoleInputs(
        @Nullable String instructions,
        @Nullable String criteria,
        @Nullable String question,

        @JsonInclude(JsonInclude.Include.NON_EMPTY) @JsonSetter(nulls = Nulls.AS_EMPTY)
        List<String> options,

        @JsonInclude(JsonInclude.Include.NON_EMPTY) @JsonSetter(nulls = Nulls.AS_EMPTY)
        List<ProtectedChange> protectedChanges,

        @JsonInclude(JsonInclude.Include.NON_EMPTY) @JsonSetter(nulls = Nulls.AS_EMPTY)
        List<String> signals) {

    /** Refuses a blank input, a blank option or a blank signal name. */
    public RoleInputs {
        WireChecks.nonBlankOrAbsent(instructions, "roleInputs.instructions");
        WireChecks.nonBlankOrAbsent(criteria, "roleInputs.criteria");
        WireChecks.nonBlankOrAbsent(question, "roleInputs.question");
        options = List.copyOf(options);
        WireChecks.nonBlankEach(options, "roleInputs.options[]");
        protectedChanges = List.copyOf(protectedChanges);
        signals = List.copyOf(signals);
        WireChecks.nonBlankEach(signals, "roleInputs.signals[]");
    }

    // @DoNotMutate, JVMTI redefinition limit (testing.md): PIT's "replaced return value with null"
    // mutant of this factory ends its minion with "class redefinition failed: attempted to change the
    // class ... Record ... attribute" (RUN_ERROR, hcoles/pitest#1285), so no test can observe it. The
    // factory holds no decision, and every spec that builds a request through it covers it.
    /**
     * The inputs of a {@code transform} run.
     *
     * @param instructions what to do; never blank
     * @param signals the names the stage may give as a {@code signal} answer; empty for a stage that
     *     may give none
     */
    @DoNotMutate
    public static RoleInputs transform(String instructions, List<String> signals) {
        return new RoleInputs(instructions, null, null, List.of(), List.of(), signals);
    }

    // @DoNotMutate, JVMTI redefinition limit (testing.md): PIT's "replaced return value with null"
    // mutant of this factory ends its minion with "class redefinition failed: attempted to change the
    // class ... Record ... attribute" (RUN_ERROR, hcoles/pitest#1285), so no test can observe it. The
    // factory holds no decision, and every spec that builds a request through it covers it.
    /** The inputs of a {@code verdict} run that names no protected change. */
    @DoNotMutate
    public static RoleInputs verdict(String criteria) {
        return new RoleInputs(null, criteria, null, List.of(), List.of(), List.of());
    }

    // @DoNotMutate, JVMTI redefinition limit (testing.md): PIT's "replaced return value with null"
    // mutant of this factory ends its minion with "class redefinition failed: attempted to change the
    // class ... Record ... attribute" (RUN_ERROR, hcoles/pitest#1285), so no test can observe it. The
    // factory holds no decision, and every spec that builds a request through it covers it.
    /**
     * The inputs of a {@code verdict} run with the protected paths the attempt changed (design D3 of
     * harden-verification-integrity).
     */
    @DoNotMutate
    public static RoleInputs verdict(String criteria, List<ProtectedChange> protectedChanges) {
        return new RoleInputs(null, criteria, null, List.of(), protectedChanges, List.of());
    }

    // @DoNotMutate, JVMTI redefinition limit (testing.md): PIT's "replaced return value with null"
    // mutant of this factory ends its minion with "class redefinition failed: attempted to change the
    // class ... Record ... attribute" (RUN_ERROR, hcoles/pitest#1285), so no test can observe it. The
    // factory holds no decision, and every spec that builds a request through it covers it.
    /** The inputs of a {@code decision} run. */
    @DoNotMutate
    public static RoleInputs decision(String question, List<String> options) {
        return new RoleInputs(null, null, question, options, List.of(), List.of());
    }

    /** No inputs: the {@code effect} role's. */
    public static RoleInputs none() {
        return new RoleInputs(null, null, null, List.of(), List.of(), List.of());
    }
}
