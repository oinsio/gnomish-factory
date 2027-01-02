package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Specification

/**
 * Design D8 of harden-verification-integrity, the single-owner row "Recorded rounds of a task", and
 * D5 as amended 2026-12-05: a tracker report lists the rounds the task branch records, read through
 * {@code TaskStoreGit.usageHistory} and handed to {@code TrackerReport} as {@code RecordedRounds} —
 * never a state's round list, which the state file empties at every advance. {@code
 * StatusReport.build}, the builder over a state's rounds, is therefore called only where no tracker
 * report is made, each file listed with its reason: a new tracker report that reached for it fails
 * the build. Comments are stripped, and every listed file is asserted reached.
 *
 * <p>FR24 of harden-verification-integrity.
 */
class TrackerReportRecordBoundarySpec extends Specification {

    private static final String APP = 'application/src/main/java/com/github/oinsio/gnomish/app/'

    private static final String STATUS = 'application/src/main/java/com/github/oinsio/gnomish/status/'

    /** The files that may build a report from a state's rounds, and why (design D5 as amended). */
    private static final Map<String, String> EXEMPT = [
        (APP + 'RunnerOutcomeLoop.java'): 'the console summary of gnomish run: no tracker publication, follows the round lines the console printed',
        (APP + 'CompletedResume.java') : 'the console summary of a completed gnomish run --resume: no tracker publication',
        (STATUS + 'RecordedTaskReport.java'): 'the gnomish status view of the current stage, over what the registered commit records',
    ]

    def "FR24: StatusReport.build is called only by the console summaries and the status view, never by a tracker report"() {
        given:
        def sources = RepoSourceTree.productionSources()

        expect: 'the scan reached every module, every exempt file among them'
        sources.size() > RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        EXEMPT.keySet().every { path ->
            sources.any { RepoSourceTree.relative(it) == path }
        }

        when:
        // The shared fixtures' reference reports are test code: they build the model the status view
        //     renders, and publish nothing.
        def callers = sources.findAll {
            !RepoSourceTree.relative(it).startsWith('test-fixtures/') && RepoSourceTree.code(it) =~ /\bStatusReport\.build\(/
        }
        .collect { RepoSourceTree.relative(it) }
        .toSet()

        then:
        callers == EXEMPT.keySet()
    }

    def "FR24: the take exits build their reports over the recorded rounds"() {
        given:
        def sources = RepoSourceTree.productionSources()

        expect:
        [
            'TakeFinishReport.java',
            'TakePauseExit.java'
        ].every { name ->
            def exit = sources.find {
                RepoSourceTree.relative(it) == APP + name
            }
            exit != null && RepoSourceTree.code(exit) =~ /\bTrackerReport\.of\(/ && RepoSourceTree.code(exit) =~ /\brounds\.read\(/
        }
    }
}
