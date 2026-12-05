package com.github.oinsio.gnomish.adapter.check;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.oinsio.gnomish.adapter.pipeline.CheckSettingsValidator;
import com.github.oinsio.gnomish.domain.pipeline.ConfigError;
import com.github.oinsio.gnomish.executorcontract.SettingsJudgement;
import com.github.oinsio.gnomish.executorcontract.SettingsSchema;
import com.github.oinsio.gnomish.executorcontract.SettingsViolation;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;

/**
 * The settings of the {@code diff-scope} built-in (design D2 as amended 2026-12-04, item 4, of
 * harden-verification-integrity): one optional key, {@code max-changed-lines}, a positive integer
 * capping the lines the attempt adds and removes; absent means no cap. The describe's settings
 * schema states that shape, and the same schema grades a check's settings at load ({@link
 * #validate}, the built-in's {@link CheckSettingsValidator}, which the composition root keys under
 * the built-in's name for the loader's check seam), so a cap of zero or below, or any other key, is
 * a located load error before a run; the run reads the cap from settings the schema accepted ({@link
 * #cap}).
 *
 * <p>Implements FR3 of harden-verification-integrity.
 */
public final class DiffScopeSettings implements CheckSettingsValidator {

    /** The settings key holding the cap on the changed lines. */
    static final String MAX_CHANGED_LINES = "max-changed-lines";

    private static final int EXPLANATION_CAP_CHARS = 200;

    /**
     * The settings schema the describe declares: a closed object whose one optional member is a
     * positive integer.
     *
     * @return a fresh schema tree, so no holder shares another's; never null
     */
    static ObjectNode schema() {
        ObjectNode schema = JsonNodeFactory.instance.objectNode().put("type", "object");
        schema.put("additionalProperties", false);
        schema.putObject("properties")
                .putObject(MAX_CHANGED_LINES)
                .put("type", "integer")
                .put("minimum", 1);
        return schema;
    }

    /**
     * The located errors of one check's settings against the schema.
     *
     * @param file the stage manifest the check was declared in
     * @param where the check's settings field, e.g. {@code verify[0].settings}
     * @param settings the raw settings as parsed
     * @return every located violation, each naming the schema rule; empty when the settings are accepted
     */
    @Override
    public List<ConfigError> validate(String file, String where, Map<String, Object> settings) {
        if (!(SettingsSchema.judge(schema(), settings) instanceof SettingsJudgement.Rejected rejected)) {
            return List.of();
        }
        List<ConfigError> errors = new ArrayList<>();
        for (SettingsViolation violation : rejected.violations()) {
            // Every rule of the schema is a member's, so each violation names the offending key.
            errors.add(new ConfigError(
                    file,
                    where + "." + violation.path(),
                    "executor '%s' settings break its schema's rule '%s': %s"
                            .formatted(
                                    DiffScopeExecutor.NAME,
                                    violation.rule(),
                                    violation.explanation().excerpt(EXPLANATION_CAP_CHARS))));
        }
        return List.copyOf(errors);
    }

    /**
     * The cap the settings declare, read from settings the schema accepted.
     *
     * @param settings the request's settings as plain values; never null
     * @return the cap, or empty when the settings declare none
     */
    static OptionalLong cap(Map<String, ?> settings) {
        return settings.get(MAX_CHANGED_LINES) instanceof Number cap
                ? OptionalLong.of(cap.longValue())
                : OptionalLong.empty();
    }

    /**
     * Whether the run can judge with {@code settings}: the schema accepts them.
     *
     * @param settings the request's settings as plain values; never null
     * @return {@code true} when the schema accepts them
     */
    static boolean accepted(Map<String, ?> settings) {
        return SettingsSchema.judge(schema(), settings) instanceof SettingsJudgement.Accepted;
    }
}
