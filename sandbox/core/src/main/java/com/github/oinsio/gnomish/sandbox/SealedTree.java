package com.github.oinsio.gnomish.sandbox;

import java.util.Map;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * A whole tree of files to seal into an environment (design D1 of harden-verification-integrity):
 * each file by its path relative to the tree's root and its exact bytes. Directories are implied by
 * the paths; a tree holds no empty directory, no link and no mode — the adapter's seal decides the
 * mode of everything it writes.
 *
 * <p>Paths are checked here, once, so no adapter has to: a path is {@code /}-separated and relative,
 * every segment is a name ({@code .}, {@code ..} and empty segments refused), and it carries no
 * line break and no NUL — the container adapter frames the tree line by line. A path that is also
 * the directory of another path is refused, since one of the two could not be written. The bytes
 * are copied in and out, so neither the caller nor an adapter can change the tree another sees.
 *
 * <p>Implements FR1, NFR-C1 of harden-verification-integrity.
 */
public final class SealedTree {

    private final SortedMap<String, byte[]> files;

    private SealedTree(SortedMap<String, byte[]> files) {
        this.files = files;
    }

    /**
     * The tree of {@code files}.
     *
     * @param files each file's root-relative path and content; never null, may be empty
     * @return the tree; never null
     * @throws IllegalArgumentException naming the path, when a path is not a relative name sequence
     *     or is also the directory of another path
     */
    public static SealedTree of(Map<String, byte[]> files) {
        SortedMap<String, byte[]> copy = new TreeMap<>();
        files.forEach((path, content) -> copy.put(checked(path), content.clone()));
        for (String path : copy.keySet()) {
            if (copy.keySet().stream().anyMatch(other -> other.startsWith(path + "/"))) {
                throw new IllegalArgumentException("a tree path is also a directory of the tree: '" + path + "'");
            }
        }
        return new SealedTree(copy);
    }

    /**
     * The tree's file paths, in their natural order.
     *
     * @return the paths; never null, possibly empty
     */
    public SortedSet<String> paths() {
        return new TreeSet<>(files.keySet());
    }

    /**
     * The content of the file at {@code path}.
     *
     * @param path one of {@link #paths()}
     * @return a copy of the file's bytes; never null
     * @throws IllegalArgumentException when the tree holds no such file
     */
    public byte[] content(String path) {
        byte[] content = files.get(path);
        if (content == null) {
            throw new IllegalArgumentException("the tree holds no file '" + path + "'");
        }
        return content.clone();
    }

    private static String checked(String path) {
        if (path.isEmpty() || path.startsWith("/") || path.indexOf('\n') >= 0 || path.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("not a relative tree path: '" + path.replace("\n", "\\n") + "'");
        }
        for (String segment : path.split("/", -1)) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                throw new IllegalArgumentException("not a relative tree path: '" + path + "'");
            }
        }
        return path;
    }
}
