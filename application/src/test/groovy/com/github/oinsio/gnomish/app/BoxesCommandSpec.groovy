package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.console.fake.ScriptedConsoleIO
import com.github.oinsio.gnomish.app.port.run.BoxCondition
import com.github.oinsio.gnomish.app.port.run.BoxInventory
import com.github.oinsio.gnomish.app.port.run.BoxRemovalReport
import com.github.oinsio.gnomish.app.port.run.BoxRemovalReport.Entry
import com.github.oinsio.gnomish.app.port.run.BoxRemovalReport.Result
import com.github.oinsio.gnomish.app.port.run.BoxScope
import com.github.oinsio.gnomish.app.port.run.BoxScopeAmbiguousException
import com.github.oinsio.gnomish.app.port.run.BoxSelection
import com.github.oinsio.gnomish.app.port.run.ContainerRuntimeUnavailableException
import com.github.oinsio.gnomish.app.port.run.InventoriedBox
import java.time.Duration
import spock.lang.Specification

/**
 * FR18, FR19, FR21, FR22, UX5 of model-task-run-aggregate (design D21, D22): {@code gnomish boxes}
 * prints the inventory one row per box, {@code gnomish boxes rm} prints what became of each box, and
 * a removal that left an object names it and ends with exit code 4.
 */
class BoxesCommandSpec extends Specification implements ApplicationArgumentsFixture {

    def inventory = Mock(BoxInventory)
    def console = new ScriptedConsoleIO()
    def command = new BoxesCommand(inventory, console)

    static InventoriedBox box(String task, BoxCondition condition = BoxCondition.STOPPED, List<String> objects = [
                "gnomish-vol-${'x'}-a1".toString()
            ]) {
        new InventoriedBox('p1', task, 'tracked', 'main', condition, objects, Duration.ofDays(3).plusHours(4))
    }

    private String out() {
        console.printed.join('')
    }

    def "FR18: the listing prints one row per box with its project, task, mode, role, condition, age and objects"() {
        given:
        inventory.list({ BoxSelection s ->
            s.scope() instanceof BoxScope.WholeHost
        }) >> [
            box('t1', BoxCondition.STOPPED, [
                'gnomish-box-t1-a1',
                'gnomish-vol-t1-a1'
            ]),
            new InventoriedBox(null, null, null, InventoriedBox.UNRECOGNIZED, BoxCondition.REMNANT, ['stray'], null)
        ]

        when:
        command.run(args('boxes'))

        then:
        def lines = out().readLines()
        lines[0].split(/\s+/) as List == [
            'PROJECT',
            'TASK',
            'MODE',
            'ROLE',
            'CONDITION',
            'AGE',
            'OBJECTS'
        ]
        lines[1].split(/\s+/) as List == [
            'p1',
            't1',
            'tracked',
            'main',
            'stopped',
            '3d',
            '4h',
            'gnomish-box-t1-a1,gnomish-vol-t1-a1'
        ]
        lines[2].split(/\s+/) as List == [
            '-',
            '-',
            '-',
            'unrecognized',
            'remnant',
            '-',
            'stray'
        ]
        lines.size() == 3
        lines[0] == 'PROJECT  TASK  MODE     ROLE          CONDITION  AGE    OBJECTS'
        lines[2] == '-        -     -        unrecognized  remnant    -      stray'
        console.printedMachine.isEmpty()
        0 * inventory.remove(_)
        0 * inventory.preview(_)
    }

    def "FR18: a listing that selects no box says so"() {
        given:
        inventory.list(_) >> []

        when:
        command.run(args('boxes', '--project=p9'))

        then:
        out().contains('no box of the factory matches')
    }

    def "FR22: the listing with --json prints the inventory document on the machine path alone"() {
        given:
        inventory.list(_) >> [box('t1')]

        when:
        command.run(args('boxes', '--json'))

        then:
        console.printedMachine.size() == 1
        console.printed == console.printedMachine
        console.printedMachine[0].startsWith('{\n  "version" : 1,')
    }

    def "FR19: a removal prints each box with what became of it, then the count of each result"() {
        given:
        inventory.remove({ BoxSelection s ->
            s.scope() instanceof BoxScope.WholeProject && !s.includeRunning()
        }) >>
        new BoxRemovalReport([
            Entry.of(box('t1'), Result.REMOVED),
            Entry.of(box('t2', BoxCondition.RUNNING), Result.SKIPPED_RUNNING)
        ])

        when:
        command.run(args('boxes', 'rm', '--project=p1'))

        then:
        def lines = out().readLines()
        lines[0].split(/\s+/) as List == [
            'RESULT',
            'PROJECT',
            'TASK',
            'ROLE',
            'OBJECTS'
        ]
        lines[1].startsWith('removed')
        lines[1].contains('t1')
        lines[2].startsWith('skipped, running')
        lines[3] == '1 removed, 1 skipped, running'
        0 * inventory.preview(_)
    }

    // Scenario: sandbox/sandbox-lifecycle / A removal by the operator that left an object says so and fails
    def "FR21, UX5: a removal the runtime refused names the box and the object left, and ends with exit code 4"() {
        given:
        inventory.remove(_) >> new BoxRemovalReport([
            Entry.of(box('t1'), Result.REMOVED),
            new Entry(box('t2', BoxCondition.STOPPED, [
                'gnomish-box-t2-b2',
                'gnomish-vol-t2-b2'
            ]), Result.LEFT, ['gnomish-vol-t2-b2'])
        ])

        when:
        command.run(args('boxes', 'rm', '--all'))

        then:
        def left = thrown(BoxesLeftException)
        new RunExitCodeMapper().getExitCode(left) == 4
        left.message.contains('objects of 1 box(es)')
        def line = out().readLines().find { it.startsWith('left objects') }
        line.contains('t2')
        line.contains('left: gnomish-vol-t2-b2')
        out().readLines().last() == '1 removed, 1 left objects'
    }

    def "FR22: a removal with --json prints its report on the machine path, and still ends with 4 when an object was left"() {
        given:
        inventory.remove(_) >> new BoxRemovalReport([
            new Entry(box('t2'), Result.LEFT, ['gnomish-vol-t2-b2'])
        ])

        when:
        command.run(args('boxes', 'rm', '--task=t2', '--json'))

        then:
        def left = thrown(BoxesLeftException)
        left.message.contains('objects of 1 box(es)')
        console.printedMachine.size() == 1
        console.printedMachine[0].contains('"result" : "left"')
        console.printedMachine[0].contains('"dryRun" : false')
    }

    // Scenario: sandbox/sandbox-lifecycle / A dry run removes nothing
    def "FR19: a dry run asks for the preview only, prints what it would remove with its project and task, and exits 0"() {
        when:
        command.run(args('boxes', 'rm', '--all', '--dry-run'))

        then:
        1 * inventory.preview(_) >> new BoxRemovalReport([
            Entry.of(box('t1'), Result.WOULD_REMOVE)
        ])
        0 * inventory.remove(_)
        def lines = out().readLines()
        lines[1].startsWith('would remove')
        lines[1].contains('p1')
        lines[1].contains('t1')
        lines.last() == 'dry run, nothing was removed: 1 would remove'
    }

    // Scenario: sandbox/sandbox-lifecycle / A scope that names nothing succeeds
    def "FR19: a removal whose scope matched no box says so and exits 0"() {
        given:
        inventory.remove(_) >> new BoxRemovalReport([])

        when:
        command.run(args('boxes', 'rm', '--task=gone'))

        then:
        noExceptionThrown()
        out().contains('no box of the factory matches on this host; nothing was removed')
    }

    // Scenario: sandbox/sandbox-lifecycle / A task key of two projects needs its project
    def "FR19: a task key two projects carry, given no project, is a usage error naming both projects"() {
        given:
        inventory.remove(_) >> {
            throw new BoxScopeAmbiguousException('t1', ['p1', 'p2'])
        }

        when:
        command.run(args('boxes', 'rm', '--task=t1'))

        then:
        def refused = thrown(UsageException)
        refused.message.contains('p1, p2')
        new RunExitCodeMapper().getExitCode(refused) == 2
        console.printed.isEmpty()
    }

    def "FR19: a runtime that cannot be reached ends the command with the operator precondition's exit code 8"() {
        given:
        inventory.list(_) >> {
            throw new ContainerRuntimeUnavailableException('the Docker runtime is unreachable')
        }

        when:
        command.run(args('boxes'))

        then:
        def down = thrown(ContainerRuntimeUnavailableException)
        new RunExitCodeMapper().getExitCode(down) == 8
        console.printed.isEmpty()
    }

    def "FR19: a usage error reaches no inventory"() {
        when:
        command.run(args('boxes', 'rm'))

        then:
        thrown(UsageException)
        0 * inventory._
    }

    def "UX5: the exit code of a removal that left an object is 4 for that ending alone, and its line is the report"() {
        given:
        def left = new BoxesLeftException(2)

        expect:
        new RunExitCodeMapper().getExitCode(left) == 4
        RunExceptionReporting.reports(left)
        left.message.contains('2 box(es)')
    }

    def "FR18: an age is printed in its two largest units, and an unknown one as a dash"() {
        expect:
        BoxesTextRenderer.age(age) == text

        where:
        age || text
        null || '-'
        Duration.ofSeconds(9) || '9s'
        Duration.ofSeconds(423) || '7m 3s'
        Duration.ofMinutes(302) || '5h 2m'
        Duration.ofHours(76) || '3d 4h'
    }
}
