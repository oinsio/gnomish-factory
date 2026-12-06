package com.github.oinsio.gnomish.domain.engine.port;

/**
 * One reading of the container runtime's free space against the thresholds it is judged by (design
 * D17, D18 of harden-verification-integrity): the free and total bytes and inodes of the storage a
 * box's volume would take, as {@link RuntimeDiskProbe} read them. A storage that reports no inodes
 * at all (a file system that allocates them on demand) has no inode limit to fall under.
 *
 * <p>Implements FR14, UX3 of harden-verification-integrity.
 *
 * @param freeBytes the bytes available to an unprivileged writer; never negative
 * @param totalBytes the storage's size in bytes; never negative
 * @param freeInodes the inodes available; never negative
 * @param totalInodes the storage's inode count; zero when it reports none
 * @param thresholds the shares that must stay free; never null
 */
public record DiskHeadroom(
        long freeBytes, long totalBytes, long freeInodes, long totalInodes, DiskThresholds thresholds) {

    /**
     * @throws IllegalArgumentException when a count is negative
     */
    public DiskHeadroom {
        if (freeBytes < 0 || totalBytes < 0 || freeInodes < 0 || totalInodes < 0) {
            throw new IllegalArgumentException("a free-space reading is never negative");
        }
    }

    /** The bytes that must be free: the bytes threshold's share of the total, rounded up. */
    public long requiredBytes() {
        return share(totalBytes, thresholds.freeBytesPercent());
    }

    /** The inodes that must be free: the inodes threshold's share of the total, rounded up. */
    public long requiredInodes() {
        return share(totalInodes, thresholds.freeInodesPercent());
    }

    /** Whether both the bytes and the inodes free reach what the thresholds require. */
    public boolean sufficient() {
        return freeBytes >= requiredBytes() && freeInodes >= requiredInodes();
    }

    /**
     * Refuses this reading when it is not {@link #sufficient}: the operator precondition the
     * runtime-disk condition holds the feed on.
     *
     * @throws RuntimeDiskRefusedException when the free bytes or inodes fall under the thresholds
     */
    public void require() {
        if (!sufficient()) {
            throw new RuntimeDiskRefusedException(this);
        }
    }

    /** {@code percent} % of {@code total}, rounded up, computed without overflowing a long. */
    private static long share(long total, int percent) {
        return total / 100 * percent + Math.ceilDiv(total % 100 * percent, 100L);
    }
}
