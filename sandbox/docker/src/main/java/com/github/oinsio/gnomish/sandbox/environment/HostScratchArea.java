package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.sandbox.LawDir;
import com.github.oinsio.gnomish.sandbox.SealedTree;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * One host environment's scratch area, from its allocation at materialize to its removal at dispose:
 * a factory-private temporary directory outside the working copy, the file-channel boundary over it
 * and the working copy, and the sealed law tree it may hold (design D1 of
 * harden-verification-integrity).
 *
 * <p>Implements FR1 of add-sandbox-core; FR1, NFR-S1 of harden-verification-integrity.
 */
final class HostScratchArea {

    private final Path root;
    private final ChannelPathResolver channels;

    // The last seal's directory, read by every exec to hand it to the child (design D8 as amended);
    // written by the sealing thread, read by an exec's, so volatile.
    private volatile @Nullable LawDir sealed;

    private HostScratchArea(Path root, ChannelPathResolver channels) {
        this.root = root;
        this.channels = channels;
    }

    /**
     * Allocates a fresh scratch area in the system temporary directory, outside {@code
     * workingCopy}.
     *
     * @throws UncheckedIOException when the directory cannot be created
     */
    static HostScratchArea allocate(Path workingCopy) {
        try {
            Path root = Files.createTempDirectory("gnomish-scratch-");
            return new HostScratchArea(root, ChannelPathResolver.of(workingCopy, root));
        } catch (IOException e) {
            throw new UncheckedIOException("could not allocate host scratch area", e);
        }
    }

    Path root() {
        return root;
    }

    ChannelPathResolver channels() {
        return channels;
    }

    LawDir seal(SealedTree tree) {
        LawDir dir = HostSealedTree.seal(root, tree);
        sealed = dir;
        return dir;
    }

    /** The sealed law directory, or {@code null} before the area's first seal. */
    @Nullable
    LawDir sealed() {
        return sealed;
    }

    /**
     * Removes the whole area, the sealed law tree included, which is unsealed first: a sealed
     * directory's entries cannot be removed. Best effort, as the removal it hands on to.
     */
    void remove(Logger log) {
        try {
            HostSealedTree.unseal(root.resolve(LawDir.NAME));
        } catch (IOException e) {
            // The removal below reports every entry it then cannot remove, in its one line.
            log.debug("could not unseal the law directory of scratch area {}", root, e);
        }
        HostChannelFiles.deleteRecursively(root, log);
    }
}
