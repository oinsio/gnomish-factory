package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Specification

/**
 * FR23 of harden-verification-integrity (design D28 rule 2; the single-owner row "The foreign
 * range"): every production file that runs the resume-start touchpoint — {@code
 * reconcileRemote(..., "resume-start")}, the push of a resume — calls the foreign-range gate, and
 * calls it before that push, so no resume reaches a push or a write over a range above a register
 * that awaits a human. The terminal-boundary touchpoint ({@code GitOutcomeRecorder}) runs after a
 * resume's own gate and needs none.
 *
 * <p>Comments are stripped ({@link RepoSourceTree#code}); the scan is asserted to reach the three
 * known resume sites, so a moved site fails instead of widening the gate.
 */
class ForeignRangeGateBoundarySpec extends Specification {

    private static final String APP = 'application/src/main/java/com/github/oinsio/gnomish/app/'

    /** The resume-start sites, each with the resume it starts. */
    private static final Map<String, String> RESUME_SITES = [
        (APP + 'TakeResumeBootstrap.java'): 'host take --resume and run --resume',
        (APP + 'TakeContainerResumeBootstrap.java'): 'container take --resume',
        (APP + 'ContainerResumeRunner.java'): 'container run --resume',
    ]

    private static final String GATE = 'ForeignRangeGate.afterReconcile('

    def "FR23: every resume-start touchpoint calls the foreign-range gate before its push"() {
        given: 'every production source, comments stripped'
        def sources = RepoSourceTree.productionSources()
        assert sources.size() >= RepoSourceTree.KNOWN_PRODUCTION_SOURCES

        when: 'the files that run the resume-start touchpoint are collected'
        def sites = sources.findAll {
            resumeStart(RepoSourceTree.code(it)) >= 0
        }.collectEntries {
            [(RepoSourceTree.relative(it)): RepoSourceTree.code(it)]
        }

        then: 'the scan reached exactly the three known sites'
        sites.keySet().sort() == RESUME_SITES.keySet().sort()

        and: 'each calls the gate, ahead of its push'
        sites.findAll { path, code ->
            def gate = code.indexOf(GATE)
            gate < 0 || gate> resumeStart(code)
        }.keySet() == [] as Set
    }

    // The detector is the gate — a seeded spelling must be found, a mention must not
    def "the detector: #shape"() {
        expect:
        (resumeStart(code) >= 0) == detected

        where:
        shape | code || detected
        'the resume-start push' | 'git.branches().reconcileRemote(cloneDir, taskId, "resume-start");' || true
        'a spaced spelling' | 'branches.reconcileRemote( dir, id,  "resume-start" );' || true
        'the terminal-boundary push' | 'git.branches().reconcileRemote(cloneDir, taskId, "terminal-boundary");' || false
        'the port declaration' | 'void reconcileRemote(Path cloneDir, String taskId, String touchpoint);' || false
    }

    private static int resumeStart(String code) {
        def matcher = code =~ /reconcileRemote\s*\([^;]*"resume-start"\s*\)/
        matcher.find() ? matcher.start() : -1
    }
}
