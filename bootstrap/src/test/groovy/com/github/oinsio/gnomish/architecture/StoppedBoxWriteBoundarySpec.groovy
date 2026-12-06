package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import java.nio.file.Files
import spock.lang.Specification

/**
 * FR8, G5 and design D18, D19 of harden-verification-integrity (task 4.2a; single-owner row "Round
 * record after the stop"): after a round's closing harvest nothing is written into its box. The
 * sandboxed persistence builds the state commit and a check's pending commit from objects in the
 * factory clone, so the files on that path hold no {@code TaskExecutionEnvironment} write — no
 * {@code putFile(}, {@code exec(} or {@code harvest(} — and the one file of the persistence that
 * still writes through a box is {@code InBoxPendingCommit}, which makes a round's own pending commit
 * while the round's box runs.
 *
 * <p>The scan reads each file with comments stripped ({@link RepoSourceTree#code}) and asserts it
 * reached every one, so a moved or renamed file fails instead of widening the gate.
 */
class StoppedBoxWriteBoundarySpec extends Specification {

    private static final String GIT = 'adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git/'

    /** The round's record after the stop: the persistence and the writers it builds the record with. */
    private static final List<String> RECORD_PATH = [
        GIT + 'EnvironmentAttemptPersistence.java',
        GIT + 'RegisteredCommitWrite.java',
        GIT + 'HostPendingCommit.java',
        GIT + 'EnvironmentRoundDocuments.java',
        GIT + 'SnapshotJudgement.java',
    ]

    /** The one writer through a box the persistence keeps: a round's own pending commit (D19). */
    private static final String IN_BOX = GIT + 'InBoxPendingCommit.java'

    private static final List<String> WRITES = [
        /\bputFile\s*\(/,
        /\bexec\s*\(/,
        /\bharvest\s*\(/
    ]

    private static String code(String relative) {
        def file = RepoSourceTree.repoRoot().resolve(relative)
        assert Files.isRegularFile(file): "the scan did not reach ${relative}"
        RepoSourceTree.code(file.toFile())
    }

    // FR8, D19: the state commit and a check's pending commit are built with no write into a box
    def "FR8: no file of the round's record path writes through a box: #file"() {
        expect:
        WRITES.findAll { code(file) =~ it }.isEmpty()

        where:
        file << RECORD_PATH
    }

    // FR8, D19: the exemption is real — the round's own pending commit still writes, and only there
    def "FR8: InBoxPendingCommit, the one exemption, still writes through the running box"() {
        expect:
        WRITES.findAll {
            code(IN_BOX) =~ it
        } == [
            /\bputFile\s*\(/,
            /\bharvest\s*\(/
        ]
    }

    // The detector must see a write and leave a comment alone, or the gate passes vacuously.
    def "the write detector finds a seeded write and ignores a comment: #shape"() {
        expect:
        (WRITES.any { RepoSourceTree.stripComments(source) =~ it }) == detected

        where:
        shape | source || detected
        'a putFile call' | 'environment.putFile(path, bytes);' || true
        'an exec call' | 'running.exec(command);' || true
        'a harvest call' | 'box.harvest();' || true
        'a comment' | '// no putFile( here, nor harvest()' || false
    }
}
