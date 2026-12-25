package com.github.oinsio.gnomish.sandbox.environment

import static com.github.oinsio.gnomish.sandbox.environment.InventoryRuntime.NOW

import com.github.oinsio.gnomish.app.port.run.BoxRemovalReport.Result
import com.github.oinsio.gnomish.app.port.run.BoxScope
import com.github.oinsio.gnomish.app.port.run.BoxScopeAmbiguousException
import com.github.oinsio.gnomish.app.port.run.BoxSelection
import com.github.oinsio.gnomish.app.port.run.ContainerRuntimeUnavailableException
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import java.time.Duration
import spock.lang.Specification

/**
 * FR19 of model-task-run-aggregate (design D21): the operator's removal takes whole boxes of exactly
 * the scope and the age it is given, and a dry run changes nothing. {@code
 * BoxInventoryRunningRemovalSpec} covers each box's own removal.
 */
class BoxInventoryRemovalSpec extends Specification {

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

    // Scenario: sandbox/sandbox-lifecycle / A removal takes whole boxes of one scope
    def "FR19: the removal of one project takes every object of its stopped boxes and remnants, and every object of the other project stays"() {
        given:
        host.box('p1', 't1', 'a1').box('p1', 't2', 'b2', kinds: ['vol', 'net']).box('p2', 't3', 'c3')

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
            ['t2', Result.REMOVED]
        ]
        !report.anyLeft()
        host.names() == of('t3', 'c3') as Set
    }

    // Scenario: sandbox/sandbox-lifecycle / A task key of two projects needs its project
    def "FR19: a task key two projects carry, given no project, is refused with both identities and nothing is removed"() {
        given:
        host.box('p1', 't1', 'a1').box('p2', 't1', 'b2')
        def before = host.names()

        when:
        inventory()."${method}"(scope('t1', null))

        then:
        def refusal = thrown(BoxScopeAmbiguousException)
        refusal.projects() == ['p1', 'p2']
        host.names() == before

        where:
        method << ['remove', 'preview']
    }

    def "FR19: a task key narrowed by its project removes that project's box only"() {
        given:
        host.box('p1', 't1', 'a1').box('p2', 't1', 'b2')

        when:
        def report = inventory().remove(scope('t1', 'p2'))

        then:
        report.entries()*.result() == [Result.REMOVED]
        host.names() == of('t1', 'a1') as Set
    }

    def "FR19: a task key of one project, given no project, removes its boxes of every role"() {
        given:
        host.box('p1', 't1', 'a1').box('p1', 't1-j', 'b2', kinds: ['vol']).box('p1', 't9', 'c3', kinds: ['vol'])

        when:
        def report = inventory().remove(scope('t1', null))

        then:
        report.entries()*.box()*.role() == ['main', 'judge']
        host.names() == ['gnomish-vol-t9-c3'] as Set
    }

    // Scenario: sandbox/sandbox-lifecycle / A dry run removes nothing
    def "FR19: a dry run names each box it would remove with its project and task, and stops or removes nothing"() {
        given:
        host.box('p1', 't1', 'a1').box('p1', 't2', 'b2', running: true)
        def before = host.names()

        when:
        def report = inventory().preview(scope(null, 'p1', false, [includeRunning: include]))

        then:
        report.entries().collect {
            [
                it.box().projectId(),
                it.box().taskKey(),
                it.result()
            ]
        } == [
            [
                'p1',
                't1',
                Result.WOULD_REMOVE
            ],
            ['p1', 't2', running]
        ]
        host.names() == before
        host.objects['gnomish-box-t2-b2'].running
        host.runs.every {
            !(it[0] in ['stop', 'rm', 'logs']) && !it.contains('rm')
        }

        where:
        include || running
        false || Result.SKIPPED_RUNNING
        true || Result.WOULD_REMOVE
    }

    // Scenario: sandbox/sandbox-lifecycle / A scope that names nothing succeeds
    def "FR19: a scope that matches no box removes nothing and reports no entry"() {
        given:
        host.box('p1', 't1', 'a1')

        when:
        def report = inventory().remove(scope('t9', null))

        then:
        report.entries().isEmpty()
        !report.anyLeft()
        host.names() == of('t1', 'a1') as Set
    }

    // Scenario: sandbox/sandbox-lifecycle / An age narrows the scope
    def "FR19: a removal of the whole host older than seven days leaves a box two days old and does not report it"() {
        given:
        host.box('p1', 't1', 'a1', age: Duration.ofDays(2)).box('p2', 't2', 'b2', age: Duration.ofDays(8))

        when:
        def report = inventory().remove(scope(null, null, true, [olderThan: Duration.ofDays(7)]))

        then:
        report.entries().collect {
            [
                it.box().taskKey(),
                it.result()
            ]
        } == [['t2', Result.REMOVED]]
        host.names() == of('t1', 'a1') as Set
    }

    // Scenario: sandbox/sandbox-lifecycle / An unrecognized object goes only with the whole host
    def "FR19: an object whose labels carry no project is left by a removal of a task or a project, and the whole host removes it by its own name"() {
        given:
        host.box('p1', 't1', 'a1')
                .hold('gnomish-box-t1-zz', ObjectKind.CONTAINER, InventoryRuntime.stamp('p1', 't1') - [(FactoryDockerLabels.PROJECT_LABEL): 'p1'])
                .hold('stray-vol', ObjectKind.VOLUME, [(FactoryDockerLabels.FACTORY_LABEL): 'true'])
                .hold('stray-net', ObjectKind.NETWORK, [(FactoryDockerLabels.FACTORY_LABEL): 'true'])

        when:
        inventory().remove(narrow)

        then:
        host.names() == [
            'gnomish-box-t1-zz',
            'stray-vol',
            'stray-net'
        ] as Set

        when:
        def report = inventory().remove(scope(null, null, true))

        then:
        report.entries().collect {
            [
                it.box().objects(),
                it.box().recognized(),
                it.result()
            ]
        } == [
            [
                ['gnomish-box-t1-zz'],
                false,
                Result.REMOVED
            ],
            [
                ['stray-vol'],
                false,
                Result.REMOVED
            ],
            [
                ['stray-net'],
                false,
                Result.REMOVED
            ]
        ]
        host.names().isEmpty()
        host.runs.contains(DockerCommands.removeVolume('stray-vol'))

        where:
        narrow << [
            scope('t1', null),
            scope(null, 'p1')
        ]
    }

    def "FR19: a runtime that cannot be reached for the listing removes nothing"() {
        given:
        host.box('p1', 't1', 'a1')
        host.listingRefused = true

        when:
        inventory()."${method}"(scope(null, 'p1'))

        then:
        thrown(ContainerRuntimeUnavailableException)
        host.names() == of('t1', 'a1') as Set

        where:
        method << ['remove', 'preview']
    }
}
