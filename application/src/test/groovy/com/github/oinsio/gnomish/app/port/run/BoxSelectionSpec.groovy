package com.github.oinsio.gnomish.app.port.run

import java.time.Duration
import spock.lang.Specification

/**
 * FR18, FR19 of model-task-run-aggregate (design D21): the values of the box inventory refuse what
 * they forbid. A scope is exactly one, built by its one factory; a selection cannot be built without
 * a scope; a box of the inventory names its objects; a removal's entry names what it left exactly
 * when it left something.
 */
class BoxSelectionSpec extends Specification {

    static InventoriedBox box(String project = 'p1', String task = 't1') {
        new InventoriedBox(project, task, 'tracked', 'main', BoxCondition.STOPPED, ['gnomish-vol-t1-a1'], Duration.ofDays(1))
    }

    def "D21: the one factory builds the scope its options name"() {
        when:
        def scope = BoxScope.of(task, project, all)

        then:
        scope.class == type
        scope.covers('t1', 'p1') == coversOwn
        scope.covers('t1', 'p2') == coversOtherProject
        scope.covers('t2', 'p1') == coversOtherTask

        where:
        task | project | all || type | coversOwn | coversOtherProject | coversOtherTask
        't1' | null | false || BoxScope.OneTask | true | true | false
        't1' | 'p1' | false || BoxScope.OneTask | true | false | false
        null | 'p1' | false || BoxScope.WholeProject | true | false | true
        null | null | true || BoxScope.WholeHost | true | true | true
    }

    // Scenario: sandbox/sandbox-lifecycle / A stamped object outside a box goes with its project
    def "D21: an object outside a box is covered by the project and the task its labels carry, and one with no project only by the whole host"() {
        given:
        def scope = BoxScope.of(task, project, all)

        expect:
        scope.coversObject('t1', 'p1') == own
        scope.coversObject('t1', 'p2') == otherProject
        scope.coversObject('t2', 'p1') == otherTask
        scope.coversObject(null, 'p1') == noTask
        scope.coversObject('t1', null) == noProject
        scope.coversObject(null, null) == nothing

        where:
        task | project | all || own | otherProject | otherTask | noTask | noProject | nothing
        't1' | null | false || true | true | false | false | false | false
        't1' | 'p1' | false || true | false | false | false | false | false
        null | 'p1' | false || true | false | true | true | false | false
        null | null | true || true | true | true | true | true | true
    }

    def "D21: a task narrowed by its project keeps both"() {
        when:
        def scope = BoxScope.of('t1', 'p1', false) as BoxScope.OneTask

        then:
        scope.task() == 't1'
        scope.project() == 'p1'
        (BoxScope.of('t1', null, false) as BoxScope.OneTask).project() == null
        (BoxScope.of(null, 'p1', false) as BoxScope.WholeProject).project() == 'p1'
    }

    def "D21: the factory refuses no scope, --all beside another scope, and a blank value: #why"() {
        when:
        BoxScope.of(task, project, all)

        then:
        def refused = thrown(IllegalArgumentException)
        refused.message.contains(word)

        where:
        why | task | project | all || word
        'no scope' | null | null | false || 'a scope is required'
        '--all and a task' | 't1' | null | true || '--all cannot'
        '--all and a project' | null | 'p1' | true || '--all cannot'
        'a blank task' | ' ' | null | false || '--task needs'
        'a blank project' | 't1' | '' | false || '--project needs'
        'a blank project' | null | ' ' | false || '--project needs'
    }

    def "D21: a selection needs a scope, and refuses a negative age"() {
        when:
        new BoxSelection(null, null, false)

        then:
        thrown(NullPointerException)

        when:
        new BoxSelection(BoxScope.of(null, null, true), Duration.ofSeconds(-1), false)

        then:
        thrown(IllegalArgumentException)
    }

    def "D21: an age narrows to boxes strictly older, and a box of unknown age passes no narrowing"() {
        given:
        def selection = new BoxSelection(BoxScope.of(null, null, true), olderThan, false)

        expect:
        selection.admitsAge(Optional.ofNullable(age)) == admitted

        where:
        olderThan | age || admitted
        null | null || true
        null | Duration.ofDays(1) || true
        Duration.ofDays(7) | Duration.ofDays(2) || false
        Duration.ofDays(7) | Duration.ofDays(7) || false
        Duration.ofDays(7) | Duration.ofDays(8) || true
        Duration.ofDays(7) | null || false
    }

    def "D21: the plain selection of a scope has no age and leaves running boxes out, and a selection keeps what it was given"() {
        given:
        def scope = BoxScope.of(null, 'p1', false)
        def plain = BoxSelection.of(scope)
        def narrowed = new BoxSelection(scope, Duration.ofDays(3), true)

        expect:
        [
            plain.scope(),
            plain.olderThan(),
            plain.includeRunning()
        ] == [scope, null, false]
        [
            narrowed.scope(),
            narrowed.olderThan(),
            narrowed.includeRunning()
        ] == [
            scope,
            Duration.ofDays(3),
            true
        ]
    }

    def "FR18: a box of the inventory keeps what it was given"() {
        given:
        def box = new InventoriedBox('p1', 't1', 'manual', 'judge', BoxCondition.RUNNING, ['a', 'b'], Duration.ofHours(2))

        expect:
        [
            box.projectId(),
            box.taskKey(),
            box.mode(),
            box.role(),
            box.condition(),
            box.objects(),
            box.age()
        ] ==
        [
            'p1',
            't1',
            'manual',
            'judge',
            BoxCondition.RUNNING,
            ['a', 'b'],
            Duration.ofHours(2)
        ]
    }

    def "FR18: a box of the inventory has an object, and a recognized one its stamp"() {
        when:
        new InventoriedBox(project, task, mode, role, BoxCondition.REMNANT, objects, null)

        then:
        thrown(IllegalArgumentException)

        where:
        project | task | mode | role | objects
        'p1' | 't1' | 'tracked' | 'main' | []
        null | 't1' | 'tracked' | 'main' | ['x']
        'p1' | null | 'tracked' | 'main' | ['x']
        'p1' | 't1' | null | 'main' | ['x']
    }

    def "FR18: an unrecognized entry may carry no stamp, and says it is not recognized"() {
        given:
        def entry = new InventoriedBox(null, null, null, InventoriedBox.UNRECOGNIZED, BoxCondition.REMNANT, ['odd'], null)

        expect:
        !entry.recognized()
        entry.knownAge().isEmpty()
        box().recognized()
        box().knownAge() == Optional.of(Duration.ofDays(1))
    }

    def "FR19: an entry names the objects left exactly when the box left some"() {
        expect:
        new BoxRemovalReport.Entry(box(), BoxRemovalReport.Result.LEFT, ['gnomish-vol-t1-a1']).left() == ['gnomish-vol-t1-a1']
        BoxRemovalReport.Entry.of(box(), BoxRemovalReport.Result.REMOVED).left().isEmpty()

        when:
        new BoxRemovalReport.Entry(box(), result, left)

        then:
        thrown(IllegalArgumentException)

        where:
        result | left
        BoxRemovalReport.Result.LEFT | []
        BoxRemovalReport.Result.REMOVED | ['x']
    }

    def "FR19: a report says whether some box left an object"() {
        expect:
        new BoxRemovalReport(results.collect {
            it == BoxRemovalReport.Result.LEFT
            ? new BoxRemovalReport.Entry(box(), it, ['x'])
            : BoxRemovalReport.Entry.of(box(), it)
        }).anyLeft() == anyLeft

        where:
        results || anyLeft
        [] || false
        [
            BoxRemovalReport.Result.REMOVED,
            BoxRemovalReport.Result.SKIPPED_RUNNING
        ] || false
        [
            BoxRemovalReport.Result.REMOVED,
            BoxRemovalReport.Result.LEFT
        ] || true
    }

    def "FR19: an ambiguous task names every project"() {
        when:
        def refusal = new BoxScopeAmbiguousException('t1', ['p1', 'p2'])

        then:
        refusal.projects() == ['p1', 'p2']
        refusal.message.contains('p1, p2')
        refusal.message.contains('t1')
    }
}
