package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Specification

/**
 * NFR-R3, FR12, design D15 as amended 2026-11-30 and D18 of harden-verification-integrity (task
 * 3.1a; ADR 0021 decision 7): the claim's tenure is the owner's lease, so the tenure book has one
 * construction and a closed list of writers. It is one bean per process ({@code
 * ManualRunConfiguration}), shared by every slot and the sweep; a tenure is entered only at the claim
 * ({@code EpochRecordingTracker}, when the tracker answers {@code Acquired}) and leaves only at the
 * tenure's end — the {@code finally} of {@code TakeClaimAndWork.dispatchAfterClaim}, or a release or
 * a lost claim through {@code EpochRecordingTracker}. No list of names is kept beside it.
 *
 * <p>{@code ended} is a common method name ({@code ExecHandle} waits answer one too), so its shape
 * is a call in a file that reaches the book — by its type or by the {@code epochs()} accessor of
 * the task-git bundle, the only two ways a production file obtains it. The gate runs over every
 * production source, comments stripped; it asserts it reached the whole tree and every allowlisted
 * file.
 */
class TenureBookWriterBoundarySpec extends Specification {

    private static final String LEASE = 'application/src/main/java/com/github/oinsio/gnomish/app/lease/'

    private static final String BOOK = LEASE + 'ClaimEpochBook.java'

    private static final String RECORDER = LEASE + 'EpochRecordingTracker.java'

    private static final String DISPATCH = 'application/src/main/java/com/github/oinsio/gnomish/app/TakeClaimAndWork.java'

    /** A file that can reach the book: it names the type, or the bundle's accessor of it. */
    private static final def REACHES_BOOK = /\bClaimEpochBook\b|\.epochs\s*\(\s*\)/

    private static final Map<String, List<String>> ALLOWED = [
        // one book per process: the bean; and the test-fixture bundle, which stands in for one
        // process per spec world and is not shipped
        (/\bnew\s+ClaimEpochBook\s*\(/): [
            'bootstrap/src/main/java/com/github/oinsio/gnomish/app/ManualRunConfiguration.java',
            'test-fixtures/src/main/groovy/com/github/oinsio/gnomish/app/TaskGitFixture.groovy',
            // the sweep's ownership fixture: one process's book per spec world, filled through the
            // claim writer, never shipped
            'test-fixtures/src/main/groovy/com/github/oinsio/gnomish/app/sandboxlifecycle/OwnershipFixture.groovy'
        ],
        // a tenure begins at the claim
        (/\.issued\s*\(/): [RECORDER],
        // a tenure ends at the run's end, a release or a lost claim
        (/\.ended\s*\(/): [RECORDER, DISPATCH],
        // no daemon live set of box names beside the book (D15 as amended): the class is gone
        (/\bLiveBoxes\b|\breserveBox\s*\(|\breleaseBox\s*\(/): [],
    ]

    def "NFR-R3, D18: only the named writers spell #shape"() {
        given: 'every production source, comments stripped'
        def sources = RepoSourceTree.productionSources()
        def relative = sources.collect { RepoSourceTree.relative(it) }
        boolean bookCall = shape.contains('ended')
        def spelling = sources.findAll { File file ->
            String code = RepoSourceTree.code(file)
            (code =~ shape).find() && (!bookCall || (code =~ REACHES_BOOK).find())
        }.collect { RepoSourceTree.relative(it) }.sort()

        expect: 'the scan reached the whole production tree and every allowlisted file'
        sources.size() > RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        relative.containsAll(allowed + [BOOK])

        and: 'only the allowlisted files spell the shape'
        spelling == allowed.sort()

        where:
        shape << ALLOWED.keySet().toList()
        allowed = ALLOWED[shape]
    }

    // The detector over seeded lines: a call is found, a commented one is not, and an `ended()` of
    // another type is no write of the book unless its file reaches the book.
    def "the detector finds a seeded write and leaves a commented one alone: #line"() {
        expect:
        ((RepoSourceTree.codeOnly(line) =~ shape).find() && (RepoSourceTree.codeOnly(line) =~ reach).find()) == found

        where:
        line | shape | reach || found
        'git.epochs().ended(ref.id());' | /\.ended\s*\(/ | REACHES_BOOK || true
        '// git.epochs().ended(ref.id());' | /\.ended\s*\(/ | REACHES_BOOK || false
        'return switch (stdout.ended()) {' | /\.ended\s*\(/ | REACHES_BOOK || false
        'ClaimEpochBook book; book.ended(id);' | /\.ended\s*\(/ | REACHES_BOOK || true
        'book.issued(ref.id(), epoch);' | /\.issued\s*\(/ | /./ || true
        'private final ClaimEpochBook b = new ClaimEpochBook();' | /\bnew\s+ClaimEpochBook\s*\(/ | /./ || true
    }
}
