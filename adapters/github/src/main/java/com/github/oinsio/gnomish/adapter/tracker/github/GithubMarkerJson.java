package com.github.oinsio.gnomish.adapter.tracker.github;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity;
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey;
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch;
import java.time.Instant;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The Jackson codec over {@link GithubMarkerFields}, the wire form of the hidden
 * structural JSON {@link GithubMarker} renders into and parses back out of a
 * comment body.
 *
 * <p>Split out of {@link GithubMarker} when the content identity joined the
 * wire shape: the codec and the comment-body encoding are two things, and
 * keeping both in one class pushed it past the file-size rule. The data then
 * left for {@link GithubMarkerFields} (design D12 of add-parameter-count-gate),
 * following the {@code TaskJsonDto} precedent in {@code adapters/git}: a
 * components-only Jackson record mutates cleanly under PIT, while explicit
 * methods inside a record crash its minion (hcoles/pitest#1285) — so the
 * behaviour stays here, in an ordinary class, inside the mutation gate.
 *
 * <p>Implements FR7 of add-tracker-port, FR11, FR13 of harden-task-branch-contract,
 * FR6 of add-parameter-count-gate, FR9 of add-subscription-limit-gate.
 */
final class GithubMarkerJson {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * The one place a marker's wire fields are built, for every {@code render} of {@link
     * GithubMarker}: the fixed format version, the identity split into its two parts, the epoch as
     * its token, and the held condition as its executor, its account — condition tokens by
     * construction ({@link ConditionKey#isToken}) — and its model scope in the one JSON form of a
     * scope on GitHub ({@link GithubConditionRecord#scopeJson}, design D20), so a written condition
     * always reads back.
     *
     * @param reason the category riding the reason field, or {@code null}
     * @param identity the content identity, or {@code null} for a marker written outside the upsert
     * @param epoch the tenure to stamp, or {@code null}
     * @param held the condition a {@code held} marker names, or {@code null} on every other kind
     */
    static GithubMarkerFields fields(
            GithubMarkerKind kind,
            String instanceId,
            Instant at,
            @Nullable String reason,
            @Nullable GithubCommentIdentity identity,
            @Nullable ClaimEpoch epoch,
            @Nullable ConditionIdentity held) {
        return new GithubMarkerFields(
                kind.wireValue(),
                instanceId,
                at.toString(),
                GithubMarker.FORMAT_VERSION,
                reason,
                identity == null ? null : identity.task(),
                identity == null ? null : identity.intent(),
                epoch == null ? null : epoch.token(),
                held == null ? null : held.key().executor(),
                held == null ? null : held.key().account(),
                held == null ? null : GithubConditionRecord.scopeJson(held.scope()));
    }

    /**
     * Renders the fields as the one-line JSON of a structural marker.
     *
     * @param fields the marker's wire fields
     * @return the serialized JSON object
     */
    static String serialize(GithubMarkerFields fields) {
        try {
            return MAPPER.writeValueAsString(fields);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize gnomish structural marker JSON", e);
        }
    }

    /**
     * Parses one structural-marker JSON object, returning empty — never
     * throwing — on malformed input, so {@link GithubMarker#parse} can treat
     * an unrecognizable body as "not a factory marker".
     *
     * @param json the JSON object text found inside the hidden HTML comment
     * @return the parsed fields, or empty if {@code json} is not well-formed
     */
    static Optional<GithubMarkerFields> deserialize(String json) {
        try {
            return Optional.of(MAPPER.readValue(json, GithubMarkerFields.class));
        } catch (JsonProcessingException e) {
            return Optional.empty();
        }
    }

    /**
     * The content identity the fields carry, or empty for a marker written
     * before FR11 (both parts absent) — a half-present pair is treated as
     * absent rather than half-built, since neither part identifies a comment
     * on its own.
     *
     * @param fields the marker's wire fields
     * @return the content identity, or empty when the marker carries none
     */
    static Optional<GithubCommentIdentity> identity(GithubMarkerFields fields) {
        String task = fields.task();
        String intent = fields.intent();
        if (task == null || intent == null) {
            return Optional.empty();
        }
        return Optional.of(new GithubCommentIdentity(task, intent));
    }

    /**
     * The condition the fields carry — its executor, account and model scope (design D20 of
     * add-subscription-limit-gate) — or {@code null} when they carry none: a part missing is none,
     * as with {@link #identity}, since no part names a condition alone. The condition is read back
     * only through the condition token grammar and the one reader of a scope on GitHub ({@link
     * GithubConditionRecord#scope}): the comment is text anyone who can comment may write, and the
     * condition is compared, never displayed raw (NFR-S1 of add-subscription-limit-gate).
     *
     * @param fields the marker's wire fields
     * @return the condition's identity, or {@code null}
     * @throws IllegalArgumentException if a present component is outside the token grammar, or the
     *     scope is not an array of condition tokens
     */
    static @Nullable ConditionIdentity held(GithubMarkerFields fields) {
        String executor = fields.executor();
        String account = fields.account();
        JsonNode scope = fields.scope();
        if (executor == null || account == null || scope == null) {
            return null;
        }
        // The key refuses a component outside the condition token grammar (ConditionKey#isToken).
        return new ConditionIdentity(new ConditionKey(executor, account), GithubConditionRecord.scope(scope));
    }

    private GithubMarkerJson() {}
}
