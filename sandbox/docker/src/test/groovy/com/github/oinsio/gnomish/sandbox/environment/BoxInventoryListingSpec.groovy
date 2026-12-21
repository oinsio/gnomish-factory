package com.github.oinsio.gnomish.sandbox.environment

import static com.github.oinsio.gnomish.sandbox.environment.InventoryRuntime.NOW

import com.github.oinsio.gnomish.app.port.run.BoxCondition
import com.github.oinsio.gnomish.app.port.run.BoxScope
import com.github.oinsio.gnomish.app.port.run.BoxSelection
import com.github.oinsio.gnomish.app.port.run.ContainerRuntimeUnavailableException
import com.github.oinsio.gnomish.app.port.run.InventoriedBox
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import java.time.Duration
import spock.lang.Specification

/**
 * FR18 of model-task-run-aggregate (design D21): the box inventory lists every object of the host
 * that carries the factory's label, of every project, grouped into boxes by their stamp, with the
 * condition and the age the runtime's own timestamps give, and changes nothing.
 */
class BoxInventoryListingSpec extends Specification {

    def host = new InventoryRuntime()

    DockerBoxInventory inventory() {
        new DockerBoxInventory(host.docker(), new VirtualClock(NOW))
    }

    static BoxSelection everything() {
        BoxSelection.of(BoxScope.of(null, null, true))
    }

    private boolean changedNothing() {
        host.runs.every {
            it[0] in [
                'ps',
                'volume',
                'network',
                'inspect'
            ] && !it.contains('rm')
        }
    }

    // Scenario: sandbox/sandbox-lifecycle / The operator lists the boxes of every project
    def "FR18: every box of two projects is listed once with its project and task, and nothing is stopped or removed"() {
        given:
        host.box('p1', 't1', 'a1', running: true).box('p1', 't1-j', 'c3', kinds: ['box', 'vol']).box('p2', 't2', 'b2')
        def before = host.names()

        when:
        def listed = inventory().list(everything())

        then:
        listed.collect {
            [
                it.projectId(),
                it.taskKey(),
                it.role(),
                it.mode(),
                it.condition()
            ]
        } == [
            [
                'p1',
                't1',
                'main',
                'tracked',
                BoxCondition.RUNNING
            ],
            [
                'p1',
                't1',
                'judge',
                'tracked',
                BoxCondition.STOPPED
            ],
            [
                'p2',
                't2',
                'main',
                'tracked',
                BoxCondition.STOPPED
            ],
        ]
        listed[0].objects() == [
            'gnomish-box-t1-a1',
            'gnomish-guard-t1-a1',
            'gnomish-vol-t1-a1',
            'gnomish-net-t1-a1'
        ]
        listed[1].objects() == [
            'gnomish-box-t1-j-c3',
            'gnomish-vol-t1-j-c3'
        ]
        listed*.age() == [Duration.ofDays(3)] * 3
        listed.every { it.recognized() }

        and: 'the runtime holds what it held, and the inventory ran only listings and inspects'
        host.names() == before
        changedNothing()
    }

    // Scenario: sandbox/sandbox-lifecycle / A remnant is listed as what is left of its box
    def "FR18: a box with a volume and no container is a remnant whose one object is the volume, aged by its creation"() {
        given:
        host.box('p1', 't1', 'a1', kinds: ['vol'], age: Duration.ofDays(9))

        when:
        def listed = inventory().list(everything())

        then:
        listed.size() == 1
        listed[0].condition() == BoxCondition.REMNANT
        listed[0].objects() == ['gnomish-vol-t1-a1']
        listed[0].age() == Duration.ofDays(9)
    }

    def "FR18: a remnant without a volume is aged by its network, else by its guard"() {
        given:
        host.box('p1', 't1', 'a1', kinds: kinds, age: Duration.ofDays(4))

        expect:
        inventory().list(everything())*.age() == [Duration.ofDays(4)]

        where:
        kinds << [
            ['net'],
            ['guard'],
            ['guard', 'net']
        ]
    }

    def "FR18: a remnant whose timestamps cannot be read is listed with no age"() {
        given:
        host.box('p1', 't1', 'a1', kinds: ['vol'])
        host.afterRun = { List<String> args ->
            if (args[0] == 'volume' && args[1] == 'ls') {
                host.objects.remove('gnomish-vol-t1-a1')
            }
        }

        expect:
        inventory().list(everything()).collect {
            [it.condition(), it.age()]
        } == [[BoxCondition.REMNANT, null]]
    }

    def "FR18: a listed container the runtime still has but whose state cannot be read counts as running"() {
        given:
        host.box('p1', 't1', 'a1', kinds: ['box'])
        def docker = host.docker()
        def answer = docker.onRun
        docker.onRun = { List<String> args ->
            args == DockerLifecycleCommands.inspectContainerTiming('gnomish-box-t1-a1') ? DockerResult.of(1, '', 'busy') : answer(args)
        }

        expect:
        new DockerBoxInventory(docker, new VirtualClock(NOW)).list(everything()).collect {
            [it.condition(), it.age()]
        } == [[BoxCondition.RUNNING, null]]
    }

    def "FR18: a listed container the runtime no longer has leaves its box a remnant, aged by what is left"() {
        given:
        host.box('p1', 't1', 'a1', kinds: ['box', 'vol'], age: Duration.ofDays(5))
        host.afterRun = { List<String> args ->
            if (args[0] == 'network' && args[1] == 'ls') {
                host.objects.remove('gnomish-box-t1-a1')
            }
        }

        expect:
        inventory().list(everything()).collect {
            [it.condition(), it.age()]
        } == [
            [
                BoxCondition.REMNANT,
                Duration.ofDays(5)
            ]
        ]
    }

    def "FR18: a running box is aged by how long it has run, a stopped one by how long it has been stopped"() {
        given:
        host.box('p1', 't1', 'a1', running: running, kinds: ['box'], age: Duration.ofHours(6))

        expect:
        inventory().list(everything()).collect {
            [it.condition(), it.age()]
        } == [
            [
                condition,
                Duration.ofHours(6)
            ]
        ]

        where:
        running || condition
        true || BoxCondition.RUNNING
        false || BoxCondition.STOPPED
    }

    def "FR18: a manual box shows its mode, and a verification box its role"() {
        given:
        host.box('p1', 't1-v', 'a1', kinds: ['vol'], mode: 'manual')

        expect:
        inventory().list(everything()).collect {
            [
                it.taskKey(),
                it.role(),
                it.mode()
            ]
        } == [
            [
                't1',
                'verification',
                'manual'
            ]
        ]
    }

    // Scenario: sandbox/sandbox-lifecycle / The listing takes the scope a removal takes
    def "FR18: a listing narrowed by a task, a project or an age shows only the boxes it names"() {
        given:
        host.box('p1', 't1', 'a1', age: Duration.ofDays(10))
        .box('p1', 't2', 'b2', age: Duration.ofDays(1))
        .box('p2', 't1', 'c3', age: Duration.ofDays(10))
        .hold('stray', ObjectKind.VOLUME, [(FactoryDockerLabels.FACTORY_LABEL): 'true'])

        expect:
        inventory().list(new BoxSelection(BoxScope.of(task, project, all), olderThan, false))
                .collect { it.objects().first() } == shown

        where:
        task | project | all | olderThan || shown
        't1' | null | false | null || [
            'gnomish-box-t1-a1',
            'gnomish-box-t1-c3'
        ]
        't1' | 'p2' | false | null || ['gnomish-box-t1-c3']
        null | 'p1' | false | null || [
            'gnomish-box-t1-a1',
            'gnomish-box-t2-b2'
        ]
        null | 'p1' | false | Duration.ofDays(7) || ['gnomish-box-t1-a1']
        null | null | true | null || [
            'gnomish-box-t1-a1',
            'gnomish-box-t2-b2',
            'gnomish-box-t1-c3',
            'stray'
        ]
    }

    def "FR18: an object with no full stamp, or no object of a box, is listed alone as unrecognized"() {
        given:
        host.hold(name, ObjectKind.CONTAINER, labels)

        when:
        def listed = inventory().list(everything())

        then:
        listed.size() == 1
        !listed[0].recognized()
        listed[0].role() == InventoriedBox.UNRECOGNIZED
        listed[0].objects() == [name]
        listed[0].mode() == null
        [
            listed[0].projectId(),
            listed[0].taskKey()
        ] == shown

        where:
        name | labels || shown
        'gnomish-box-t1-a1' | InventoryRuntime.stamp('p1', 't1') - [(FactoryDockerLabels.ROLE_LABEL): 'main'] || ['p1', 't1']
        'gnomish-box-t1-a1' | InventoryRuntime.stamp('p1', 't1') - [(FactoryDockerLabels.PROJECT_LABEL): 'p1'] || [null, 't1']
        'gnomish-box-t1-a1' | InventoryRuntime.stamp('p 1', 't1') || [null, 't1']
        'gnomish-box-t1-a1' | InventoryRuntime.stamp('p1', 't1') - [(FactoryDockerLabels.TASK_LABEL): 't1'] || ['p1', null]
        'gnomish-box-t1-a1' | InventoryRuntime.stamp('p1', 't 1') || ['p1', null]
        'gnomish-salvage-t1-a1' | InventoryRuntime.stamp('p1', 't1', 'salvage-helper') || ['p1', 't1']
        'gnomish-box-t1-Bad' | InventoryRuntime.stamp('p1', 't1') || ['p1', 't1']
        'gnomish-box--j-a1' | InventoryRuntime.stamp('p1', '-j') || ['p1', '']
        'gnomish-box-t2-a1' | InventoryRuntime.stamp('p1', 't1') || ['p1', 't1']
        'gnomish-box-t1-a1' | InventoryRuntime.stamp('p1', ' ') || ['p1', null]
    }

    def "FR18: an unrecognized volume is a remnant aged by its creation"() {
        given:
        host.hold('stray', ObjectKind.VOLUME, [(FactoryDockerLabels.FACTORY_LABEL): 'true'], false, NOW - Duration.ofDays(2))

        expect:
        inventory().list(everything()).collect {
            [it.condition(), it.age()]
        } == [
            [
                BoxCondition.REMNANT,
                Duration.ofDays(2)
            ]
        ]
    }

    def "FR18, NFR-R1: a listing the runtime refuses or cannot answer is a runtime that cannot be reached, never an empty host"() {
        given:
        host.box('p1', 't1', 'a1')
        def docker = host.docker()
        if (outage) {
            docker.onRun = { List<String> args ->
                throw new DockerUnavailableException('down', null as Throwable)
            }
        } else {
            host.listingRefused = true
        }

        when:
        new DockerBoxInventory(docker, new VirtualClock(NOW)).list(everything())

        then:
        def refusal = thrown(ContainerRuntimeUnavailableException)
        refusal.message.contains('could not be reached')
        refusal.cause instanceof DockerUnavailableException

        where:
        outage << [true, false]
    }

    def "FR18: the production entry point builds an inventory over the docker binary"() {
        expect:
        DockerBoxInventory.create(new VirtualClock(NOW), Duration.ofSeconds(5)) instanceof DockerBoxInventory
    }
}
