package com.github.oinsio.gnomish.app

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.oinsio.gnomish.adapter.git.FactoryRegisterRefs
import com.github.oinsio.gnomish.adapter.git.PlumbingCommitFixture
import com.github.oinsio.gnomish.adapter.git.SeededCloneFixture
import com.github.oinsio.gnomish.adapter.pipeline.TrackerValidatorStub
import com.github.oinsio.gnomish.app.port.console.fake.ScriptedConsoleIO
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import java.nio.file.Path
import org.springframework.boot.DefaultApplicationArguments
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR13 of fix-torn-pair-read (design D12): {@code gnomish status} on a real clone where the register
 * of one task branch names an object the clone does not hold. The branch is one row that says why it
 * could not be read, the other tasks keep their rows, and the exit code is the listing's own.
 */
class StatusUnreadBranchSpec extends Specification implements SeededCloneFixture, PlumbingCommitFixture {

    @TempDir
    Path tempDir

    String lost

    def setup() {
        setupSeededClone()
        [
            'A-HEALTHY',
            'B-DAMAGED',
            'C-HEALTHY'
        ].each {
            persistRound(it, StartStates.at('implement'))
        }
        lost = loseCommitOf(cloneDir, FactoryRegisterRefs.of('B-DAMAGED').name())
    }

    // Scenario: cli/task-inspection / A branch whose register git refused to read is one row
    def "FR13: status lists the unread branch as one row beside the healthy tasks, and exits 0"() {
        when:
        def (String printed, int exit) = status()

        then: 'a header and one line for each branch'
        def cells = printed.readLines()*.split(/\s{2,}/, 5).collect {
            it as List
        }
        cells.size() == 4
        cells[1] == [
            'A-HEALTHY',
            'InProgress',
            'implement',
            '0',
            'in progress'
        ]
        cells[3] == [
            'C-HEALTHY',
            'InProgress',
            'implement',
            '0',
            'in progress'
        ]

        and: "the unread branch says so once, with git's reason"
        cells[2] == [
            'B-DAMAGED',
            'Unread',
            '-',
            '0',
            unreadBecauseOf(lost)
        ]

        and:
        exit == 0
    }

    // Scenario: cli/task-inspection / A branch whose register git refused to read is one row
    def "FR13: status --json says the same in shape and diagnosis, and exits 0"() {
        when:
        def (String printed, int exit) = status('--json')
        def rows = new ObjectMapper().readValue(printed, List) as List<Map>

        then:
        rows*.taskId == [
            'A-HEALTHY',
            'B-DAMAGED',
            'C-HEALTHY'
        ]
        rows*.shape == [
            'InProgress',
            'Unread',
            'InProgress'
        ]
        rows[1] == [taskId: 'B-DAMAGED', shape: 'Unread', stage: null, attemptsUsed: 0, outcome: null,
            diagnosis: unreadBecauseOf(lost)]

        and:
        exit == 0
    }

    /** The log exit shows the line break git ended its message with as two characters. */
    private static String unreadBecauseOf(String lost) {
        'could not be read: git show-ref exited 128 without printing a full object id: ' +
                "fatal: git show-ref: bad ref refs/gnomish-factory/B-DAMAGED (${lost})\\n"
    }

    /** What the command printed and the exit code it ended with. */
    private List status(String... rest) {
        def console = new ScriptedConsoleIO()
        def args = new DefaultApplicationArguments(([
            'status',
            "--dir=${cloneDir}".toString()
        ] + (rest as List)) as String[])
        int exit = 0
        try {
            new StatusCommand(TaskGitFixture.realClaimless(), RegisteredCloneFixture.scope(registeredClone), console, TrackerValidatorStub.plainSource()).run(args)
        } catch (RuntimeException failure) {
            exit = new RunExitCodeMapper().getExitCode(failure)
        }
        [
            console.printed.join(''),
            exit
        ]
    }
}
