package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * FR9 of add-decision-arbiter (design D8, both amendments of 2026-12-07): {@link DecisionsInScope}
 * is the one answer to which of a task's decisions a prompt of one stage carries — task-scoped records
 * everywhere, a stage-scoped record only in the stage its {@code stage} field names, and no record a
 * later record's {@code supersedes} names, counted in the task's full list — kept in their
 * chronological order and carried verbatim.
 */
class DecisionsInScopeSpec extends Specification {

    private static TaskContext context(List<Decision> decisions) {
        new TaskContext('task-1', UntrustedText.tracker('title'), UntrustedText.tracker(''), decisions)
    }

    private static Decision task(String body, String stage = 'plan') {
        new Decision(body, stage, 'tracker', null, DecisionScope.TASK)
    }

    private static Decision staged(String body, String stage) {
        new Decision(body, stage, 'claude@built-in', null, DecisionScope.STAGE)
    }

    private static Decision overruling(String body, int number, DecisionScope scope = DecisionScope.TASK, String stage = 'build') {
        new Decision(body, stage, 'tracker', null, null, scope, number)
    }

    private static List<String> bodies(List<Decision> all, String stage) {
        DecisionsInScope.of(context(all), stage).records()*.body()
    }

    // FR9: a task-scoped record reaches every stage, whatever stage it was recorded in
    def "FR9: a task-scoped record is kept in every stage"() {
        expect:
        bodies([
            task('a', 'plan'),
            task('b', null)
        ], stage) == ['a', 'b']

        where:
        stage << ['plan', 'build', 'review']
    }

    // FR9: a stage-scoped record reaches its own stage only
    // Scenario: pipeline/stage-engine / Out-of-scope decision not injected
    def "FR9: a stage-scoped record of an earlier stage is left out of a later stage, and kept in its own"() {
        given:
        def all = [
            staged('plan wording', 'plan'),
            task('everywhere')
        ]

        expect:
        bodies(all, 'build') == ['everywhere']
        bodies(all, 'plan') == ['plan wording', 'everywhere']
    }

    // FR9, D8 (as amended 2026-12-07, task 5.3a): a stage scope without a stage never reaches the filter —
    // the record refuses the pair, and the branch reader reads it as task, which every stage carries
    def "FR9: a stage-scoped record naming no stage cannot be built, and its task reading is kept in every stage"() {
        when:
        staged('orphan', null)

        then:
        thrown(IllegalArgumentException)

        and: 'its task reading, as the branch reader rebuilds it, is kept in every stage'
        bodies([
            task('orphan', null),
            task('kept')
        ], stage) == ['orphan', 'kept']

        where:
        stage << ['plan', 'build']
    }

    // FR9: the superseded record is left out, the superseding one kept
    // Scenario: pipeline/stage-engine / Superseded decision excluded
    def "FR9: a record a later record supersedes is left out, and the superseding record kept"() {
        expect:
        bodies([
            task('first'),
            task('second'),
            overruling('third overrules the first', 1)
        ], 'build') ==
        [
            'second',
            'third overrules the first'
        ]
    }

    // FR9, D8: the number counts in the full list, never in the scope-filtered one
    def "FR9: the superseded number counts in the task's full list, before any scope is applied"() {
        given: 'record 1 is out of scope in build; record 3 names record 2 by its full-list number'
        def all = [
            staged('plan wording', 'plan'),
            task('old'),
            overruling('new', 2)
        ]

        expect:
        bodies(all, 'build') == ['new']
        bodies(all, 'plan') == ['plan wording', 'new']
    }

    // FR9, D8: a supersede removes its target whatever either record's scope
    def "FR9: a superseding record scoped to another stage still removes its target from this one"() {
        given:
        def all = [
            task('task-wide'),
            overruling('plan overrules it', 1, DecisionScope.STAGE, 'plan')
        ]

        expect:
        bodies(all, 'build') == []
        bodies(all, 'plan') == ['plan overrules it']
    }

    // FR9: a chain leaves only its last link; two records naming one target remove it once
    def "FR9: a superseded record that itself superseded one leaves both earlier records out"() {
        expect:
        bodies([
            task('a'),
            overruling('b', 1),
            overruling('c', 2),
            overruling('d', 1)
        ], 'build') == ['c', 'd']
    }

    // FR9: the kept records are the context's own values, in order, and the view is unmodifiable
    def "FR9: the kept records are carried verbatim, in chronological order, unmodifiable"() {
        given:
        def first = task('first')
        def second = staged('second', 'build')

        when:
        def kept = DecisionsInScope.of(context([first, second]), 'build').records()

        then:
        kept == [first, second]
        kept[0].is(first)

        when:
        kept.add(task('more'))

        then:
        thrown(UnsupportedOperationException)
    }

    // FR9: a task with no decisions keeps none
    def "FR9: no decisions keep none"() {
        expect:
        DecisionsInScope.of(context([]), 'build').records().isEmpty()
    }

    // FR8, FR9 (D8 as amended 2026-12-07, task 5.4a): the one owner of the superseded set
    def "FR9: supersededBy maps each superseded record to the first later record naming it"() {
        expect:
        DecisionsInScope.supersededBy(all) == expected

        where:
        all || expected
        [] || [:]
        [task('a'), task('b')] || [:]
        [
            task('a'),
            task('b'),
            task('c'),
            overruling('d', 3)
        ] || [3: 4]
        [
            task('a'),
            overruling('b', 1),
            overruling('c', 1)
        ] || [1: 2]
        [
            task('a'),
            overruling('b', 1),
            overruling('c', 2)
        ] || [1: 2, 2: 3]
    }
}
