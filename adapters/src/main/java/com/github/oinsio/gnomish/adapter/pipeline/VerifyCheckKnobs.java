package com.github.oinsio.gnomish.adapter.pipeline;

import com.github.oinsio.gnomish.domain.pipeline.ConfigError;
import com.github.oinsio.gnomish.domain.pipeline.Severity;
import com.github.oinsio.gnomish.domain.pipeline.Threshold;
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Parses a verify check's raw enum knobs — {@code timeout-class}, {@code threshold} and {@code
 * severity} — into their domain constants. Each absent value takes its documented default, and
 * an unrecognized one is a located {@link ConfigError} appended to the caller's list, returning
 * the same safe default ({@link DurationConfig#parse}'s convention) since the accumulated error
 * discards the whole definition anyway.
 *
 * <p>Implements FR9 of add-external-check-github-actions; FR7, NFR-R3 of
 * migrate-verify-to-executor-contract; FR6 of harden-verification-integrity.
 */
final class VerifyCheckKnobs {

    private VerifyCheckKnobs() {}

    /**
     * Parses the raw {@code timeout-class} string (FR9): {@code null} (absent)
     * defaults to {@link VerifyCheck.TimeoutClass#QUALITY} — unchanged behavior
     * for checks that declare nothing (D7); {@code "quality"}/{@code
     * "infrastructure"} map to their enum constants; any other value is a
     * located {@link ConfigError}, mirroring {@link DurationConfig#parse}'s
     * convention of still returning a safe fallback ({@code QUALITY}) since the
     * accumulated error means {@link PipelineMapper} discards the whole
     * definition anyway.
     */
    static VerifyCheck.TimeoutClass timeoutClass(
            String manifest, int index, @Nullable String raw, List<ConfigError> errors) {
        if (raw == null || raw.equals("quality")) {
            return VerifyCheck.TimeoutClass.QUALITY;
        }
        if (raw.equals("infrastructure")) {
            return VerifyCheck.TimeoutClass.INFRASTRUCTURE;
        }
        errors.add(new ConfigError(
                manifest,
                "verify[%d].timeout-class".formatted(index),
                "unknown timeout class '%s'; use 'quality' or 'infrastructure'".formatted(raw)));
        return VerifyCheck.TimeoutClass.QUALITY;
    }

    /**
     * Parses the raw {@code threshold} string (FR7 of migrate-verify-to-executor-contract) through
     * the vocabulary's one reader, {@link Threshold#fromWire}: absent is {@link Threshold#DEFAULT};
     * a token naming no threshold is a located {@link ConfigError} with the same safe fallback, as
     * {@link #timeoutClass} does.
     */
    static Threshold threshold(String manifest, int index, @Nullable String raw, List<ConfigError> errors) {
        if (raw == null) {
            return Threshold.DEFAULT;
        }
        return Threshold.fromWire(raw).orElseGet(() -> {
            errors.add(new ConfigError(
                    manifest,
                    "verify[%d].threshold".formatted(index),
                    "unknown threshold '%s'; use 'error', 'warning' or 'note'".formatted(raw)));
            return Threshold.DEFAULT;
        });
    }

    /**
     * Parses the raw {@code severity} string (FR6 of harden-verification-integrity) through the
     * vocabulary's one reader, {@link Severity#fromWire}: absent is {@link Severity#DEFAULT}; a
     * token naming no severity is a located {@link ConfigError} with the same safe fallback.
     */
    static Severity severity(String manifest, int index, @Nullable String raw, List<ConfigError> errors) {
        if (raw == null) {
            return Severity.DEFAULT;
        }
        return Severity.fromWire(raw).orElseGet(() -> {
            errors.add(new ConfigError(
                    manifest,
                    "verify[%d].severity".formatted(index),
                    "unknown severity '%s'; use 'blocking' or 'advisory'".formatted(raw)));
            return Severity.DEFAULT;
        });
    }
}
