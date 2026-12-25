package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Specification

/**
 * Design D24 of harden-verification-integrity, the single-owner row "Origin's observation": a
 * remote-tracking ref is a copy with no date — a plain {@code git fetch} moves the tracking branch
 * and never the tracking register, and a failed touchpoint fetch leaves both where they were — so a
 * decision that writes a task's branch or register takes the {@code OriginObservation} the
 * touchpoint fetch produced, never a read of the two tracking names. That the writers take the
 * observation is held by their parameter types ({@code FactoryRegister.adopt}, {@code
 * BranchLocation.RemoteTracking}); this scan pins where the two tracking names are still resolved,
 * each file with its reason.
 *
 * <p>Every source is read with comments stripped; the allowlist is compared for equality, so each
 * listed file is asserted reached and a new resolver fails the build instead of widening the gate.
 *
 * <p>FR20 of harden-verification-integrity.
 */
class OriginObservationBoundarySpec extends Specification {

    private static final String GIT = 'adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git/'

    /** The task branch's tracking name: {@code refs/remotes/origin/gnomish/<task>}. */
    private static final Map<String, String> BRANCH_TRACKING = [
        (GIT + 'TouchpointFetch.java') : "the fetch's destination, never read back",
        (GIT + 'UndeliveredFetchClassifier.java'): 'names the location it answers; a present ref after a failed fetch is answered'
        + ' unobserved, which every write path refuses',
        (GIT + 'TaskBranchAdoption.java'): 'names the ref in the adoption\'s log line and failure message; the head is'
        + ' created at the observed tip',
        (GIT + 'TaskBranchLister.java') : "the `list` overview and the janitor's enumeration of tasks to visit, display"
        + ' only: the janitor decides on a task after its own touchpoint locate',
    ]

    /** The register's tracking copy: {@code refs/remotes/origin/gnomish-factory/<task>}. */
    private static final Map<String, String> REGISTER_TRACKING = [
        ('gittransfer/src/main/java/com/github/oinsio/gnomish/gittransfer/RegisterRef.java'): 'the spelling itself',
        (GIT + 'FactoryRegisterRefs.java'): "the reconcile fetch's refspec destination",
        (GIT + 'TouchpointFetch.java') : "the fetch's destination, never read back",
        (GIT + 'FactoryRegister.java') : 'deletes the copy when origin answered that it carries no register,'
        + ' the touchpoint fetch\'s own step',
    ]

    def "FR20: the two tracking names are resolved only in the files the sweep allowlists"() {
        given:
        def sources = RepoSourceTree.productionSources()

        expect: 'the scan reached every module'
        sources.size() > RepoSourceTree.KNOWN_PRODUCTION_SOURCES

        and: 'the task branch\'s tracking name'
        spellers(sources, ~/TaskBranchRefs\s*\.\s*(tracking\s*\(|TRACKING_NAMESPACE)/) == BRANCH_TRACKING.keySet()

        and: 'the register\'s tracking copy'
        spellers(sources, ~/\btrackingName\s*\(\s*\)/) == REGISTER_TRACKING.keySet()
    }

    private static Set<String> spellers(List<File> sources, java.util.regex.Pattern token) {
        sources.findAll { RepoSourceTree.code(it) =~ token }
        .collect { RepoSourceTree.relative(it) }
        .toSet()
    }
}
