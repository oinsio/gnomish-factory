package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.branch.BranchQuarantineReport
import com.github.oinsio.gnomish.app.port.git.UnsupportedStateFileVersionException
import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.testfixtures.logging.AllowsUnexpectedLogEvents

/**
 * What the commands print for a branch of release 0.1.0, and what the re-drive of a finish that
 * never reached the tracker and {@code run --resume} do to a delivered branch whose completed record
 * cannot be read (FR13, UX2 of model-task-run-aggregate, design D3 as amended 2026-12-20). Each feature is a sentence of the section "The task branch format is
 * version 2" of {@code docs/releases/v0.2.0.md}, so the notes say what these features prove.
 */
class VersionOneBranchInspectionSpec extends VersionOneBranchSpecBase {

    def "UX2: status names the version 1 branch and refuses with exit 7, and usage refuses with the file and the version and exit 1"() {
        given: 'a task in flight under 0.1.0'
        inFlightVersionOneBranch('mid-visit')

        expect: 'the list shows the shape and the diagnosis'
        with(inspect('status')) {
            exit == 0
            printed.readLines()[1].split(/\s{2,}/) as List == [
                'PROJ-1',
                'UnsupportedVersion',
                '-',
                '0',
                DIAGNOSIS
            ]
        }

        and: 'status of the task prints the diagnosis and exits 7'
        with(inspect('status', 'PROJ-1')) {
            printed == "Task: PROJ-1\nShape: UnsupportedVersion\nDiagnosis: ${DIAGNOSIS}\n".toString()
            exit == 7
        }

        and: 'usage of the task refuses with a line that names the file and the version, and exits 1'
        with(inspect('usage', 'PROJ-1')) {
            printed == ''
            failure instanceof UnsupportedStateFileVersionException
            failure.message == 'task.json: unsupported version 1 (supported: 2)'
            exit == 1
        }
    }

    // Scenario: git/git-task-persistence / A delivered task whose record cannot be read parks once
    @AllowsUnexpectedLogEvents(reason = 'the quarantine park logs its ERROR, pinned by TakeQuarantineParkSpec')
    def "UX2: a pickup of a branch delivered under 0.1.0 whose finish never reached the tracker parks the task once, and counts no abort"() {
        given: 'a task delivered under 0.1.0 whose finish never reached the tracker'
        deliveredVersionOneBranch()
        def before = refs()

        when:
        def exit = take('instance-a')

        then: 'the task parks for a human with the delivered report, and no abort is counted'
        exit == 13
        thread().size() == 2
        thread()[0].startsWith('CLAIM: ')
        thread()[1] == 'PARK: parked (INFRA): ' + BranchQuarantineReport.ofDelivered(
                'PROJ-1', new BranchShape.UnsupportedVersion('task.json', 1, 2), AbortFacts.none())

        and: 'no round ran and no commit landed, and the branch is still Delivered'
        refs() == before
        with(inspect('status', 'PROJ-1')) {
            printed == 'Task: PROJ-1\nShape: Delivered\n'
        }

        when: 'another pickup comes for the parked task'
        def again = take('instance-b')

        then: 'it is skipped: the task parked once, not once per pickup'
        again == 15
        thread().size() == 2
        refs() == before
    }

    // Scenario: git/git-task-persistence / A delivered task whose record cannot be read parks once
    @AllowsUnexpectedLogEvents(reason = 'the quarantine park logs its ERROR, pinned by TakeQuarantineParkSpec')
    def "UX2: a pickup of a delivered branch whose completed state.json does not parse parks the task once with the file named"() {
        given: 'a delivered branch of version 2 whose Completed commit carries a state.json that is not a document'
        deliveredBranch('unparsed-state', { String base ->
            taskFile(2, base, [type: 'completed'])
        }, '{ not json')
        def before = refs()

        when:
        def exit = take('instance-a')

        then: 'the task parks once, with the delivered report naming state.json once'
        exit == 13
        thread().size() == 2
        thread()[1].startsWith('PARK: parked (INFRA): Delivered task not finished: the task branch for PROJ-1 is delivered,' +
                ' and only its finish in the tracker is owed, but the record of its completed commit classifies as corrupt' +
                ' content (state.json: ')
        thread()[1].count('state.json') == 1

        and: 'no commit landed'
        refs() == before
    }

    def "UX2: run --resume of a branch delivered under 0.1.0 refuses with the diagnosis, as status does, and writes nothing"() {
        given: 'a task delivered under 0.1.0'
        deliveredVersionOneBranch()
        def before = refs()
        def out = new ByteArrayOutputStream()
        def runner = new GitResumeRunner(newAssembly(null, new PrintStream(out, true, 'UTF-8')),
                TaskGitFixture.realClaimless(), registeredClone, 'taskId')

        when:
        runner.run(new RunOrder(projectDir, null, pipeline(), false), 'PROJ-1', null)

        then: 'the shape of the record is printed as status prints a tip of that shape, with its exit code'
        def refused = thrown(BranchShapeRefusedException)
        new RunExitCodeMapper().getExitCode(refused) == 7
        out.toString('UTF-8') == "Task: PROJ-1\nShape: UnsupportedVersion\nDiagnosis: ${DIAGNOSIS}\n".toString()

        and: 'nothing was written, and the tracker was not touched'
        refs() == before
        thread().isEmpty()
    }

    /** The one-stage pipeline of the project; a delivered task runs none of it. */
    private static PipelineDefinition pipeline() {
        new PipelineDefinition('1', new AutonomyLimits(3), [
            new StageDefinition('build', 'purpose', [], [], new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'model-x', [:]),
            'instructions.md', [], new AutonomyLimits(3), AdvancementMode.AUTO)
        ])
    }

    def "UX2: usage of a branch delivered under 0.1.0 refuses with the file and the version, and exits 1"() {
        given:
        deliveredVersionOneBranch()

        expect: 'the walk never starts: the task file it reads its range from is refused by its version'
        with(inspect('usage', 'PROJ-1')) {
            printed == ''
            failure instanceof UnsupportedStateFileVersionException
            failure.message == 'task.json: unsupported version 1 (supported: 2)'
            exit == 1
        }
    }
}
