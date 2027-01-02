package com.github.oinsio.gnomish.app.describe;

import com.github.oinsio.gnomish.domain.pipeline.ConfigError;
import com.github.oinsio.gnomish.domain.pipeline.ExecutorDeclaration;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.domain.pipeline.PipelineStages;
import com.github.oinsio.gnomish.domain.pipeline.Signal;
import com.github.oinsio.gnomish.domain.pipeline.SignalSource;
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition;
import com.github.oinsio.gnomish.domain.pipeline.StageSignals;
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck;
import com.github.oinsio.gnomish.executorcontract.Capability;
import com.github.oinsio.gnomish.executorcontract.Describe;
import com.github.oinsio.gnomish.executorcontract.Role;
import com.github.oinsio.gnomish.sandbox.ProgramCredentialGrant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Whether the describe answers agree with the law (design D5 of define-executor-contract, phase b):
 * each executor speaks the factory's protocol version, its declaration's settings satisfy the
 * schema its describe declares, as each stage sends them ({@link SettingsAgreement}), its credentials and egress hosts agree
 * with its describe ({@link GrantAgreement}), and it serves the role each use site
 * needs — a stage needs {@code transform}, a verify check {@code verdict} (FR1 of
 * migrate-verify-to-executor-contract); the law has no role field, the use site implies it. A
 * stage that holds a transition rule whose {@code by} lists {@code stage} also needs its program to
 * declare the capability {@code signals} (design D24 of add-signal-transitions); the {@code command}
 * built-in is judged for that at load, by {@code StageSignalExecutorRule}. A
 * describe that lists only {@code effect} is refused with that role named as reserved (NG4). A verify
 * check's own settings are held to its executor's schema too ({@link SettingsAgreement#checkErrors}).
 * A {@code judge} check's and a {@code decisions:} section's {@code program} block are use sites too,
 * judged by {@link BlockUseAgreement}: the executor each names must serve {@code verdict} or {@code
 * decision}, and the block's settings are held to that executor's schema as a stage's are (design
 * D12 of extract-agent-round-runner — the role rule over the one executor block; FR1 of
 * add-decision-arbiter).
 * Only a described executor is judged: a check naming a built-in has no answer here — the {@code
 * http}, {@code github-actions} and {@code diff-scope} built-ins grade their check settings at load
 * ({@code ExternalCheckSeamValidator}). Each disagreement is a
 * located {@link ConfigError}, as a law error found at load is. Pure.
 *
 * <p>Implements FR1, FR4, FR9, FR13, NFR-S1, UX1, NG4 of define-executor-contract; FR1 of
 * migrate-verify-to-executor-contract; FR13, UX1 of extract-agent-round-runner; FR1 of
 * add-decision-arbiter; FR5, FR17 of add-signal-transitions.
 */
final class DescribeAgreement {

    private static final String CONFIG = "config.yaml";

    private DescribeAgreement() {}

    /**
     * The disagreements between {@code definition} and the answers.
     *
     * @param definition the law; never null
     * @param answers the describe answer per described executor name; a declaration with no answer
     *     (its program could not answer) is judged no further; never null
     * @param grant the run's program credential grant, which judges each granted name; never null
     * @return every located disagreement, declarations first, then stages in pipeline order;
     *     immutable, possibly empty
     */
    static List<ConfigError> errors(
            PipelineDefinition definition, Map<String, Describe> answers, ProgramCredentialGrant grant) {
        List<ConfigError> errors = new ArrayList<>();
        for (ExecutorDeclaration declaration : definition.executors()) {
            String name = declaration.name();
            Describe describe = answers.get(name);
            if (describe == null) {
                continue;
            }
            if (describe.protocolVersion() != Describe.SPOKEN_PROTOCOL_VERSION) {
                // An answer in another protocol is read no further: its settings schema is that
                // protocol's, not one this factory can hold the law's settings to.
                errors.add(new ConfigError(
                        CONFIG,
                        "executors." + name,
                        "executor '%s' speaks executor protocol version %d; this factory speaks version %d"
                                .formatted(name, describe.protocolVersion(), Describe.SPOKEN_PROTOCOL_VERSION)));
            } else {
                errors.addAll(SettingsAgreement.errors(definition, declaration, describe));
                errors.addAll(GrantAgreement.errors(declaration, describe, grant));
            }
        }
        for (StageDefinition stage : PipelineStages.all(definition)) {
            stageErrors(stage, answers, errors);
            checkErrors(stage, answers, errors);
            errors.addAll(BlockUseAgreement.errors(definition, stage, answers));
        }
        return List.copyOf(errors);
    }

    /**
     * The stage use site: a stage naming a described executor needs it to serve {@code transform}, and
     * to give signals when a rule of the stage lets the stage give one.
     */
    private static void stageErrors(StageDefinition stage, Map<String, Describe> answers, List<ConfigError> errors) {
        String name = stage.executor().name();
        if (name == null) {
            return;
        }
        Describe describe = answers.get(name);
        if (describe == null) {
            return;
        }
        if (!describe.roles().contains(Role.TRANSFORM)) {
            errors.add(new ConfigError(
                    "stages/%s/stage.yaml".formatted(stage.name()),
                    "executor.name",
                    unserved(name, "stage '%s'".formatted(stage.name()), Role.TRANSFORM, describe)));
        }
        if (!describe.capabilities().contains(Capability.SIGNALS)) {
            signalErrors(stage, name, describe, errors);
        }
    }

    /** One error per rule that lets {@code stage} give its signal, for an executor that can give none. */
    private static void signalErrors(StageDefinition stage, String name, Describe describe, List<ConfigError> errors) {
        String capabilities = listed(describe.capabilities().stream().map(Capability::wire), "no capability");
        for (Signal signal : StageSignals.of(stage, SignalSource.STAGE)) {
            errors.add(new ConfigError(
                    "stages/%s/stage.yaml".formatted(stage.name()),
                    "on.%s.by".formatted(signal.name()),
                    ("executor '%s' does not declare the capability '%s', which rule '%s' of stage '%s' needs"
                                    + " because its 'by' lists 'stage'; its describe lists %s; use an executor that"
                                    + " gives signals, or remove 'stage' from 'by'")
                            .formatted(name, Capability.SIGNALS.wire(), signal.name(), stage.name(), capabilities)));
        }
    }

    /**
     * The check use site: each executor check of {@code stage} whose executor was described must serve
     * {@code verdict}, the error located at the field that names the executor; and, when the answer is
     * in the protocol this factory speaks, the check's settings must satisfy the executor's schema
     * (FR1 of migrate-verify-to-executor-contract).
     */
    private static void checkErrors(StageDefinition stage, Map<String, Describe> answers, List<ConfigError> errors) {
        List<VerifyCheck> checks = stage.verify();
        for (int index = 0; index < checks.size(); index++) {
            if (checks.get(index) instanceof VerifyCheck.Executor check) {
                Describe describe = answers.get(check.executorName());
                if (describe != null && !describe.roles().contains(Role.VERDICT)) {
                    String field = check.token() == VerifyCheck.Token.EXTERNAL ? "provider" : "executor";
                    errors.add(new ConfigError(
                            "stages/%s/stage.yaml".formatted(stage.name()),
                            "verify[%d].%s".formatted(index, field),
                            unserved(
                                    check.executorName(),
                                    "check '%s' of stage '%s'".formatted(check.checkId(), stage.name()),
                                    Role.VERDICT,
                                    describe)));
                }
                if (describe != null && describe.protocolVersion() == Describe.SPOKEN_PROTOCOL_VERSION) {
                    errors.addAll(SettingsAgreement.checkErrors(stage, index, check, describe));
                }
            }
        }
    }

    /**
     * Why {@code describe} does not serve the role {@code useSite} needs. A describe that lists only
     * {@code effect} names that role as reserved: the vocabulary exists, but this version executes
     * no {@code effect} run (NG4), so the operator learns the executor is not misdeclared but early.
     */
    static String unserved(String name, String useSite, Role needed, Describe describe) {
        if (Set.copyOf(describe.roles()).equals(Set.of(Role.EFFECT))) {
            return "executor '%s' lists only role '%s', which is reserved and not executed in this version; %s needs role '%s'"
                    .formatted(name, Role.EFFECT.wire(), useSite, needed.wire());
        }
        return "executor '%s' does not serve role '%s', which %s needs; its describe lists %s"
                .formatted(
                        name,
                        needed.wire(),
                        useSite,
                        listed(describe.roles().stream().map(Role::wire), "no role"));
    }

    /** The words a describe lists, or {@code none} when it lists none. */
    private static String listed(Stream<String> words, String none) {
        String joined = words.collect(Collectors.joining(", "));
        return joined.isEmpty() ? none : joined;
    }
}
