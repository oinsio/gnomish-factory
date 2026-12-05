package com.github.oinsio.gnomish.adapter.pipeline;

import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * A {@code stage.yaml} {@code verify} entry (D2, D5): one of four variants selected by the
 * explicit {@code type} discriminator — {@code builtin}, {@code command}, {@code external},
 * {@code judge} — or, with no {@code type}, the explicit {@code executor: <name>} form (FR1 of
 * migrate-verify-to-executor-contract). {@link VerifyCheckDtoDeserializer} selects the record;
 * the adapter later maps these to the sealed domain {@code VerifyCheck}. An unknown {@code type},
 * or an entry with neither a {@code type} nor an {@code executor}, is a structural error the
 * loader reports (task 5.2, FR5).
 *
 * <p>Opaque {@code params}/{@code settings} are typed {@code Map<String, Object>}
 * so they bind to plain JDK types, never a Jackson {@code JsonNode} (D5a) —
 * keeping the domain Jackson-free. Local-sanity ranges (external timing) are validator
 * concerns (task 4.4), not the DTO's; timing is carried as
 * raw strings and parsed to {@code Duration} by the mapper (task 5.3).
 *
 * <p>Each record opts out of the interface's deserializer ({@code JsonDeserializer.None}), so
 * binding one does not recurse into the selection.
 *
 * <p>Implements FR2 (DTO shapes), D2, D5, D5a of load-pipeline-config; FR1, UX2 of
 * migrate-verify-to-executor-contract; FR13 of extract-agent-round-runner (the judge's executor
 * block); FR6 of harden-verification-integrity (the {@code severity} every check form may declare,
 * {@code blocking} or {@code advisory}, parsed by the mapper).
 */
@JsonDeserialize(using = VerifyCheckDtoDeserializer.class)
public sealed interface VerifyCheckDto {

    /**
     * A {@code builtin} engine check: a check {@code name} plus opaque
     * declarative {@code params} (plain JDK map, D5a).
     *
     * @param name the engine check identifier, or {@code null} when omitted
     * @param params the declarative parameters; {@code null}/absent means none
     * @param severity the raw severity, or {@code null} when omitted
     */
    @JsonDeserialize(using = JsonDeserializer.None.class)
    record Builtin(
            @Nullable String name,
            @Nullable Map<String, Object> params,
            @Nullable String severity) implements VerifyCheckDto {}

    /**
     * A {@code command} check: the executable command line. The former {@code verifyIn} key is
     * not a field: the loader refuses it by name ({@link RemovedManifestKeys}, FR10 of
     * harden-verification-integrity).
     *
     * @param command the command line, or {@code null} when omitted
     * @param severity the raw severity, or {@code null} when omitted
     */
    @JsonDeserialize(using = JsonDeserializer.None.class)
    record Command(@Nullable String command, @Nullable String severity) implements VerifyCheckDto {}

    /**
     * An {@code external} check: an identifier plus raw polling-timing strings
     * (e.g. {@code 30s}, {@code 15m}); parsing to {@code Duration} and timing
     * sanity are the mapper/validator concern (tasks 5.3, 4.4).
     *
     * @param checkId the external check identifier, or {@code null} when omitted
     * @param provider the check-provider discriminator, or {@code null} when
     *     omitted — the mapper defaults it to the {@code github-actions} executor and
     *     records that choice explicitly in the domain model (FR13 of
     *     add-plugin-architecture; FR1 of migrate-verify-to-executor-contract)
     * @param params the provider-owned per-check selectors; {@code null}/absent
     *     means none. Opaque here (plain JDK map, D5a): the selected provider's
     *     own validator grades them at the load seam (FR6 of
     *     add-plugin-architecture)
     * @param interval the raw poll-interval string, or {@code null} when omitted
     * @param timeout the raw poll-timeout string, or {@code null} when omitted
     * @param timeoutClass the raw timeout-class string ({@code quality} or
     *     {@code infrastructure}), or {@code null} when omitted (defaults to
     *     {@code quality}, FR9); parsing and the unknown-value error are the
     *     mapper's concern (task 6.1)
     * @param pinPaths the law-declared pin paths — repo paths whose content
     *     defines the check (FR16 of add-sandbox-core); {@code null}/absent
     *     means none declared (the adapter's own contributed paths still apply).
     *     Repo-relative data the loader never reads; lexical form is validated
     *     by {@code StageSanityRule}
     * @param severity the raw severity, or {@code null} when omitted
     */
    @JsonDeserialize(using = JsonDeserializer.None.class)
    record External(
            @Nullable String checkId,
            @Nullable String provider,
            @Nullable Map<String, Object> params,
            @Nullable String interval,
            @Nullable String timeout,
            @Nullable String timeoutClass,
            @Nullable List<String> pinPaths,
            @Nullable String severity)
            implements VerifyCheckDto {

        /**
         * Convenience for construction outside Jackson binding (e.g. tests): no
         * {@code provider}, {@code params}, {@code pinPaths} or {@code severity} — the pre-provider
         * manifest shape.
         */
        External(
                @Nullable String checkId,
                @Nullable String interval,
                @Nullable String timeout,
                @Nullable String timeoutClass) {
            this(checkId, null, null, interval, timeout, timeoutClass, null, null);
        }
    }

    /**
     * A {@code judge} check: the acceptance-criteria file and the executor block that judges —
     * the same {@link ExecutorDto} a stage's {@code executor:} binds to (design D12 of
     * extract-agent-round-runner). The check declares no {@code model}, {@code settings} or {@code
     * votes} of its own, so each of those keys is an unknown field the loader refuses ({@link
     * StructuralParse}).
     *
     * @param criteriaFile the acceptance-criteria file path, or {@code null} when omitted
     * @param executor the check's executor block, or {@code null} when omitted (a located load
     *     error: no judge is defaulted)
     * @param severity the raw severity, or {@code null} when omitted
     */
    @JsonDeserialize(using = JsonDeserializer.None.class)
    record Judge(
            @Nullable String criteriaFile,
            @Nullable ExecutorDto executor,
            @Nullable String severity) implements VerifyCheckDto {}

    /**
     * The explicit {@code executor: <name>} form (FR1 of migrate-verify-to-executor-contract): a
     * {@code verdict} request to the named executor with its settings and the engine-common
     * fields. Every field is raw, like the other variants; the mapper parses and defaults them.
     *
     * @param executor the executor name, or {@code null} when declared empty
     * @param checkId the check identifier, or {@code null} when omitted
     * @param settings the executor's settings; {@code null}/absent means none
     * @param interval the raw poll-interval string, or {@code null} when omitted
     * @param timeout the raw poll-timeout string, or {@code null} when omitted
     * @param timeoutClass the raw timeout-class string, or {@code null} when omitted
     * @param pinPaths the law-declared pin paths, or {@code null} when none
     * @param threshold the raw threshold ({@code error}, {@code warning}, {@code note}), or
     *     {@code null} when omitted (defaults to {@code error})
     * @param expected the expected context names, or {@code null} when none
     * @param severity the raw severity, or {@code null} when omitted
     */
    @JsonDeserialize(using = JsonDeserializer.None.class)
    record Executor(
            @Nullable String executor,
            @Nullable String checkId,
            @Nullable Map<String, Object> settings,
            @Nullable String interval,
            @Nullable String timeout,
            @Nullable String timeoutClass,
            @Nullable List<String> pinPaths,
            @Nullable String threshold,
            @Nullable List<String> expected,
            @Nullable String severity)
            implements VerifyCheckDto {}
}
