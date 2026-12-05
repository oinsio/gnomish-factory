package com.github.oinsio.gnomish.sandbox;

import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * The sealed law directory inside one environment (design D1 of harden-verification-integrity): the
 * path, valid within the environment, of the tree {@link TaskExecutionEnvironment#sealTree} wrote
 * under the adapter's factory-owned law directory and sealed read-only for the task user — on the
 * host {@link #NAME} of the scratch area, in a box the fixed {@code /gnomish-law}, whose parent is
 * owned by root. Only {@code sealTree} produces one, so a holder of a {@code LawDir} holds a directory
 * an adapter sealed, never a path a caller composed.
 *
 * <p>A child reaches it through {@link #VARIABLE}, which only the environment that holds the sealed
 * tree adds, after its allowlist's composition ({@link #carried}); no caller's fragment sets it
 * (design D8 as amended 2026-12-02).
 *
 * <p>Implements FR1, NFR-S1 of harden-verification-integrity.
 *
 * @param path the directory's absolute path inside the environment; never blank
 */
public record LawDir(String path) {

    /** The variable every child of the environment finds the sealed law directory in. */
    public static final String VARIABLE = "GNOMISH_LAW_DIR";

    /** The host adapter's directory of its scratch area the sealed tree lives in. */
    public static final String NAME = "law";

    public LawDir {
        if (!path.startsWith("/")) {
            throw new IllegalArgumentException("a law directory is an absolute path, was '" + path + "'");
        }
    }

    /**
     * A child's environment as its environment hands it over: {@code composed} — the allowlist's
     * composition, the caller's fragment included — with {@link #VARIABLE} removed whatever layer
     * carried it, then set to {@code sealed}'s path when the environment holds a sealed tree. The
     * one place the variable is set for a child.
     *
     * @param composed the child's composed environment; never null, not modified
     * @param sealed the environment's sealed law directory, or {@code null} before its first seal
     * @return the child's environment; never null
     */
    public static Map<String, String> carried(Map<String, String> composed, @Nullable LawDir sealed) {
        Map<String, String> child = new LinkedHashMap<>(composed);
        child.remove(VARIABLE);
        if (sealed != null) {
            child.put(VARIABLE, sealed.path());
        }
        return child;
    }
}
