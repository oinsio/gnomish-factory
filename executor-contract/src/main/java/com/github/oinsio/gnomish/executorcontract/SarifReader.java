package com.github.oinsio.gnomish.executorcontract;

import com.fasterxml.jackson.databind.JsonNode;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * How the SARIF log of a verdict answer becomes an {@link Answer.Verdict}. The reader takes version
 * {@value Answer.Verdict#SARIF_VERSION}, each run's {@code tool.driver.name} and {@code results[]}, and
 * of each result its {@code level} (absent means warning), its {@code message.text} and these:
 *
 * <ul>
 *   <li>the rule: {@code ruleId}, else {@code rule.id};
 *   <li>the file and the line: the first location's {@code physicalLocation};
 *   <li>the symbol: the {@code fullyQualifiedName}, else the {@code name}, of that location's first
 *       logical location (design D10 of add-signal-transitions);
 *   <li>the details: {@code properties.details} (design D19 of migrate-verify-to-executor-contract).
 * </ul>
 *
 * <p>Of a run it also takes {@code properties.runUrl} (design D23 of that change). A rule, a symbol or a
 * run URL that is blank reads as absent. {@code rule.id}, the two names, the details and the run URL are
 * ignored when they are no string, because a third-party tool may put its own value there. Every other
 * SARIF property is ignored. A log that lacks what the engine reads, or names a level SARIF does not
 * define, is refused: it is not SARIF the contract can judge, and a verdict that cannot be judged is
 * never a pass.
 *
 * <p>Implements FR3, NFR-S2 of define-executor-contract; FR5, FR6 of
 * migrate-verify-to-executor-contract; FR5, FR13 of add-signal-transitions.
 */
final class SarifReader {

    private SarifReader() {}

    static Answer.Verdict verdict(JsonNode sarif, WrittenTexts texts) {
        return new Answer.Verdict(runs(sarif, texts));
    }

    /**
     * The runs of the log a signal answer carries as its findings, read and refused as {@link #runs}
     * reads them; empty when the answer wrote no findings.
     */
    static List<SarifRun> findings(JsonNode findings, WrittenTexts texts) {
        if (WrittenNodes.absent(findings)) {
            return List.of();
        }
        if (!findings.isObject()) {
            throw new IllegalArgumentException("the signal answer's findings are not a SARIF log");
        }
        return runs(findings, texts);
    }

    /**
     * The runs the log states, read and refused exactly as {@link #verdict} reads them but not yet
     * counted against {@link Answer.Verdict#MAX_RESULTS}: the reading of a bare log a relaying
     * executor caps itself.
     */
    static List<SarifRun> runs(JsonNode sarif, WrittenTexts texts) {
        if (!sarif.isObject()) {
            throw new IllegalArgumentException("the verdict answer has no SARIF log");
        }
        String version = WrittenNodes.text(sarif, "version", "the SARIF log");
        if (!version.equals(Answer.Verdict.SARIF_VERSION)) {
            throw new IllegalArgumentException(
                    "the SARIF log is version '" + version + "'; only " + Answer.Verdict.SARIF_VERSION + " is read");
        }
        List<SarifRun> runs = new ArrayList<>();
        for (JsonNode run : WrittenNodes.array(sarif, "runs", "the SARIF log")) {
            runs.add(run(run, texts));
        }
        return runs;
    }

    private static SarifRun run(JsonNode run, WrittenTexts texts) {
        UntrustedText tool = texts.text(run.path("tool").path("driver"), "name", "a SARIF run's tool.driver");
        List<SarifResult> results = new ArrayList<>();
        for (JsonNode result : WrittenNodes.array(run, "results", "a SARIF run")) {
            results.add(result(result, texts));
        }
        return new SarifRun(tool, results, nonBlank(run.path("properties").path("runUrl"), texts));
    }

    /** The string {@code node} holds, or {@code null} when it is blank or no string: ignored, never malformed. */
    private static @Nullable UntrustedText nonBlank(JsonNode node, WrittenTexts texts) {
        return node.isTextual() && !node.asText().isBlank() ? texts.mint(node.asText()) : null;
    }

    private static SarifResult result(JsonNode result, WrittenTexts texts) {
        UntrustedText message = texts.text(result.path("message"), "text", "a SARIF result's message");
        String token = WrittenNodes.optionalText(result, "level", "a SARIF result");
        SarifLevel level = token == null
                ? SarifLevel.WARNING
                : SarifLevel.fromWire(token)
                        .orElseThrow(() -> new IllegalArgumentException("unknown SARIF level '" + token + "'"));
        JsonNode location = result.path("locations").path(0);
        JsonNode physical = location.path("physicalLocation");
        UntrustedText uri = texts.optionalText(physical.path("artifactLocation"), "uri", "a SARIF artifactLocation");
        return new SarifResult(
                rule(result, texts),
                level,
                message,
                uri,
                startLine(physical.path("region").path("startLine")),
                symbol(location.path("logicalLocations").path(0), texts),
                details(result.path("properties").path("details"), texts));
    }

    /** SARIF lets a producer name the rule in {@code ruleId}, in {@code rule.id} or in both (§3.27.5). */
    private static @Nullable UntrustedText rule(JsonNode result, WrittenTexts texts) {
        UntrustedText ruleId = texts.optionalText(result, "ruleId", "a SARIF result");
        return ruleId == null || ruleId.isBlank() ? nonBlank(result.path("rule").path("id"), texts) : ruleId;
    }

    /** The fully qualified name comes first, since {@code name} alone is only its last part (§3.33.4). */
    private static Optional<UntrustedText> symbol(JsonNode logical, WrittenTexts texts) {
        return Optional.ofNullable(nonBlank(logical.path("fullyQualifiedName"), texts))
                .or(() -> Optional.ofNullable(nonBlank(logical.path("name"), texts)));
    }

    private static @Nullable UntrustedText details(JsonNode details, WrittenTexts texts) {
        return details.isTextual() ? texts.mint(details.asText()) : null;
    }

    private static @Nullable Integer startLine(JsonNode line) {
        if (WrittenNodes.absent(line)) {
            return null;
        }
        if (!line.isInt()) {
            throw new IllegalArgumentException("a SARIF region's startLine is not an integer");
        }
        return line.intValue();
    }
}
