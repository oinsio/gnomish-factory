package com.github.oinsio.gnomish.app

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException
import com.github.oinsio.gnomish.app.port.git.TaskListRow
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.engine.RunState
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * FR13 of add-git-workflow: {@code gnomish status}' list mode renders a plain-text table (default)
 * or a JSON array ({@code --json}) of {@link TaskListRow}s, with "in progress" standing in for a
 * {@code null} outcome and "-" standing in for a {@code null} stage.
 */
class TaskListRendererSpec extends Specification {

    def renderer = new TaskListRenderer()

    def "renderText() renders 'no tasks found' for an empty list"() {
        expect:
        renderer.renderText([]) == 'no tasks found'
    }

    // PIT NegateConditionalsMutator on the outcome==null ternary: a null outcome must render
    // "in progress", and a non-null outcome must render its own literal value, not the fallback.
    def "renderText() renders 'in progress' for a null outcome and the outcome's own text otherwise"() {
        given:
        def rows = [
            new TaskListRow.Read('PROJ-1', 'build', 0, null, new BranchShape.Run(new RunState.InProgress())),
            new TaskListRow.Read('PROJ-2', 'build', 1, 'completed', new BranchShape.Run(new RunState.CompletedUncleaned())),
        ]

        when:
        def output = renderer.renderText(rows)
        def lines = output.readLines()

        then:
        lines[1].contains('in progress')
        !lines[1].contains('completed')
        lines[2].contains('completed')
        !lines[2].contains('in progress')
    }

    def "renderText() renders '-' for a null stage (pipeline end)"() {
        given:
        def rows = [
            new TaskListRow.Read('PROJ-3', null, 2, 'completed', new BranchShape.Run(new RunState.CompletedUncleaned()))
        ]

        when:
        def output = renderer.renderText(rows)

        then:
        output.readLines()[1].contains('-')
    }

    def "renderJson() renders one object per row with nullable fields preserved"() {
        given:
        def rows = [
            new TaskListRow.Read('PROJ-4', null, 3, null, new BranchShape.Run(new RunState.InProgress()))
        ]

        when:
        def json = renderer.renderJson(rows)

        then:
        json.contains('"taskId" : "PROJ-4"')
        json.contains('"stage" : null')
        json.contains('"attemptsUsed" : 3')
        json.contains('"outcome" : null')
        json.contains('"shape" : "InProgress"')
        json.contains('"diagnosis" : null')
    }

    // FR16 of harden-task-branch-contract: every branch is one row, whatever its shape.
    // Scenario: cli/task-inspection / Mixed-shape repository lists one row per task
    def "FR16: a mixed-shape listing renders one row per branch, each naming its shape"() {
        given:
        def rows = [
            new TaskListRow.Read('DELIVERED-1', null, 0, null, new BranchShape.Delivered()),
            new TaskListRow.Read('FRESH-1', 'build', 0, null, new BranchShape.Run(new RunState.Created())),
            new TaskListRow.Read('FLIGHT-1', 'build', 1, null, new BranchShape.Run(new RunState.InProgress())),
            new TaskListRow.Read('PARKED-1', 'build', 2, 'escalated', new BranchShape.Run(new RunState.Parked())),
        ]

        when:
        def lines = renderer.renderText(rows).readLines()

        then: 'four rows plus the header, each naming its own shape'
        lines.size() == 5
        lines[1].contains('Delivered')
        lines[2].contains('Created')
        lines[3].contains('InProgress')
        lines[4].contains('Parked')

        and: 'a delivered branch has no outcome to report and is not called in progress'
        !lines[1].contains('in progress')
    }

    def "FR16: a bad branch renders as one diagnostic row naming its shape and diagnosis"() {
        given:
        def rows = [
            new TaskListRow.Read('HEALTHY-1', 'build', 0, null, new BranchShape.Run(new RunState.InProgress())),
            new TaskListRow.Read('gnomish-BAD', null, 0, null, new BranchShape.Corrupt('state.json: unexpected token')),
        ]

        when:
        def text = renderer.renderText(rows)
        def json = renderer.renderJson(rows)

        then: 'the healthy row is untouched and the bad branch is one row carrying its diagnosis'
        text.readLines().size() == 3
        text.readLines()[2].contains('Corrupt')
        text.readLines()[2].contains('state.json: unexpected token')

        and: 'the JSON row carries the shape and the diagnosis as their own fields'
        json.contains('"shape" : "Corrupt"')
        json.contains('"diagnosis" : "corrupt content (state.json: unexpected token)"')
    }

    def "FR16: an unsupported-version row names the observed and supported versions"() {
        given:
        def rows = [
            new TaskListRow.Read('gnomish-V2', null, 0, null, new BranchShape.UnsupportedVersion('state.json', 2, 1))
        ]

        when:
        def text = renderer.renderText(rows)

        then:
        text.readLines()[1].contains('UnsupportedVersion')
        text.readLines()[1].contains('state.json declaring version 2 where this factory supports 1')
    }

    // FR10, UX3 of fix-terminal-receipt-convergence (design D13): the outcome cell decides by the
    // quarantine disposition, so an Unregistered row carries its remedy with no edit of the renderer.
    def "FR10: an Unregistered row carries the diagnosis naming the fetching command"() {
        given:
        def rows = [
            new TaskListRow.Read('gnomish/PROJ-9', null, 0, null, new BranchShape.Unregistered('refs/gnomish-factory/PROJ-9', 'b' * 40))
        ]

        when:
        def text = renderer.renderText(rows)
        def json = renderer.renderJson(rows)

        then:
        text.readLines()[1].contains('Unregistered')
        text.readLines()[1].contains('`gnomish status <task>` fetches it')
        json.contains('"shape" : "Unregistered"')
        json.contains('"diagnosis" : "fetched without its factory register')
    }

    // FR13 of fix-torn-pair-read (design D12): a branch git refused to read has no shape and no facts
    // Scenario: cli/task-inspection / A branch whose register git refused to read is one row
    def "FR13: an unread branch is one line that names it once and says why it could not be read"() {
        given: "git's words, hostile, leaving their carrier where the refusal is made"
        def words = UntrustedText.subprocess('fatal: bad ref\n\u001B[2Jforged-row').forLog()
        def rows = [
            new TaskListRow.Read('HEALTHY-1', 'build', 0, null, new BranchShape.Run(new RunState.InProgress())),
            new TaskListRow.Unread('PROJ-7', new BranchTipUnavailableException('refs/heads/gnomish/PROJ-7', 'show-ref', 128, words)),
        ]

        when:
        def lines = renderer.renderText(rows).readLines()
        def json = new ObjectMapper().readValue(renderer.renderJson(rows), List) as List<Map>

        then: 'one line for the branch, its columns under the header'
        lines.size() == 3
        lines[1].contains('InProgress')
        lines[2].indexOf('Unread') == lines[0].indexOf('SHAPE')
        lines[2].indexOf('-', 'PROJ-7'.length()) == lines[0].indexOf('STAGE')
        lines[2].indexOf('could not be read: git show-ref exited 128') == lines[0].indexOf('OUTCOME')
        lines[2].startsWith('PROJ-7 ')
        lines[2].endsWith(words)

        and: 'nothing in it can drive a terminal, and the failure is said once'
        !lines[2].contains('\u001B')
        lines[2].count('could not') == 1

        and: 'the JSON row says the same, with no fact that was not read'
        json[1] == [taskId: 'PROJ-7', shape: 'Unread', stage: null, attemptsUsed: 0, outcome: null,
            diagnosis: 'could not be read: git show-ref exited 128 without printing a full object id: ' + words]
    }
}
