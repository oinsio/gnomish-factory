package com.github.oinsio.gnomish.domain.engine;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * What recognises a finding when a later answer reports it again (design D10 of
 * add-signal-transitions): a value computed from the rule the finding names, the artifact it is in and
 * the symbol it is about. The message and the line take no part, since a model words one defect
 * differently in every round and an edit above the defect moves its line.
 *
 * <p>{@link #of} computes a fingerprint, and {@link #recorded} reads back one the state file holds. There
 * is no other way to have one. Two are equal when their values are.
 *
 * <p><b>The computation.</b> The value is the SHA-256, in lower-case hexadecimal, of one record: the
 * {@linkplain #VERSION version} of the computation, then the rule, the artifact and the symbol. The
 * version is a four-byte big-endian integer. Each text is its length in bytes, written the same way,
 * and then its bytes in UTF-8. An absent text is the length {@code -1} and no bytes. The lengths keep
 * the rule {@code a} with the artifact {@code bc} apart from the rule {@code ab} with the artifact
 * {@code c}. Fingerprints are recorded and compared with later ones, so any change of the computation
 * takes the next version number.
 *
 * <p>Implements FR13 of add-signal-transitions.
 */
public final class FindingFingerprint {

    private static final int VERSION = 1;

    private static final int ABSENT = -1;

    /** A whole segment {@code .} between slashes or at either end, with the slash after it. */
    private static final Pattern DOT_SEGMENT = Pattern.compile("(?<![^/])\\.(?:/|\\z)");

    /** What {@link #value} is made of: the digest in lower-case hexadecimal digits. */
    private static final Pattern VALUE = Pattern.compile("[0-9a-f]{64}");

    private final String value;

    private FindingFingerprint(String value) {
        this.value = value;
    }

    /**
     * The fingerprint of a finding that names {@code rule}. A blank text counts as an absent one. Every
     * text is compared as written, a compound rule such as {@code CA5350/md5} whole. The one exception is
     * the artifact, whose segments {@code .} are removed: {@code ./src/Foo.java} is {@code
     * src/Foo.java}. Its segments {@code ..} stay, since SARIF forbids resolving them (§3.10.2), and so
     * does its percent-encoding.
     *
     * @param rule the identifier of the rule; empty when the finding names none
     * @param artifact the path or URI of the artifact, without a line; empty when the finding names none
     * @param symbol the name of the symbol, fully qualified when it is known so; empty when the finding
     *     names none
     * @return the fingerprint, or empty when the finding names no rule
     */
    public static Optional<FindingFingerprint> of(
            Optional<String> rule, Optional<String> artifact, Optional<String> symbol) {
        return stated(rule)
                .map(named -> new FindingFingerprint(digest(
                        Optional.of(named),
                        stated(artifact).map(FindingFingerprint::withoutDotSegments),
                        stated(symbol))));
    }

    /**
     * The fingerprint a state file records (the one reader is the state mapper, {@code
     * StateSignalFindingMapper}). It computes nothing, so a caller with a finding's texts calls {@link #of}.
     *
     * @param value the recorded {@link #value}; never null
     * @return the fingerprint; never null
     * @throws IllegalArgumentException when {@code value} is not 64 lower-case hexadecimal digits; the
     *     message does not repeat it, since it is branch content
     */
    public static FindingFingerprint recorded(String value) {
        if (!VALUE.matcher(value).matches()) {
            throw new IllegalArgumentException("a fingerprint is 64 lower-case hexadecimal digits");
        }
        return new FindingFingerprint(value);
    }

    /**
     * The value as it is recorded and printed: 64 hexadecimal digits, which hold nothing of the
     * finding's texts.
     *
     * @return the value; never null
     */
    public String value() {
        return value;
    }

    private static Optional<String> stated(Optional<String> text) {
        return text.filter(written -> !written.isBlank());
    }

    private static String withoutDotSegments(String artifact) {
        return DOT_SEGMENT.matcher(artifact).replaceAll("");
    }

    @SafeVarargs
    private static String digest(Optional<String>... texts) {
        MessageDigest sha256;
        try {
            sha256 = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is a mandatory JDK algorithm", e);
        }
        sha256.update(fourBytes(VERSION));
        for (Optional<String> text : texts) {
            byte[] bytes = text.orElse("").getBytes(StandardCharsets.UTF_8);
            sha256.update(fourBytes(text.isPresent() ? bytes.length : ABSENT));
            sha256.update(bytes);
        }
        return HexFormat.of().formatHex(sha256.digest());
    }

    private static byte[] fourBytes(int number) {
        return ByteBuffer.allocate(Integer.BYTES).putInt(number).array();
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof FindingFingerprint that && value.equals(that.value);
    }

    @Override
    public int hashCode() {
        return value.hashCode();
    }

    /** The {@link #value}. */
    @Override
    public String toString() {
        return value;
    }
}
