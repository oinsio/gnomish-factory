package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Specification

/**
 * Design D26 of harden-verification-integrity, the single-owner row "The judgement of a range":
 * whoever moves a task's register over a range holds a {@code JudgedRange} made for the pair it read,
 * and the form that judges nothing is named for its exemption, {@code JudgedRange.hostUndefended} —
 * host mode judges no range at the register's move (NG3, NG10). This scan keeps the files that spell
 * it exactly the host closing writers listed below, each with its reason, so a container writer that
 * reached for the exemption fails the build. Comments are stripped, and every listed file is asserted
 * reached.
 *
 * <p>FR18 of harden-verification-integrity.
 */
class HostUndefendedRangeBoundarySpec extends Specification {

    private static final String GIT = 'adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git/'

    /** The files that may spell the exemption, and why. */
    private static final Map<String, String> ALLOWED = [
        'JudgedRange.java' : 'its declaration',
        'GitAttemptPersistence.java': 'the host round close: judged from the round base by HostRoundBoundary, not from the register',
        'WorktreeSnapshot.java' : 'the host round snapshot: judged from the round base by HostRoundBoundary, not from the register',
        'WorktreeSalvage.java' : 'the host salvage of a worktree: judges nothing (NG3, NG10)',
        'GitTaskRepository.java' : 'the host lifecycle commits and the host cleanup over its clone: judge nothing (NG3, NG10)',
    ]

    def "FR18: hostUndefended is spelled only by the host closing writers it exempts"() {
        given:
        def sources = RepoSourceTree.productionSources()

        expect: 'the scan reached every module, every allowlisted file among them'
        sources.size() > RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        ALLOWED.keySet().every { name ->
            sources.any {
                RepoSourceTree.relative(it) == GIT + name
            }
        }

        when:
        def spellers = sources.findAll {
            RepoSourceTree.code(it) =~ /\bhostUndefended\b/
        }
        .collect { RepoSourceTree.relative(it) }
        .toSet()

        then:
        spellers == ALLOWED.keySet().collect { GIT + it }.toSet()
    }
}
