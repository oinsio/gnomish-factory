package com.github.oinsio.gnomish.app;

import java.nio.file.Path;

/**
 * The parsed flags of one {@code gnomish admit} invocation, produced by {@link
 * AdmitArgumentsParser} (FR22 of harden-verification-integrity).
 *
 * <p>Implements FR22 of harden-verification-integrity.
 *
 * @param dir the registered clone's directory, absolute and normalized (FR7 of
 *     fix-operator-blockers)
 * @param task the task whose foreign range is admitted
 */
record AdmitArguments(Path dir, String task) {

    AdmitArguments {
        ArgumentsParsingSupport.requireAbsoluteDir(dir);
    }
}
