package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.buildchecks.atomicwrite.NonAtomicWrite;
import com.github.oinsio.gnomish.sandbox.LawDir;
import com.github.oinsio.gnomish.sandbox.SealedTree;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

/**
 * The host adapter's sealed tree (design D1 of harden-verification-integrity): the tree is written
 * under {@link LawDir#NAME} of the host scratch area — a factory-private directory outside the
 * working copy — and every entry is then set to mode 0555, so a write by the task user fails.
 *
 * <p>The task user of host mode is the factory's own user, so the seal is a permission, not a
 * boundary: the owner of a 0555 entry may change its mode back. That is the host passport's
 * declared absence of isolation (FR2 of add-sandbox-core), not a gap this class can close.
 *
 * <p>A sealed directory is not writable, so nothing inside it can be removed until it is unsealed:
 * a re-seal and the scratch area's teardown both {@link #unseal} first.
 *
 * <p>Implements FR1, NFR-S1, NFR-R1 of harden-verification-integrity.
 */
@NonAtomicWrite("the sealed law tree is a per-environment copy of the law commit in the scratch area, rebuilt"
        + " at every seal and never read back by the factory: a partial tree fails the seal that wrote it.")
final class HostSealedTree {

    private static final Set<PosixFilePermission> SEALED = PosixFilePermissions.fromString("r-xr-xr-x");
    private static final Set<PosixFilePermission> OPEN = PosixFilePermissions.fromString("rwxr-xr-x");

    private HostSealedTree() {}

    /**
     * Writes {@code tree} under {@code scratch}'s {@link LawDir#NAME} directory, replacing whatever
     * an earlier seal left there, and seals it.
     *
     * @return the sealed directory; never null
     */
    static LawDir seal(Path scratch, SealedTree tree) {
        Path dir = scratch.resolve(LawDir.NAME);
        try {
            unseal(dir);
            removeTree(dir);
            Files.createDirectory(dir);
            for (String path : tree.paths()) {
                Path file = dir.resolve(path);
                Files.createDirectories(Objects.requireNonNull(file.getParent()));
                Files.write(file, tree.content(path));
            }
            setAll(dir, SEALED);
        } catch (IOException e) {
            throw new UncheckedIOException("could not seal the law directory " + dir, e);
        }
        return new LawDir(dir.toAbsolutePath().toString());
    }

    /**
     * Gives the owner write access to every entry of a sealed directory again, so it can be removed;
     * nothing when {@code dir} does not exist.
     *
     * @throws IOException when an entry's mode cannot be changed
     */
    static void unseal(Path dir) throws IOException {
        if (Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) {
            setAll(dir, OPEN);
        }
    }

    private static void removeTree(Path dir) throws IOException {
        if (!Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        List<Path> entries;
        try (Stream<Path> walk = Files.walk(dir)) {
            entries = walk.sorted(Comparator.reverseOrder()).toList();
        }
        for (Path entry : entries) {
            Files.delete(entry);
        }
    }

    private static void setAll(Path dir, Set<PosixFilePermission> mode) throws IOException {
        List<Path> entries;
        try (Stream<Path> walk = Files.walk(dir)) {
            entries = walk.toList();
        }
        for (Path entry : entries) {
            // A link is never followed: its target is outside the tree, and its own mode means nothing.
            if (!Files.isSymbolicLink(entry)) {
                Files.setPosixFilePermissions(entry, mode);
            }
        }
    }
}
