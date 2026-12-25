package com.github.oinsio.gnomish.app.branch

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.spi.ILoggingEvent
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.domain.engine.RunState
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import spock.lang.Specification

/**
 * NFR-O1 of harden-task-branch-contract: every non-trivial repair leaves one structured line naming
 * the shape, the task, the epoch and the action; a repair of a task whose accounting already records
 * one is raised to a warning.
 */
class BranchRepairLogSpec extends Specification {

    def repairLog = new BranchRepairLog()

    /** Runs {@code emit} while capturing the repair log's own logger via {@link LogCaptureSupport}. */
    private static List<ILoggingEvent> capture(Closure<?> emit) {
        LogCaptureSupport.capture(BranchRepairLog, Level.INFO, emit)
    }

    // NFR-O1: one line, naming shape, task, epoch, owner and action.
    // Scenario: lifecycle/task-branch-contract / Repairs are observable
    def "a repair logs one line naming the shape, task, epoch and action"() {
        when:
        def events = capture {
            repairLog.classified('PROJ-1', new BranchShape.Run(new RunState.CompletedUncleaned()), new ClaimEpoch(42),
            'finishing cleanup', 0)
        }

        then:
        events.size() == 1
        events[0].level == Level.INFO
        def line = events[0].formattedMessage
        line.contains('task=PROJ-1')
        line.contains('shape=CompletedUncleaned')
        line.contains('epoch=42')
        line.contains('owner=COMPLETION_FINISH')
        line.contains('action=finishing cleanup')
    }

    // NFR-O1: a healthy pickup is not a repair — a line per pickup would bury the ones that matter.
    def "a clean shape logs nothing"() {
        expect:
        capture {
            repairLog.classified('PROJ-1', shape, new ClaimEpoch(1), 'resuming', 0)
        }.isEmpty()

        where:
        shape << [
            new BranchShape.Run(new RunState.Created()),
            new BranchShape.Run(new RunState.InProgress()),
            new BranchShape.Run(new RunState.Answered()),
            // FR11 of make-checkpoint-gate-durable: a gate is where a manual stage stops, not a repair.
            new BranchShape.Run(new RunState.AwaitingApproval()),
            new BranchShape.Delivered()
        ]
    }

    // NFR-O1: "repeated" is judged against the task's persisted recovery accounting, not a clock.
    // Scenario: lifecycle/task-branch-contract / Repairs are observable
    def "a repair with prior attempts recorded warns"() {
        when:
        def events = capture {
            repairLog.classified('PROJ-1', new BranchShape.Bare(), new ClaimEpoch(7), 'writing the STARTED commit', 2)
        }

        then:
        events.size() == 1
        events[0].level == Level.WARN
        events[0].formattedMessage.startsWith(OperatorEvent.BRANCH_REPAIR_REPEATED.head())
        events[0].formattedMessage.contains('priorAttempts=2')
        events[0].formattedMessage.contains('(repeated)')
    }

    // NFR-O1: a reader holding no claim still logs its repair; the epoch simply has no value.
    def "a missing epoch renders as none"() {
        expect:
        capture {
            repairLog.classified('PROJ-1', new BranchShape.Run(new RunState.Parked()), null, 'completing the tracker write', 0)
        }
        .first().formattedMessage.contains('epoch=none')
    }

    // NFR-O2: the quarantining shapes carry their diagnosis into the line, so the operator reads
    // what was wrong without reopening the branch.
    def "a quarantining shape carries its diagnosis into the line"() {
        expect:
        capture {
            repairLog.classified('PROJ-1', shape, new ClaimEpoch(1), 'quarantining', 0)
        }
        .first().formattedMessage.contains(fragment)

        where:
        shape || fragment
        new BranchShape.Corrupt('task.json: truncated') || 'Corrupt(task.json: truncated)'
        new BranchShape.Unknown('state.json without task.json') || 'Unknown(state.json without task.json)'
        new BranchShape.UnsupportedVersion('state.json', 7, 1) || 'UnsupportedVersion(state.json: 7, supported 1)'
    }

    // FR10 of fix-terminal-receipt-convergence (design D13): a branch read without its register
    // names the missing register and the tip, the touchpoint fetch as its owner, and the take's
    // "parking for a human" action, rendered from its disposition.
    def "an Unregistered branch's line names the register, its owner and the parking action"() {
        given:
        def shape = new BranchShape.Unregistered('refs/gnomish-factory/PROJ-1', 'b' * 40)

        when:
        def line = capture {
            repairLog.classified('PROJ-1', shape, new ClaimEpoch(1), BranchRepairAction.phrase(shape), 0)
        }.first().formattedMessage

        then:
        line.contains("shape=Unregistered(no refs/gnomish-factory/PROJ-1 in this clone, tip ${'b' * 40})")
        line.contains('owner=TOUCHPOINT_FETCH')
        line.contains('action=parking for a human')
    }

    // FR23 of harden-verification-integrity (design D28): a foreign range's line names the range
    //     by the register and the tip, and the operator's admission as its owner.
    def "FR23: a ForeignRange branch's line names the range and the operator's admission as its owner"() {
        given:
        def shape = new BranchShape.ForeignRange('a' * 40, 'b' * 40)

        when:
        def line = capture {
            repairLog.classified('PROJ-1', shape, new ClaimEpoch(1), BranchRepairAction.phrase(shape), 0)
        }.first().formattedMessage

        then:
        line.contains("shape=ForeignRange(${'a' * 40}..${'b' * 40} above a register that awaits a human)")
        line.contains('owner=OPERATOR_ADMISSION')
    }
}
