package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import java.util.regex.Pattern
import spock.lang.Specification

/**
 * FR7, M2 of fix-torn-pair-read (design D6): the branch of a task and its register move together, so a
 * file that reads one and then the other can see half of a move. {@code FactoryRegisterRead} reads both
 * in one git process. A separate lookup looks harmless on its own, so every production file that names
 * the local head of a task branch or its register is listed here with what it does with the name. A new
 * file fails the build, and its author either takes the pair from the one reading or adds a row that a
 * reviewer reads.
 *
 * <p>The scan looks for the two owners of the names. A name spelled by hand is held by {@code
 * TaskBranchRefsGateSpec} for the branch and by {@code FactoryRegisterOwnerSpec} for the register.
 * The scan does not see a name that arrives as a value ({@code BranchLocation.Local}), nor the branch
 * read through the {@code HEAD} of its worktree. How one ref is read is held by {@code
 * RefReadBoundarySpec}.
 *
 * <p>Comments are stripped, and each list is compared for equality, so a row whose file no longer names
 * the ref fails too.
 */
class PairReadBoundarySpec extends Specification {

    private static final String GIT = 'adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git/'

    /**
     * {@code TaskBranchRefs.head}, called, passed as a method reference or imported statically, and the
     * prefix every task head begins with.
     */
    private static final Pattern HEAD = ~/\bTaskBranchRefs\s*(?:\.|::)\s*(?:head\b|HEAD_NAMESPACE\b|\*)/

    /** {@code FactoryRegisterRefs.of} in the same forms, and the refspec that writes the register itself. */
    private static final Pattern REGISTER = ~/\bFactoryRegisterRefs\s*(?:\.|::)\s*(?:of\b|fetchedInPlace\b|\*)/

    /** Every file that names the local head of a task branch: {@code refs/heads/gnomish/<task>}. */
    private static final Map<String, String> HEAD_NAMERS = [
        'bootstrap/src/main/java/com/github/oinsio/gnomish/app/ContainerTipReader.java':
        'localTip reads the head alone, to ask whether origin holds it, and the push that may follow reads the'
        + ' pair itself; recordedIdentities gives the name to the one reading of the pair',
        (GIT + 'ClosingPush.java'): 'gives the name to the one reading of the pair, and pushes the ids it answered',
        (GIT + 'FactoryRegister.java'): 'writes the head in ref transactions, each under the value its caller read,'
        + ' or under its absence when it creates the head',
        (GIT + 'GitObjectsTaskRepository.java'): 'asks only whether the head exists before it creates the task; the'
        + ' creation expects both refs absent in its own transaction',
        (GIT + 'GitOperatorAdmission.java'): 'names both refs in the refusal the operator reads, and resolves neither',
        (GIT + 'HarvestAdmission.java'): 'gives the name to the one reading of the pair, and judges and moves by it',
        (GIT + 'HostBranchProbe.java'): 'compares the name with the one the HEAD of the worktree holds, and never'
        + ' resolves it',
        (GIT + 'LocalBranchTip.java'): 'reads the head alone, for the delivery checks that compare it with the branch'
        + ' at origin; the push that may follow reads the pair itself',
        (GIT + 'PairCommitWrite.java'): 'writes the head in the transaction that moves the register, under the'
        + ' reading its caller made',
        (GIT + 'ParkDeliveryNotes.java'): 'prints both refs in the commands the operator runs, and resolves neither',
        (GIT + 'RemoteBranchTip.java'): 'asks origin for the ref by git ls-remote; the ref of the clone is not read',
        (GIT + 'ReplicaPairReconciler.java'): 'asks whether the head exists, then gives the name to the one reading'
        + ' of the pair; every tip it decides on comes from that reading',
        (GIT + 'RoundTokenMint.java'): 'reads the head alone as a round opens, because the commit is the identity of'
        + ' the round; the register is not asked',
        (GIT + 'TaskBranchAdoption.java'): 'names the head in log lines and in the failure message; the head is'
        + ' created at the observed tip',
        (GIT + 'TaskBranchCreator.java'): 'asks only whether the head exists, to explain a refused git branch',
        (GIT + 'TaskBranchLister.java'): 'lists the heads by their prefix, then gives each name to the one reading of'
        + ' its pair',
        (GIT + 'TaskBranchLocator.java'): 'asks only whether the head exists, and answers with its name; the reader of'
        + ' that location reads the pair',
        (GIT + 'TaskWorktreeManager.java'): 'asks only whether the head exists before git worktree add',
        (GIT + 'WriteReading.java'): 'gives the name to the one reading of the pair a write begins with: a lifecycle'
        + ' write, a host round commit, a host snapshot and a host salvage take it before they read the register,'
        + ' and the import of a salvage out of a box takes it once in each pass',
    ]

    /** Every file that names the register of a task: {@code refs/gnomish-factory/<task>}. */
    private static final Map<String, String> REGISTER_NAMERS = [
        (GIT + 'ClosingPush.java'): 'names the register as the destination of the push; the id sent comes from the'
        + ' one reading of the pair',
        (GIT + 'FactoryRegister.java'): 'writes the register in ref transactions, or holds it still in them, under the'
        + ' value its caller read; it also takes the name of the fetched copy from here, to delete that copy',
        (GIT + 'FactoryRegisterRead.java'): 'the one reading of the pair, and the read of the register alone',
        (GIT + 'GitOperatorAdmission.java'): 'names both refs in the refusal the operator reads, and resolves neither',
        (GIT + 'OriginRegisterArms.java'): 'names the register in the update it hands to the ref transaction, under'
        + ' the value the reading of the pair gave',
        (GIT + 'PairCommitWrite.java'): 'writes the register in the transaction that moves the head, under the'
        + ' reading its caller made',
        (GIT + 'PairRelation.java'): 'names the register that is missing in the answer "no register", after the'
        + ' reading of the pair; it resolves nothing by the name',
        (GIT + 'ParkDeliveryNotes.java'): 'prints both refs in the commands the operator runs, and resolves neither',
        (GIT + 'TouchpointFetch.java'): 'names the register for the fetch from origin, which writes it only in a clone'
        + ' that held no head, and finds its line in the report of git; the ref is never read back',
        'test-fixtures/src/main/groovy/com/github/oinsio/gnomish/adapter/git/RegisteredBranchFixture.groovy':
        'a fixture of the specs: sets the register to the branch a spec built by hand',
    ]

    // Scenario: git/git-task-persistence / A new resolver of the task head fails the build
    def "FR7: only the listed files name #ref"() {
        given:
        def sources = RepoSourceTree.productionSources()

        expect: 'the scan reached every module'
        sources.size() > RepoSourceTree.KNOWN_PRODUCTION_SOURCES

        and: 'the files that spell the name are the listed ones'
        SourceSpelling.spellers(sources, spelling) == listed.keySet()

        where:
        ref | spelling | listed
        'the local head of a task branch' | HEAD | HEAD_NAMERS
        'the register of a task' | REGISTER | REGISTER_NAMERS
    }

    // Over a clean tree a broken detector looks like a clean tree, so the detector is shown what it must find.
    def "the detector tells a use of the name from its neighbours: #source"() {
        expect:
        SourceSpelling.spells(source, spelling) == detected

        where:
        source | spelling || detected
        'refs.id(repo, TaskBranchRefs.head(taskId));' | HEAD || true
        'refs.id(repo, TaskBranchRefs\n    .head(taskId));' | HEAD || true
        'ids.map(TaskBranchRefs::head)' | HEAD || true
        'import static com.github.oinsio.gnomish.adapter.git.TaskBranchRefs.head;' | HEAD || true
        'import static com.github.oinsio.gnomish.adapter.git.TaskBranchRefs.*;' | HEAD || true
        'String prefix = TaskBranchRefs.HEAD_NAMESPACE;' | HEAD || true
        'import com.github.oinsio.gnomish.adapter.git.TaskBranchRefs;' | HEAD || false
        'refs.id(repo, TaskBranchRefs.tracking(taskId));' | HEAD || false
        '/** Reads {@link TaskBranchRefs.head(String)}. */ int x;' | HEAD || false
        'refs.commit(repo, FactoryRegisterRefs.of(taskId).name());' | REGISTER || true
        'ids.map(FactoryRegisterRefs::of)' | REGISTER || true
        'import static com.github.oinsio.gnomish.adapter.git.FactoryRegisterRefs.of;' | REGISTER || true
        'Refspec spec = FactoryRegisterRefs.fetchedInPlace(taskId);' | REGISTER || true
        'Refspec spec = FactoryRegisterRefs.fetchedTracking(taskId);' | REGISTER || false
        'String held = FactoryRegisterRefs.quarantine(taskId).name();' | REGISTER || false
        '// FactoryRegisterRefs.of(taskId)' | REGISTER || false
    }
}
