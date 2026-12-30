package com.github.oinsio.gnomish.adapter.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.github.oinsio.gnomish.executorcontract.SarifLevel;
import com.github.oinsio.gnomish.executorcontract.SarifResult;
import com.github.oinsio.gnomish.executorcontract.SarifRun;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The one conversion of a reply's {@code findings} into SARIF results. A judge's verdict ({@link
 * JudgeVerdictExtractor}) lists texts, and its level follows from the verdict. A stage's signal lists
 * objects, each naming its rule, its level and its place, because the factory recognises a finding that
 * comes back by its rule and its place (design D10 of add-signal-transitions).
 *
 * <p>Implements FR8 of add-agent-executor; FR5, FR13, FR14 of add-signal-transitions.
 */
public final class ReplyFindings {

    private ReplyFindings() {}

    /**
     * One result per finding of a verdict {@code reply}, in the reply's order.
     *
     * @param reply the reply, accepted by its schema; never null
     * @param level the level every result carries; never null
     * @return the results, a fresh list the caller may add to; empty when the reply lists no finding
     */
    public static List<SarifResult> ofVerdict(JsonNode reply, SarifLevel level) {
        List<SarifResult> results = new ArrayList<>();
        for (JsonNode finding : reply.path("findings")) {
            results.add(result(level, UntrustedText.agent(finding.asText())));
        }
        return results;
    }

    /**
     * One result per finding of a signal {@code reply}, in the reply's order. A finding whose file or
     * symbol is blank names none.
     *
     * @param reply the reply, accepted by its schema; never null
     * @return the results; empty when the reply lists no finding
     */
    public static List<SarifResult> ofSignal(JsonNode reply) {
        List<SarifResult> results = new ArrayList<>();
        for (JsonNode finding : reply.path("findings")) {
            results.add(new SarifResult(
                    UntrustedText.agent(finding.path("rule").asText()),
                    level(finding.path("level").asText()),
                    UntrustedText.agent(finding.path("message").asText()),
                    named(finding.path("file").asText()),
                    null,
                    Optional.ofNullable(named(finding.path("symbol").asText())),
                    null));
        }
        return results;
    }

    private static SarifLevel level(String word) {
        return SarifLevel.fromWire(word)
                .orElseThrow(() -> new IllegalStateException(
                        "the reply schema let a finding through whose level is no SARIF level"));
    }

    private static @Nullable UntrustedText named(String place) {
        return place.isBlank() ? null : UntrustedText.agent(place);
    }

    /** A result of {@code level} that says {@code message} and names no rule and no place. */
    static SarifResult result(SarifLevel level, UntrustedText message) {
        return new SarifResult(null, level, message, null, null, Optional.empty(), null);
    }

    /**
     * The run that attributes {@code results} to {@code tool}.
     *
     * @param tool the name the run is attributed to; never blank
     * @param results the run's results; never null
     * @return the run; never null
     */
    public static SarifRun run(String tool, List<SarifResult> results) {
        return new SarifRun(UntrustedText.factory(tool), results, null);
    }
}
