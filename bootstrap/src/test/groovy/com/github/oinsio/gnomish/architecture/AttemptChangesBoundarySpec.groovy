package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Specification

/**
 * Design D2 as amended 2026-12-04 and D8 of harden-verification-integrity, the single-owner rows "Task
 * base read" and {@code AttemptChangesSource}: what an attempt changed has one producer per run.
 *
 * <p>Over every module's production sources, comments stripped: the {@code gitobjects} change listing
 * has one production caller, the git attempt-changes source; the source is built over a cell in one
 * file, the run's assembly ({@code ExecutorAdapterSelector.stageRounds}), from the clone a medium
 * hands, and only the two media hand one; the task base read has its two callers, the usage walk and
 * the source; and {@code baseCommit()} is read only by the files listed below, each for the duty
 * named beside it — the base read is the one of them that turns the base into a range, so a new
 * reader fails here until its duty is argued. Every named file is asserted reached, so a moved file
 * fails instead of widening the gate.
 *
 * <p>FR3, FR4, NFR-R2 of harden-verification-integrity.
 */
class AttemptChangesBoundarySpec extends Specification {

    private static final String GIT = 'adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git/'

    private static final String APP = 'application/src/main/java/com/github/oinsio/gnomish/app/'

    private static final String SOURCE = GIT + 'GitAttemptChanges.java'

    private static final String CHECK = 'adapters/src/main/java/com/github/oinsio/gnomish/adapter/check/'

    private static final String BASE_READ = GIT + 'TaskBase.java'

    private static final String SELECTOR = 'bootstrap/src/main/java/com/github/oinsio/gnomish/app/ExecutorAdapterSelector.java'

    /** Every production reader of {@code baseCommit()}, with its duty: none but the base read builds a range. */
    private static final Map<String, String> BASE_COMMIT_READERS = [
        (BASE_READ) : 'the task base read: the range of the usage walk and the attempt',
        (GIT + 'GitTaskRepository.java') : 'branch creation result, and task.json rewritten with its base kept',
        (GIT + 'GitObjectsTaskRepository.java') : 'task.json rewritten from objects with its base kept',
        (GIT + 'OutcomeClearingTaskJson.java') : 'task.json rewritten on a decision with its base kept',
        (GIT + 'state/TaskJsonMapper.java') : 'the task record mapped from its wire form',
        (APP + 'TakeContainerResumeBootstrap.java') : 'the container resume bootstrap carries the record',
        (APP + 'TakeResumeBootstrap.java') : 'the host resume bootstrap carries the record',
        (APP + 'TakeFreshClaim.java') : 'the fresh claim\'s bootstrap carries the record',
        (APP + 'TakeResumeRunner.java') : 'the law binding of a pinned base on a host resume',
        (APP + 'TakeContainerResumeRunner.java') : 'the law binding of a pinned base on a container resume',
        (APP + 'GitResumeContinuation.java') : 'the law binding of a manual resume',
        (APP + 'ContainerResumeOutcomes.java') : 'the law binding of a container manual resume',
    ]

    private List<String> spelling(List<File> sources, def pattern) {
        sources.findAll {
            (RepoSourceTree.code(it) =~ pattern).find()
        }.collect { RepoSourceTree.relative(it) }.sort()
    }

    def "FR3, FR4, D8: the gitobjects change listing has one production caller, the attempt-changes source"() {
        given:
        def sources = RepoSourceTree.productionSources()

        expect: 'the scan reached every module, the source among them'
        sources.size() > RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        sources.any { RepoSourceTree.relative(it) == SOURCE }

        and:
        spelling(sources, /\.listChanges\s*\(/) == [SOURCE]
    }

    // FR3, FR4, D8 (tasks 7.3, 7.4): the listing is read by the consumers the D8 row names and no one
    //     else — the diff-scope built-in, and the verdict request assembly through the one holder of the
    //     source and the matcher, whose step from a listing to its protected changes both readers take
    def "FR3, FR4, D8: the attempt's listing is produced by the source and read only by diff-scope and the protected-changes step"() {
        given:
        def sources = RepoSourceTree.productionSources()

        expect:
        spelling(sources, /AttemptChanges\s*\.\s*Listed\b/) == [
            SOURCE,
            CHECK + 'DiffScopeExecutor.java',
            CHECK + 'DiffScopeFindings.java',
            APP + 'port/git/ProtectedAttemptChanges.java'
        ].sort()
    }

    // FR4, D3, D8 (task 7.4): the verdict requests' protected changes are read in one file, from the run's
    //     holder handed to it at the run's assembly — no other production file reads them
    def "FR4, D8: the protected changes of a verdict request are read only by its role input"() {
        given:
        def sources = RepoSourceTree.productionSources()

        expect:
        spelling(sources, /\bRead\s*\.\s*(Known|Unknown)\b/) == [
            APP + 'port/git/ProtectedAttemptChanges.java',
            'bootstrap/src/main/java/com/github/oinsio/gnomish/app/VerdictInput.java'
        ].sort()
    }

    def "FR3, D2 as amended: the source is built over a cell at the run's assembly, from a clone only the two media hand"() {
        given:
        def sources = RepoSourceTree.productionSources()

        expect:
        spelling(sources, /attemptClone\([^)]*\)\s*\.changes\s*\(/) == [SELECTOR]
        spelling(sources, /GitAttemptChanges\s*\.\s*in\s*\(/) ==
                [
                    'bootstrap/src/main/java/com/github/oinsio/gnomish/app/ContainerRunSupport.java',
                    GIT + 'GitHostRounds.java'
                ].sort()
    }

    // FR8, NFR-R1 of add-decision-arbiter (D12 step 5): the decision-commit walk reads its range through it too
    def "FR3, D8: the task base read has three callers, the usage walk, the attempt range and the decision-commit walk"() {
        given:
        def sources = RepoSourceTree.productionSources()

        expect:
        sources.any { RepoSourceTree.relative(it) == BASE_READ }
        spelling(sources, /TaskBase\s*\.\s*read\s*\(/) == [
            GIT + 'TaskHistory.java',
            GIT + 'DecisionCommitWalk.java',
            SOURCE
        ].sort()
    }

    def "FR3, D8: baseCommit() is read only by the listed files, and only the base read builds a range from it"() {
        given:
        def sources = RepoSourceTree.productionSources()

        expect: 'every listed reader is reached'
        BASE_COMMIT_READERS.keySet().every { path ->
            sources.any { RepoSourceTree.relative(it) == path }
        }

        and:
        spelling(sources, /\bbaseCommit\s*\(\s*\)/) == BASE_COMMIT_READERS.keySet().sort()
    }

    def "the detector finds a call and leaves a declaration and a comment alone: #line"() {
        expect:
        (RepoSourceTree.codeOnly(line) =~ /\.listChanges\s*\(/).find() == found

        where:
        line | found
        'return listed(range, objects.listChanges(a, b));' | true
        'public List<TreeChange> listChanges(ObjectId from, ObjectId to) {' | false
        '// objects.listChanges(a, b)' | false
    }
}
