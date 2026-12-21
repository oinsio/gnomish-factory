package com.github.oinsio.gnomish.sandbox.environment

import static com.github.oinsio.gnomish.sandbox.environment.GuardRecordLines.line
import static com.github.oinsio.gnomish.sandbox.environment.GuardRecordLines.lines
import static com.github.oinsio.gnomish.sandbox.environment.InventoryRuntime.NOW

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.run.BoxRemovalReport.Result
import com.github.oinsio.gnomish.app.port.run.BoxScope
import com.github.oinsio.gnomish.app.port.run.BoxSelection
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.time.Duration
import spock.lang.Specification

/**
 * FR19, FR20, FR21 of model-task-run-aggregate (design D21): the removal of each box reads its
 * condition when its turn comes, leaves a running box unless running boxes are included and stops it
 * first when they are, reads its guard before the guard goes, and answers what the one owner of
 * whether a box is gone said. {@code BoxInventoryRemovalSpec} covers the scopes.
 */
class BoxInventoryRunningRemovalSpec extends Specification {

    def host = new InventoryRuntime()

    DockerBoxInventory inventory() {
        new DockerBoxInventory(host.docker(), new VirtualClock(NOW))
    }

    static BoxSelection scope(String task, String project, boolean all = false, Map options = [:]) {
        new BoxSelection(BoxScope.of(task, project, all), options.olderThan as Duration, options.includeRunning == true)
    }

    private List<String> of(String key, String suffix) {
        ['box', 'guard', 'vol', 'net'].collect {
            "gnomish-${it}-${key}-${suffix}".toString()
        }
    }

    def "FR19: an unrecognized container that runs is skipped unless running boxes are included, and stopped first when they are"() {
        given:
        host.hold('odd', ObjectKind.CONTAINER, [(FactoryDockerLabels.FACTORY_LABEL): 'true'], true)

        when:
        def report = inventory().remove(scope(null, null, true, [includeRunning: include]))

        then:
        report.entries()*.result() == [result]
        host.names() == left as Set
        host.runs.contains(DockerCommands.stop('odd')) == include

        where:
        include || result | left
        false || Result.SKIPPED_RUNNING | ['odd']
        true || Result.REMOVED | []
    }

    def "FR19: an unrecognized object the runtime refuses to stop or to remove is left, by its own name"() {
        given:
        host.hold('odd', ObjectKind.CONTAINER, [(FactoryDockerLabels.FACTORY_LABEL): 'true'], true)
        host."${refusal}" = ['odd'] as Set

        when:
        def report = inventory().remove(scope(null, null, true, [includeRunning: true]))

        then:
        report.entries().collect {
            [it.result(), it.left()]
        } == [[Result.LEFT, ['odd']]]

        where:
        refusal << ['stopRefused', 'refused']
    }

    def "FR19: an unrecognized container whose stop is refused because it went meanwhile is removed"() {
        given:
        host.hold('odd', ObjectKind.CONTAINER, [(FactoryDockerLabels.FACTORY_LABEL): 'true'], true)
        host.afterRun = { List<String> args ->
            if (args == DockerCommands.stop('odd')) {
                host.objects.remove('odd')
            }
        }
        host.stopRefused = ['odd'] as Set

        when:
        def report = inventory().remove(scope(null, null, true, [includeRunning: true]))

        then:
        report.entries()*.result() == [Result.REMOVED]
    }

    // Scenario: sandbox/sandbox-lifecycle / A running box is left unless the operator includes it
    def "FR19: a running box is named as skipped without the inclusion, and with it is stopped first and then removed"() {
        given:
        host.box('p1', 't1', 'a1', running: true)

        when:
        def report = inventory().remove(scope(null, 'p1', false, [includeRunning: include]))

        then:
        report.entries().collect {
            [
                it.box().taskKey(),
                it.result()
            ]
        } == [['t1', result]]
        host.names() == left as Set
        def stop = host.runs.indexOf(DockerCommands.stop('gnomish-box-t1-a1'))
        def removal = host.runs.indexOf(DockerCommands.removeContainer('gnomish-box-t1-a1'))
        include ? (stop >= 0 && stop <removal) : (stop < 0 && removal < 0)

        where:
        include || result | left
        false || Result.SKIPPED_RUNNING | [
            'gnomish-box-t1-a1',
            'gnomish-guard-t1-a1',
            'gnomish-vol-t1-a1',
            'gnomish-net-t1-a1'
        ]
        true || Result.REMOVED | []
    }

    def "FR19: a running box is stopped as itself, never another box of its key the selection left out"() {
        given: 'two running boxes of one key, the first listed too young for the selection'
        host.box('p1', 't1', 'a1', running: true, age: Duration.ofDays(1)).box('p1', 't1', 'a2', running: true, age: Duration.ofDays(9))

        when:
        def report = inventory().remove(scope('t1', 'p1', false, [includeRunning: true, olderThan: Duration.ofDays(7)]))

        then:
        report.entries().collect {
            [
                it.box().objects().first(),
                it.result()
            ]
        } == [
            [
                'gnomish-box-t1-a2',
                Result.REMOVED
            ]
        ]
        host.objects['gnomish-box-t1-a1'].running
        !host.runs.contains(DockerCommands.stop('gnomish-box-t1-a1'))
        host.runs.contains(DockerCommands.stop('gnomish-box-t1-a2'))
    }

    def "FR19: a running box whose stop the runtime refuses is not removed, and its objects are named as left"() {
        given:
        host.box('p1', 't1', 'a1', running: true)
        host.stopRefused = ['gnomish-box-t1-a1'] as Set

        when:
        def report = inventory().remove(scope(null, 'p1', false, [includeRunning: true]))

        then:
        report.entries().collect {
            [it.result(), it.left()]
        } == [[Result.LEFT, of('t1', 'a1')]]
        host.names() == of('t1', 'a1') as Set
        report.anyLeft()
    }

    def "FR19: a running box that is gone when its stop is refused is reported removed"() {
        given:
        host.box('p1', 't1', 'a1', running: true, kinds: ['box'])
        host.stopRefused = ['gnomish-box-t1-a1'] as Set
        host.afterRun = { List<String> args ->
            if (args == DockerCommands.stop('gnomish-box-t1-a1')) {
                host.objects.clear()
            }
        }

        expect:
        inventory().remove(scope(null, 'p1', false, [includeRunning: true])).entries()*.result() == [Result.REMOVED]
    }

    // Scenario: sandbox/sandbox-lifecycle / A box that started after the listing is skipped
    def "FR19: a box that was stopped at the listing and runs when its turn comes is skipped like any running box"() {
        given:
        host.box('p1', 't1', 'a1').box('p1', 't2', 'b2')
        host.afterRun = { List<String> args ->
            if (args == DockerCommands.removeNetwork('gnomish-net-t1-a1')) {
                host.objects['gnomish-box-t2-b2'].running = true
            }
        }

        when:
        def report = inventory().remove(scope(null, 'p1'))

        then:
        report.entries().collect {
            [
                it.box().taskKey(),
                it.result()
            ]
        } == [
            ['t1', Result.REMOVED],
            ['t2', Result.SKIPPED_RUNNING]
        ]
        host.names() == of('t2', 'b2') as Set
    }

    def "FR19, FR21: a box whose volume the runtime refuses to remove is left, and the report names the volume"() {
        given:
        host.box('p1', 't1', 'a1')
        host.refused = ['gnomish-vol-t1-a1'] as Set

        when:
        def report = inventory().remove(scope(null, 'p1'))

        then:
        report.entries().collect {
            [it.result(), it.left()]
        } == [
            [
                Result.LEFT,
                ['gnomish-vol-t1-a1']
            ]
        ]
        report.anyLeft()
    }

    // Scenario: sandbox/sandbox-lifecycle / A removal reads the guard before it removes it
    def "FR20: the guard of a removed box is read first, and one coded warning names the task key, the number and the destinations"() {
        given:
        host.box('p1', 't1', 'a1')
        host.guardLogs['gnomish-guard-t1-a1'] = lines([
            line('deny', [seq: 1, host: 'a.example']),
            line('deny', [seq: 2, host: 'b.example'])
        ])
        def capture = LogCaptureSupport.attach(SweptGuardRead)

        when:
        inventory().remove(scope('t1', 'p1'))

        then:
        def read = host.runs.findIndexOf { it[0] == 'logs' }
        read >= 0 && read <host.runs.indexOf(GuardCommands.removeGuard(BoxName.of('t1', 'a1')))
        def warnings = capture.list.findAll {
            it.level == Level.WARN && it.formattedMessage.startsWith(OperatorEvent.SWEPT_GUARD_HELD_DENIALS.head())
        }*.formattedMessage
        warnings.size() == 1
        [
            'task t1',
            ' 2 ',
            'a.example',
            'b.example',
            "the operator's removal"
        ].every {
            warnings[0].contains(it)
        }
        host.names().isEmpty()

        cleanup:
        capture.detach()
    }

    def "FR20: a guard that held no denial, or cannot be read, writes no warning and is removed all the same"() {
        given:
        host.box('p1', 't1', 'a1', kinds: kinds)
        def capture = LogCaptureSupport.attach(SweptGuardRead)

        when:
        def report = inventory().remove(scope('t1', 'p1'))

        then:
        capture.list.every { it.level != Level.WARN }
        report.entries()*.result() == [Result.REMOVED]
        host.names().isEmpty()

        cleanup:
        capture.detach()

        where:
        kinds << [
            ['box', 'guard', 'vol'],
            ['box', 'vol']
        ]
    }
}
