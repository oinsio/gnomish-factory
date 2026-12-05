package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Specification

/**
 * FR12, NFR-R3, NFR-C2, design D15 and D18 of harden-verification-integrity (task 3.2; ADR 0021,
 * decisions 5 and 7): the sweep's ownership verdict has one owner, {@code BoxOwnership}. No other
 * production file reads the tenure book's live tenures for a sweep; the sweep in {@code
 * sandbox/docker} lists no tracker of its own; the two sweep entry points that judge tracked objects —
 * the daemon's tick ({@code ServeRuntimeAssembly}) and {@code take}'s start-up pass ({@code
 * TakeCommand}) — are the only constructions; and the remembered listing it replaced is gone: the
 * liveness oracle, the reaper's listing sink and its cache, and the staleness latch the oracle read
 * ({@code staleRefs(}, the task's grep gate).
 *
 * <p>The scan runs over every production source, comments stripped, and asserts it reached the whole
 * tree and every allowlisted file.
 */
class SweepOwnershipBoundarySpec extends Specification {

    private static final String SWEEP = 'application/src/main/java/com/github/oinsio/gnomish/app/sandboxlifecycle/'

    private static final String OWNER = SWEEP + 'BoxOwnership.java'

    private static final String BOOK = 'application/src/main/java/com/github/oinsio/gnomish/app/lease/ClaimEpochBook.java'

    private static final Map<String, List<String>> ALLOWED = [
        // the book's live tenures are read for a sweep by the owner alone, once per pass
        (/\.liveTenures\s*\(/): [OWNER],
        // a pass of the verdict is begun by the owner alone
        (/\bnew\s+TenureOwnershipPass\s*\(/): [OWNER],
        // the two sweep entry points that judge tracked objects; `run` passes SweepOwnership.NONE
        (/\bnew\s+BoxOwnership\s*\(/): [
            'application/src/main/java/com/github/oinsio/gnomish/app/ServeRuntimeAssembly.java',
            'application/src/main/java/com/github/oinsio/gnomish/app/TakeCommand.java',
            // the slot wiring of the same two commands: a box creation that finds too little free
            // space reclaims the command's own leftovers, judged as its sweep judges them (D17)
            'application/src/main/java/com/github/oinsio/gnomish/app/SlotWiringFactory.java',
            // the specs' ownership: the production owner over a spec world's book, never shipped
            'test-fixtures/src/main/groovy/com/github/oinsio/gnomish/app/sandboxlifecycle/OwnershipFixture.groovy'
        ],
        // the remembered listing and the latch it read are deleted (D15)
        (/\bstaleRefs\s*\(/): [],
        (/\bLivenessOracle\b|\bLivenessVerdict\b|\bCachedOpenTaskListing\b|\bOpenTaskListingSink\b|\blistingSink\b/): [],
    ]

    def "D15, D18: only the named files spell #shape"() {
        given: 'every production source, comments stripped'
        def sources = RepoSourceTree.productionSources()
        def relative = sources.collect { RepoSourceTree.relative(it) }
        def spelling = sources.findAll { File file ->
            (RepoSourceTree.code(file) =~ shape).find()
        }.collect { RepoSourceTree.relative(it) }.sort()

        expect: 'the scan reached the whole production tree and every allowlisted file'
        sources.size() > RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        relative.containsAll(allowed + [OWNER, BOOK])

        and: 'only the allowlisted files spell the shape'
        spelling == allowed.sort()

        where:
        shape << ALLOWED.keySet().toList()
        allowed = ALLOWED[shape]
    }

    def "NFR-C2, D15: the sweep in sandbox/docker lists no tracker of its own"() {
        given:
        def sandbox = RepoSourceTree.productionSources().findAll {
            RepoSourceTree.relative(it).startsWith('sandbox/')
        }

        expect: 'the scan reached the sweep and its decision'
        sandbox*.name.containsAll([
            'SandboxLifecycleSweep.java',
            'SandboxLifecycleDecision.java'
        ])

        and:
        sandbox.findAll {
            (RepoSourceTree.code(it) =~ /\blistOpen\s*\(/).find()
        }.isEmpty()
    }

    def "the detector finds a seeded call and leaves a commented one alone: #line"() {
        expect:
        (RepoSourceTree.codeOnly(line) =~ shape).find() == found

        where:
        line | shape || found
        'LiveTenures t = book.liveTenures();' | /\.liveTenures\s*\(/ || true
        '// LiveTenures t = book.liveTenures();' | /\.liveTenures\s*\(/ || false
        'public LiveTenures liveTenures() {' | /\.liveTenures\s*\(/ || false
        'Set<TaskRef> s = memory.staleRefs();' | /\bstaleRefs\s*\(/ || true
        'var o = new BoxOwnership(b, l, i);' | /\bnew\s+BoxOwnership\s*\(/ || true
    }
}
