package com.github.oinsio.gnomish.domain.engine.port;

/**
 * How much of the container runtime's storage must stay free before a box is created (design D17
 * of harden-verification-integrity): a share of its bytes and a share of its inodes, each a whole
 * percentage. Host-level settings ({@code factory.sandbox.runtime-free-bytes-percent} and {@code
 * factory.sandbox.runtime-free-inodes-percent}), defaulting to 10 % of bytes
 * and 5 % of inodes free.
 *
 * <p>Implements FR14 of harden-verification-integrity.
 *
 * @param freeBytesPercent the share of the runtime's bytes that must be free, 0 to 100
 * @param freeInodesPercent the share of the runtime's inodes that must be free, 0 to 100
 */
public record DiskThresholds(int freeBytesPercent, int freeInodesPercent) {

    /** The defaults D17 names: 10 % of bytes and 5 % of inodes free. */
    public static final DiskThresholds DEFAULTS = new DiskThresholds(10, 5);

    /**
     * @throws IllegalArgumentException when a share lies outside 0 to 100
     */
    public DiskThresholds {
        requirePercent(freeBytesPercent, "free bytes");
        requirePercent(freeInodesPercent, "free inodes");
    }

    private static void requirePercent(int percent, String what) {
        if (percent < 0 || percent > 100) {
            throw new IllegalArgumentException(
                    "the " + what + " threshold must be a percentage from 0 to 100, was " + percent);
        }
    }
}
