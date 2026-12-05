package com.github.oinsio.gnomish.adapter.pipeline;

import java.util.Map;
import java.util.Optional;

/**
 * The manifest keys the loader once read and now refuses by name (FR10, design D11 of
 * harden-verification-integrity): {@code requiresFresh} of a stage's {@code sandbox} block and
 * {@code verifyIn} of a check, each in the camel-case spelling a manifest bound and in the
 * kebab-case spelling the operator guide and the specs used. Every attempt and every
 * verification get a box of their own, so neither key has anything left to select; a manifest
 * that still spells one fails at load with a located error naming the key and its removal,
 * instead of an unknown-field error or a property silently lost.
 *
 * <p>Neither key is a DTO field, so Jackson reports it as an unrecognized property;
 * {@link StructuralParse} asks this table for the removal's wording before it falls back to the
 * unknown-field message.
 *
 * <p>Implements FR10 of harden-verification-integrity.
 */
final class RemovedManifestKeys {

    private static final String FRESH = "every attempt runs in a box of its own";
    private static final String VERIFY_IN = "every check runs in a box of its own, never in the round's box";

    private static final Map<String, String> REMOVED = Map.of(
            "requiresFresh", FRESH,
            "requires-fresh", FRESH,
            "verifyIn", VERIFY_IN,
            "verify-in", VERIFY_IN);

    private RemovedManifestKeys() {}

    /**
     * The error message for a removed key, or empty when {@code key} names no removed key.
     *
     * @param key the unrecognized property as the manifest spelled it; never null
     * @return the message naming the key and its removal; empty for any other key
     */
    static Optional<String> message(String key) {
        return Optional.ofNullable(REMOVED.get(key))
                .map(reason -> "key '%s' was removed: %s; delete it from the manifest".formatted(key, reason));
    }
}
