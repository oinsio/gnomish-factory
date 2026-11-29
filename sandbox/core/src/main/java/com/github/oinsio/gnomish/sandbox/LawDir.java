package com.github.oinsio.gnomish.sandbox;

import java.util.Map;

/**
 * The sealed law directory inside one environment (design D1 of harden-verification-integrity): the
 * path, valid within the environment, of the tree {@link TaskExecutionEnvironment#sealTree} wrote
 * under the adapter's factory-owned law directory and sealed read-only for the task user — on the
 * host {@link #NAME} of the scratch area, in a box the fixed {@code /gnomish-law}, whose parent is
 * owned by root. Only {@code sealTree} produces one, so a holder of a {@code LawDir} holds a directory
 * an adapter sealed, never a path a caller composed.
 *
 * <p>A child reaches it through {@link #VARIABLE}; {@link #environment()} is the one spelling of that
 * variable and its value.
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
     * The fragment a child's factory-set environment carries for this directory.
     *
     * @return {@link #VARIABLE} mapped to {@link #path()}; never null
     */
    public Map<String, String> environment() {
        return Map.of(VARIABLE, path);
    }
}
