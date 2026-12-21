package com.github.oinsio.gnomish.sandbox.environment

import static com.github.oinsio.gnomish.sandbox.environment.InventoryRuntime.NOW

import com.github.oinsio.gnomish.app.port.run.BoxCondition
import com.github.oinsio.gnomish.app.port.run.BoxRemovalReport.Result
import com.github.oinsio.gnomish.app.port.run.BoxScope
import com.github.oinsio.gnomish.app.port.run.BoxSelection
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import java.time.Duration
import spock.lang.Specification

/**
 * FR18, FR19, FR21 of model-task-run-aggregate (design D21, as amended by the review of task 13.2):
 * an object is gone only when the runtime answered a listing by its name that does not name it, and
 * a stamped object outside a box goes with the project and the task its labels carry.
 */
class BoxInventoryObjectReadSpec extends Specification {

    def host = new InventoryRuntime()

    DockerBoxInventory inventory() {
        new DockerBoxInventory(host.docker(), new VirtualClock(NOW))
    }

    static BoxSelection scope(String task, String project, boolean all = false, boolean includeRunning = false) {
        new BoxSelection(BoxScope.of(task, project, all), null as Duration, includeRunning)
    }

    /** The runtime answers neither the state of the box's container nor a listing by its name. */
    private void unreadable(String container) {
        def answer = host.docker().onRun
        host.nameListingRefused = true
        docker = new RecordingDockerCli()
        docker.onRun = { List<String> args ->
            args == DockerLifecycleCommands.inspectContainerTiming(container)
            ? DockerResult.of(1, '', 'Error response from daemon: busy') : answer(args)
        }
    }

    RecordingDockerCli docker

    // Scenario: sandbox/sandbox-lifecycle / A container whose state cannot be read counts as running
    def "D21: a container whose state and listing the runtime does not answer is listed running, skipped without the inclusion, and stopped first with it"() {
        given:
        host.box('p1', 't1', 'a1', kinds: ['box', 'vol'])
        unreadable('gnomish-box-t1-a1')
        def inventory = new DockerBoxInventory(docker, new VirtualClock(NOW))

        expect:
        inventory.list(scope(null, null, true))*.condition() == [BoxCondition.RUNNING]

        when:
        def report = inventory.remove(scope(null, 'p1', false, include))

        then:
        report.entries()*.result() == [result]
        def stop = host.runs.indexOf(DockerCommands.stop('gnomish-box-t1-a1'))
        def removal = host.runs.indexOf(DockerCommands.removeContainer('gnomish-box-t1-a1'))
        include ? (stop >= 0 && stop <removal) : (stop < 0 && removal < 0)

        where:
        include || result
        false || Result.SKIPPED_RUNNING
        true || Result.REMOVED
    }

    def "D21, FR21: an object no box holds whose listing by name the runtime does not answer is left, never reported removed"() {
        given:
        host.hold('stray-vol', ObjectKind.VOLUME, [(FactoryDockerLabels.FACTORY_LABEL): 'true'])
        host.nameListingRefused = true

        when:
        def report = inventory().remove(scope(null, null, true))

        then: 'the removal ran, and only the runtime could have said the volume is gone'
        host.runs.contains(DockerCommands.removeVolume('stray-vol'))
        report.entries().collect {
            [it.result(), it.left()]
        } == [[Result.LEFT, ['stray-vol']]]
    }

    // Scenario: sandbox/sandbox-lifecycle / A stamped object outside a box goes with its project
    def "D21: a stamped helper outside a box is listed as unrecognized and goes, by its own name, with its project or its task"() {
        given:
        host.box('p1', 't1', 'a1')
                .hold('gnomish-salvage-t1-a1', ObjectKind.CONTAINER, InventoryRuntime.stamp('p1', 't1', 'salvage-helper'))
                .hold('gnomish-salvage-t9-b2', ObjectKind.CONTAINER, InventoryRuntime.stamp('p2', 't9', 'salvage-helper'))
                .hold('stray-vol', ObjectKind.VOLUME, [(FactoryDockerLabels.FACTORY_LABEL): 'true', (FactoryDockerLabels.TASK_LABEL): 't1'])

        expect:
        inventory().list(selection).collect {
            [it.objects(), it.recognized()]
        }.findAll { !it[1] } == [
            [
                ['gnomish-salvage-t1-a1'],
                false
            ]
        ]

        when:
        def report = inventory().remove(selection)

        then:
        report.entries().findAll { !it.box().recognized() }.collect {
            [
                it.box().objects(),
                it.result()
            ]
        } == [
            [
                ['gnomish-salvage-t1-a1'],
                Result.REMOVED
            ]
        ]
        host.runs.contains(DockerCommands.removeContainer('gnomish-salvage-t1-a1'))
        host.names() == [
            'gnomish-salvage-t9-b2',
            'stray-vol'
        ] as Set

        where:
        selection << [
            scope(null, 'p1'),
            scope('t1', null),
            scope('t1', 'p1')
        ]
    }
}
