package com.github.oinsio.gnomish.sandbox.environment;

import java.util.HexFormat;
import java.util.random.RandomGenerator;

/**
 * The production {@link BoxSuffixes}: twelve lower-case hex digits (48 bits) drawn from the
 * generator it is built with — {@link java.security.SecureRandom} at the installation's
 * {@link ContainerEnvironmentFactory}, a seeded generator in a spec. Unique enough that two boxes
 * of one task and role, which live at most a few at a time, never meet on a name (design D12 of
 * harden-verification-integrity).
 *
 * <p>Implements FR9 of harden-verification-integrity.
 */
final class RandomBoxSuffixes implements BoxSuffixes {

    /** How many hex digits of the drawn 64-bit value a suffix keeps. */
    static final int LENGTH = 12;

    private final RandomGenerator random;

    /**
     * @param random the generator every suffix is drawn from; never null
     */
    RandomBoxSuffixes(RandomGenerator random) {
        this.random = random;
    }

    @Override
    public String next() {
        String digits = HexFormat.of().toHexDigits(random.nextLong());
        return digits.substring(digits.length() - LENGTH);
    }
}
