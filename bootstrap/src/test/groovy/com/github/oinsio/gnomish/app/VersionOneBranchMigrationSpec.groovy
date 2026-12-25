package com.github.oinsio.gnomish.app

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.oinsio.gnomish.app.branch.BranchQuarantineReport
import com.github.oinsio.gnomish.app.port.git.UnsupportedStateFileVersionException
import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.testfixtures.logging.AllowsUnexpectedLogEvents

/**
 * The move from release 0.1.0 (FR13, NFR-R2, UX2 of model-task-run-aggregate, design D3 and D15),
 * through the real {@code take} and {@code status} on a real bare origin, over a branch of
 * version 1 built from the state files a 0.1.0 runner wrote. A task in flight parks once with the
 * diagnosis that names the file and the version, and the restart steps of
 * {@code docs/releases/v0.2.0.md}, read from the notes and run as written, start it again at its
 * first stage in visit 1. A task delivered under 0.1.0 stays {@code Delivered}. What
 * {@code status} and {@code usage} print for such branches, and what a pickup and {@code run
 * --resume} of a delivered one do, are in {@link VersionOneBranchInspectionSpec}.
 */
class VersionOneBranchMigrationSpec extends VersionOneBranchSpecBase {

    // Scenario: git/git-task-persistence / A branch of release 0.1.0 is refused by its version
    @AllowsUnexpectedLogEvents(reason = 'the quarantine park logs its ERROR and the unreadable recorded state its WARN, both pinned by the take specs')
    def "NFR-R2: a pickup of a version 1 branch (#fixture) parks the task once with the diagnosis and runs no round"() {
        given: 'a task in flight under 0.1.0'
        def tip = inFlightVersionOneBranch(fixture)
        def before = refs()

        when:
        def exit = take('instance-a')

        then: 'the branch classifies by its version, and the task parks for a human with that diagnosis'
        shapeAt(tip) == new BranchShape.UnsupportedVersion('task.json', 1, 2)
        exit == 13
        thread().size() == 2
        thread()[1].startsWith('PARK: parked (INFRA): Branch quarantined: the task branch for PROJ-1 classifies as ' + DIAGNOSIS + ',')

        and: 'no round ran and no commit landed, in the clone or at origin'
        refs() == before

        when: 'another pickup comes for the parked task'
        def again = take('instance-b')

        then: 'it is skipped: the task parked once, not once per pickup'
        again == 15
        thread().size() == 2
        refs() == before

        where:
        fixture << ['mid-visit', 'after-pass']
    }

    def "FR13: the release notes quote the diagnosis, both park comments and the refusal of usage as the code writes them"() {
        given: 'the section of the notes, its line breaks read as spaces'
        def notes = releaseNotesSection().replaceAll(/\s+/, ' ')

        expect:
        notes.contains('`' + DIAGNOSIS + '`')
        notes.contains('`Branch quarantined: the task branch for <task> classifies as ' + DIAGNOSIS + '`')
        notes.contains('`' + new UnsupportedStateFileVersionException('task.json', 1, 2).message + '`')
        def delivered = BranchQuarantineReport.ofDelivered('<task>', new BranchShape.UnsupportedVersion('task.json', 1, 2), AbortFacts.none())
        notes.contains('`' + delivered.substring(0, delivered.indexOf(', so the factory')) + '`')
    }

    // Scenario: git/git-task-persistence / The steps of the release notes restart a refused task
    @AllowsUnexpectedLogEvents(reason = 'the quarantine park and the escalation of the restarted round log lines the take specs pin')
    def "UX2: the restart steps of the release notes start a refused task again at its first stage in visit 1"() {
        given: 'a task of 0.1.0 that a pickup parked on its version'
        def old = inFlightVersionOneBranch('mid-visit')
        assert take('instance-a') == 13

        when: 'the operator applies the steps of the notes as written, and moves the task back to ready'
        applyReleaseNotesRestart('PROJ-1')
        harness.returnToReady(REF)

        and: 'a pickup claims it'
        def exit = take('instance-b')

        then: 'the round of the first stage ran: the stage fails its one attempt and escalates'
        exit == 10

        and: 'the branch is a new one of version 2, which the old commit is not part of'
        gitExitCode(projectDir, 'merge-base', '--is-ancestor', old, BRANCH) != 0
        def task = new ObjectMapper().readValue(gitOutput(projectDir, 'show', "${REGISTER}:.gnomish-task/task.json"), Map)
        def state = new ObjectMapper().readValue(gitOutput(projectDir, 'show', "${REGISTER}:.gnomish-task/state.json"), Map)
        task.version == 2
        state.version == 2

        and: 'the task stands at its first stage in visit 1, and its one round ran in that visit'
        state.position == [type: 'atStage', stage: 'build']
        state.visit.number == 1
        state.visit.openedBy == 'started'
        state.attempts.collect { [it.stage, it.visit] } == [['build', 1]]
    }

    // Scenario: git/git-task-persistence / A delivered branch of release 0.1.0 stays Delivered
    @AllowsUnexpectedLogEvents(reason = 'the quarantine park logs its ERROR, pinned by TakeQuarantineParkSpec')
    def "UX2: status and a pickup read a branch delivered under 0.1.0 as Delivered, and no commit lands"() {
        given: 'a task delivered under 0.1.0, its register on the cleanup commit'
        def cleanup = deliveredVersionOneBranch().last()
        def before = refs()

        expect: 'the shape is Delivered, in the list and for the task, and status refuses nothing'
        shapeAt(cleanup) == new BranchShape.Delivered()
        with(inspect('status')) {
            exit == 0
            printed.readLines()[1].split(/\s{2,}/) as List == [
                'PROJ-1',
                'Delivered',
                '-',
                '0',
                '-'
            ]
        }
        with(inspect('status', 'PROJ-1')) {
            exit == 0
            printed == 'Task: PROJ-1\nShape: Delivered\n'
        }

        when: 'a pickup claims the task, whose finish never reached the tracker'
        def exit = take('instance-a')

        then: 'the pickup routes it as Delivered, and parks it on the record behind the tip (VersionOneBranchInspectionSpec)'
        exit == 13
        thread()[1].startsWith('PARK: parked (INFRA): Delivered task not finished: ')

        and: 'no commit lands, and the shape is still Delivered'
        refs() == before
        shapeAt(cleanup) == new BranchShape.Delivered()
    }
}
