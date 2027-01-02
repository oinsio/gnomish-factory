package com.github.oinsio.gnomish.executorcontract;

import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * One result of a SARIF run, reduced to what the engine reads: the rule, the level, the message
 * text, the first location's artifact URI, start line and symbol when the result names them, and the
 * details the result carries apart from its message in its property bag ({@code
 * properties.details}, design D19 of migrate-verify-to-executor-contract) — a log tail, a run link.
 * The rule, message, URI, symbol and details are the executor's text, each a carrier (NFR-S2); they
 * are shown or compared, never parsed.
 *
 * <p>There is one constructor, so whoever builds a result from another one states every part of it: a
 * shorter form would let a relaying executor drop a part without a word.
 *
 * <p>Implements FR3, NFR-S2 of define-executor-contract; FR5, FR6 of
 * migrate-verify-to-executor-contract; FR13 of add-signal-transitions.
 *
 * @param ruleId the identifier of the rule the result breaks, never blank, or {@code null}
 * @param level the level; never null
 * @param message what the result says; never null
 * @param uri the artifact of the first location, or {@code null}
 * @param startLine the start line in that artifact, or {@code null}
 * @param symbol the name of the first location's first logical location, fully qualified when the
 *     writer gave it so, never blank; empty when the result names no symbol; never null
 * @param details the details beside the message, or {@code null}
 */
public record SarifResult(
        @Nullable UntrustedText ruleId,
        SarifLevel level,
        UntrustedText message,
        @Nullable UntrustedText uri,
        @Nullable Integer startLine,
        Optional<UntrustedText> symbol,
        @Nullable UntrustedText details) {

    /** Refuses a start line below 1. */
    public SarifResult {
        WireChecks.positiveOrAbsent(startLine, "sarif result startLine");
    }
}
