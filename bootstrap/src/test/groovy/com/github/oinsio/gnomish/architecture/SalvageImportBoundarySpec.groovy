package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Specification

/**
 * Design D21 of harden-verification-integrity, the single-owner row "Salvage import": a box's
 * salvage reaches the task branch only as the commit the factory writes from the box's content —
 * the three-way merge in the factory clone, landed through the pair's owner {@code PairCommitWrite} by {@code
 * SalvageImport}. Before it, {@code EnvironmentSalvage} submitted the box's own commit to the harvest
 * admission under {@code AdmissionRule.salvage()}, which refused every box behind the register as a
 * history rewrite.
 *
 * <p>Three shapes, over every module's production sources, comments stripped: {@code merge-tree} is
 * spelled in one file, {@code SalvageMerge}; {@code EnvironmentSalvage} names neither {@code
 * HarvestAdmission} nor {@code AdmissionRule}; and no salvage admission rule exists. Each named file
 * is asserted reached, so a moved file fails instead of widening the gate.
 *
 * <p>FR17, NFR-R6 of harden-verification-integrity.
 */
class SalvageImportBoundarySpec extends Specification {

    private static final String GIT = 'adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git/'

    private static final String MERGE = GIT + 'SalvageMerge.java'

    private static final String SALVAGE = GIT + 'EnvironmentSalvage.java'

    private static final String RULE = GIT + 'AdmissionRule.java'

    def "FR17: merge-tree is spelled in one production file, the salvage merge"() {
        given:
        def sources = RepoSourceTree.productionSources()

        expect: 'the scan reached every module, the owner among them'
        sources.size() > RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        sources.any { RepoSourceTree.relative(it) == MERGE }

        when:
        def spellers = sources.findAll {
            RepoSourceTree.code(it).contains('"merge-tree"')
        }
        .collect { RepoSourceTree.relative(it) }

        then:
        spellers == [MERGE]
    }

    def "FR17: the container salvage names no admission, and no salvage admission rule exists"() {
        given:
        def files = RepoSourceTree.productionSources { String path ->
            path in [SALVAGE, RULE]
        }
        def code = files.collectEntries {
            [(RepoSourceTree.relative(it)): RepoSourceTree.code(it)]
        }

        expect: 'both files were reached'
        code.keySet() == [SALVAGE, RULE] as Set

        and:
        !(code[SALVAGE] =~ /\bHarvestAdmission\b|\bAdmissionRule\b/)
        !(code[RULE] =~ /\bsalvage\s*\(/)
    }
}
