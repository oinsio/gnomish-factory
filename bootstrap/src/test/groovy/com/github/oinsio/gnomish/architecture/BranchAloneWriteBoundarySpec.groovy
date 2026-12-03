package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Specification

/**
 * Design D23 of harden-verification-integrity, the single-owner row "The pair's writes": every write
 * of a task branch and its register is built by one owner — the ref transactions in {@code
 * FactoryRegister}, the bare-object commits in {@code PairCommitWrite} — and the branch moves without
 * its register in two named places only: the mid-round admission ({@code FactoryRegister.advance},
 * from {@code HarvestAdmission}) and the creation of an absent head ({@code createHead}, from {@code
 * TaskBranchAdoption}; the host's creation of a new task's branch, {@code git branch} in {@code
 * TaskBranchCreator}). {@code adopt}, the replica reconciler's move to origin's line, is pinned to its
 * one caller beside them — and with it the retreat from a foreign range origin no longer holds (design
 * D28 rule 3): {@code ForeignRangeRetreat} decides, and the reconciler moves the pair through {@code
 * adopt}; the decision holds no writer of its own. That a register moves only with a reading and a judgement is held by the
 * parameter types, not by this scan.
 *
 * <p>Every source is read with comments stripped; each named file is asserted reached, so a moved file
 * fails instead of widening the gate.
 *
 * <p>FR19 of harden-verification-integrity.
 */
class BranchAloneWriteBoundarySpec extends Specification {

    private static final String GIT = 'adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git/'

    private static final String OBJECTS = 'gitobjects/src/main/java/com/github/oinsio/gnomish/gitobjects/'

    // Scenario: git/git-task-persistence / The branch moves alone in two named places
    def "FR19: one file builds every ref transaction over a task branch, and one every commit request"() {
        given:
        def sources = RepoSourceTree.productionSources()

        expect: 'the scan reached every module, both owners among them'
        sources.size() > RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        [
            GIT + 'FactoryRegister.java',
            GIT + 'PairCommitWrite.java'
        ].every { owner ->
            sources.any { RepoSourceTree.relative(it) == owner }
        }

        and:
        spellers(sources, 'new RefTransaction(') == [GIT + 'FactoryRegister.java'] as Set
        // CommitRequest re-makes itself in its own wither (onTree); the test fixture builds history on
        // refs that are no task branch (a base, a law commit), its companion ref named by no reader.
        spellers(sources, 'new CommitRequest(') == [
            GIT + 'PairCommitWrite.java',
            OBJECTS + 'CommitRequest.java',
            'test-fixtures/src/main/groovy/com/github/oinsio/gnomish/gitobjects/FixtureCommits.groovy'
        ] as Set
    }

    // Scenario: git/git-task-persistence / The branch moves alone in two named places
    def "FR19: the branch moves alone only at the mid-round admission and at the creation of an absent head"() {
        given: 'the holders of the pair owner, the only files that can call its methods'
        def holders = RepoSourceTree.productionSources().findAll {
            RepoSourceTree.code(it).contains('new FactoryRegister(')
        }.collectEntries {
            [(RepoSourceTree.relative(it) - GIT): RepoSourceTree.code(it)]
        }

        expect: 'the five holders were reached — the touchpoint fetch for the deletion of a fetched register copy'
        holders.keySet() == [
            'HarvestAdmission.java',
            'ReplicaPairReconciler.java',
            'TaskBranchAdoption.java',
            'TouchpointFetch.java',
            'WorktreeClosingCommit.java'
        ] as Set

        and: 'one production caller each of advance, adopt and createHead'
        callers(holders, 'advance') == ['HarvestAdmission.java'] as Set
        callers(holders, 'adopt') == ['ReplicaPairReconciler.java'] as Set
        callers(holders, 'createHead') == ['TaskBranchAdoption.java'] as Set

        and: "the foreign range's retreat (D28 rule 3) is a decision: its move is the reconciler's adopt"
        def retreat = RepoSourceTree.productionSources().find {
            RepoSourceTree.relative(it) == GIT + 'ForeignRangeRetreat.java'
        }
        retreat != null
        [
            'new FactoryRegister(',
            'RefTransaction',
            '"update-ref"'
        ].every {
            !RepoSourceTree.code(retreat).contains(it)
        }

        and: "the host's creation of a new task's branch is the one `git branch`"
        spellers(RepoSourceTree.productionSources(), 'runner.run(cloneDir, "branch",') ==
                [
                    GIT + 'TaskBranchCreator.java'
                ] as Set
    }

    private static Set<String> spellers(List<File> sources, String token) {
        sources.findAll { RepoSourceTree.code(it).contains(token) }
        .collect { RepoSourceTree.relative(it) }
        .toSet()
    }

    private static Set<String> callers(Map<String, String> holders, String method) {
        holders.findAll {
            it.value =~ /\bregister\s*\.\s*${method}\s*\(/
        }.keySet()
    }
}
