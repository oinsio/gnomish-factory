package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Shared
import spock.lang.Specification

/**
 * FR5, design D7, D12 of add-decision-arbiter; FR14, design D17, D23 of model-task-run-aggregate: a
 * decided arbiter consult is applied as the event "arbiter decided" through the lifecycle port
 * ({@code LifecycleEvents}) the run's assembly was attached with {@code RunAssembly.withDecisionLog}.
 * A run on a task branch attaches its repository, which is that port; the in-place run attaches the
 * task run it keeps in memory ({@code InMemoryLifecycleEvents}). An assembly that attached none
 * refuses a decision ({@code DecisionLog.unattached()}), so a forgotten attachment ends the run
 * instead of continuing it on a decision no medium records, but only when an arbiter decides. Every
 * branch-mode run is made one by attaching its medium — {@code withHostGitPush} on the host, {@code
 * withSandbox} in a box — so a production file that attaches a medium attaches the decision log too.
 *
 * <p>A whole-tree text scan of the production Java, comments stripped, that asserts it reached the
 * five branch-mode run assemblies of today and the in-place drive. The two take runs announce a
 * decision through the claimed task's advisory note (FR8, D9); the others have no tracker and
 * announce nothing.
 */
class DecisionLogWiringSpec extends Specification {

    private static final String APP = 'application/src/main/java/com/github/oinsio/gnomish/app/'
    private static final String BOOT = 'bootstrap/src/main/java/com/github/oinsio/gnomish/app/'
    private static final List<String> BRANCH_RUNS = [
        APP + 'ContainerTerminalDrive.java',
        APP + 'GitModeRunner.java',
        APP + 'GitResumeContinuation.java',
        APP + 'TakeContainerEngineExecution.java',
        APP + 'TakeEngineExecution.java',
    ]

    /** The tracker-driven runs: each announces an arbiter's decision on the claimed task (D9). */
    private static final List<String> TAKE_RUNS = [
        APP + 'TakeContainerEngineExecution.java',
        APP + 'TakeEngineExecution.java',
    ]

    @Shared
    List<File> sources = RepoSourceTree.productionSources()

    // FR5, D7: every assembly that attaches a branch medium attaches the decision log beside it
    def "FR5: every production file attaching a branch medium attaches the decision log, the five known ones reached"() {
        when:
        def attaching = sources.findAll {
            it.name.endsWith('.java')
        }.findAll {
            def code = RepoSourceTree.code(it)
            code.contains('.withHostGitPush(') || code.contains('.withSandbox(')
        }

        then: 'the scan reached the tree and found exactly the branch-mode runs'
        sources.size() >= RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        attaching.collect { RepoSourceTree.relative(it) }.sort() == BRANCH_RUNS

        and: 'each attaches the decision log as many times as it attaches a medium'
        attaching.every {
            def code = RepoSourceTree.code(it)
            code.count('.withDecisionLog(') == code.count('.withHostGitPush(') + code.count('.withSandbox(')
        }
    }

    // FR8, D9: a take run announces through the claimed task's advisory note; a run has no tracker and announces nothing
    def "FR8: the take runs attach the tracker's advisory note, the other branch-mode runs announce nothing"() {
        when:
        def code = BRANCH_RUNS.collectEntries { path ->
            [(path): RepoSourceTree.code(sources.find {
                    RepoSourceTree.relative(it) == path
                })]
        }

        then: 'every branch-mode run was reached'
        code.size() == BRANCH_RUNS.size()
        code.values().every { it != null }

        and: 'each take run builds the advisory note over the claimed task, and no other run does'
        code.findAll { path, text ->
            text.contains('new TrackerAdvisoryNote(')
        }.keySet().sort() == TAKE_RUNS

        and: 'every other branch-mode run attaches the run\'s announcement, which posts nothing'
        (BRANCH_RUNS - TAKE_RUNS).every {
            code[it].contains('AdvisoryNote.NONE')
        }

        and: 'the advisory note is built nowhere else in production but by the take\'s pickup re-drive'
        sources.findAll {
            it.name.endsWith('.java') && RepoSourceTree.code(it).contains('new TrackerAdvisoryNote(')
        }
        .collect {
            RepoSourceTree.relative(it)
        }.sort() == (TAKE_RUNS + [
            APP + 'AnsweredTipRedrive.java'
        ]).sort()
    }

    // D23 of model-task-run-aggregate: the port is the lifecycle role, and the in-place run attaches its run in memory
    def "D23: withDecisionLog takes the lifecycle port, and the in-place drive attaches its task run in memory"() {
        when:
        def code = [
            APP + 'RunAssembly.java',
            BOOT + 'ManualRunAssembly.java',
            BOOT + 'ManualRunDrive.java'
        ].collectEntries { path ->
            [(path): RepoSourceTree.code(sources.find {
                    RepoSourceTree.relative(it) == path
                })]
        }

        then: 'each file was reached'
        code.values().every { it != null }

        and: 'both declarations of the attachment take the lifecycle port, not a repository'
        code[APP + 'RunAssembly.java'].contains('withDecisionLog(LifecycleEvents events, AdvisoryNote note)')
        code[BOOT + 'ManualRunAssembly.java'].contains('withDecisionLog(LifecycleEvents events, AdvisoryNote note)')

        and: 'the in-place drive attaches the in-memory lifecycle events, announcing nothing'
        code[BOOT + 'ManualRunDrive.java'].contains('.withDecisionLog(')
        code[BOOT + 'ManualRunDrive.java'].contains('new InMemoryLifecycleEvents(')
        code[BOOT + 'ManualRunDrive.java'].contains('AdvisoryNote.NONE')
    }
}
