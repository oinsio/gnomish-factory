package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.gitobjects.GitObjects
import java.nio.file.Path
import java.time.Instant
import java.time.InstantSource

/**
 * The salvage import a spec hands an {@link EnvironmentSalvage}: the production {@link SalvageImport}
 * over a real factory clone, at a fixed instant (design D21 of harden-verification-integrity).
 */
final class SalvageImports {

    static final InstantSource CLOCK = InstantSource.fixed(Instant.parse('2026-11-30T00:00:00Z'))

    private SalvageImports() {}

    static SalvageImport over(Path cloneDir, GitRunner runner = new GitProcessRunner(), ClaimEpochSource epochs = ClaimEpochSource.NONE) {
        def objects = GitObjects.open(cloneDir.resolve('.git'), Path.of(System.getProperty('java.io.tmpdir')).toAbsolutePath())
        new SalvageImport(runner, cloneDir, objects, epochs, CLOCK)
    }
}
