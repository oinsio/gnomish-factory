package com.github.oinsio.gnomish.domain.pipeline

import spock.lang.Specification

/**
 * ArtifactGraphRule, the path walk of design D4 of add-signal-transitions: the rule walks the
 * transition graph (main line, side stages, every exit and every rule) from the start with the set
 * of outputs produced for certain, keeps the intersection where paths meet, and repeats until the
 * sets stop changing. A required internal input missing from its stage's set is a located error
 * naming the stage, the id, one path on which no stage produces it, and the way out (make the
 * input optional or declare a producer on that path); an optional input needs no producer on any
 * path. A stage no path reaches is TransitionGraphRule's to refuse, and has no path error here.
 * Implements FR4 of add-signal-transitions.
 */
class ArtifactGraphPathSpec extends Specification {

    private static StageDefinition stage(
            String name, List<ArtifactInput> inputs, List<String> outputIds,
            List<TransitionRule> rules = [], StageExit exit = null) {
        new StageDefinition(
                name, "Purpose of $name", inputs, outputIds.collect {
                    new ArtifactOutput(it)
                },
                new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'some-model', [:]),
                "stages/$name/instructions.md", [], new AutonomyLimits(3), AdvancementMode.AUTO,
                false, null, rules, Optional.ofNullable(exit))
    }

    private static StageDefinition side(
            String name, List<ArtifactInput> inputs, List<String> outputIds, String exit,
            List<TransitionRule> rules = []) {
        stage(name, inputs, outputIds, rules, StageExit.fromWire(exit))
    }

    private static TransitionRule rule(String signal, String target) {
        new TransitionRule(new Signal(signal), target, [SignalSource.STAGE] as Set, OptionalInt.empty(), Optional.empty())
    }

    private static ArtifactInput required(String id) {
        new ArtifactInput.Internal(id)
    }

    private static ArtifactInput optional(String id) {
        new ArtifactInput.Internal(id, true)
    }

    private static List<ConfigError> validate(List<StageDefinition> mainLine, List<StageDefinition> sideStages = []) {
        ArtifactGraphRule.validate(new PipelineDefinition(
                        SchemaVersionRule.SUPPORTED_VERSION, new AutonomyLimits(3), mainLine, null, [], [], sideStages))
    }

    private static ConfigError noProducerOnPath(String consumer, String id, String path, String producers) {
        new ConfigError("stages/$consumer/stage.yaml", "inputs[$id]",
                "required internal input '$id' of stage '$consumer' has no producer on the path $path: " +
                "only $producers produces it; mark the input 'optional: true', or declare a producer of " +
                "'$id' on that path" as String)
    }

    // Scenario: pipeline/pipeline-config / A required input with no producer on one path is rejected
    def "a rule that skips the only producer of a required input is a located error naming the path"() {
        given: 'review-code may jump to archive past fix-code, the only producer of code-fix'
        def mainLine = [
            stage('implement', [], ['code']),
            stage('review-code', [required('code')], ['code-review'], [rule('clean', 'archive')]),
            stage('fix-code', [required('code-review')], ['code-fix']),
            stage('archive', [required('code-fix')], []),
        ]

        expect: 'one error at archive naming code-fix, the skipping path and the two ways out'
        validate(mainLine) == [
            noProducerOnPath('archive', 'code-fix', "'implement' -> 'review-code' -> 'archive'", "stage 'fix-code'")
        ]
    }

    // Scenario: pipeline/pipeline-config / An optional input may be produced by a later stage
    def "an optional input produced by a later stage is accepted"() {
        given: 'implement reads the code-review of a later review-code, which may send it back'
        def mainLine = [
            stage('implement', [optional('code-review')], ['code']),
            stage('review-code', [required('code')], ['code-review'], [
                rule('needs-revision', 'implement')
            ]),
        ]

        expect:
        validate(mainLine) == []
    }

    def "the same input declared required is a located error on the main-line path"() {
        given:
        def mainLine = [
            stage('implement', [required('code-review')], ['code']),
            stage('review-code', [required('code')], ['code-review'], [
                rule('needs-revision', 'implement')
            ]),
        ]

        expect: 'the start itself is the path that has no producer'
        validate(mainLine) == [
            noProducerOnPath('implement', 'code-review', "'implement'", "stage 'review-code'")
        ]
    }

    // Scenario: pipeline/pipeline-config / A required input is available where every path meets
    def "a required input produced on both paths that meet is accepted (#label)"() {
        expect:
        validate(mainLine, sideStages) == []

        where:
        label | mainLine | sideStages
        'a side detour rejoins the main line' | [
            stage('plan', [], ['plan-doc']),
            stage('implement', [required('plan-doc')], ['code'], [rule('polish', 'polish')]),
            stage('review', [
                required('code'),
                required('plan-doc')
            ], []),
        ] | [
            side('polish', [required('code')], ['polish-notes'], 'review')
        ]
        'a loop back re-enters a stage' | [
            stage('plan', [], ['plan-doc']),
            stage('implement', [
                required('plan-doc'),
                optional('review-report')
            ], ['code']),
            stage('review', [required('code')], ['review-report'], [
                rule('needs-revision', 'implement')
            ]),
            stage('archive', [
                required('review-report'),
                required('code')
            ], []),
        ] | []
        'two rules to one side stage from producers of its input' | [
            stage('implement', [], ['code'], [rule('stuck', 'help')]),
            stage('review', [required('code')], ['review-report'], [rule('stuck', 'help')]),
        ] | [
            side('help', [required('code')], [], 'end')
        ]
    }

    def "where a path with a producer meets one without, the input is missing (#label)"() {
        expect:
        validate(mainLine, sideStages) == expected

        where:
        label | mainLine | sideStages || expected
        'a side stage produces on one path only' | [
            stage('implement', [], ['code'], [rule('revise', 'revise')]),
            stage('review', [required('revision')], []),
        ] | [
            side('revise', [required('code')], ['revision'], 'review')
        ] || [
            noProducerOnPath('review', 'revision', "'implement' -> 'review'", "stage 'revise'")
        ]
        'a side stage reads what only a later stage produces' | [
            stage('plan', [], ['plan-doc'], [rule('ask', 'clarify')]),
            stage('implement', [required('plan-doc')], ['code']),
        ] | [
            side('clarify', [required('code')], [], 'implement')
        ] || [
            noProducerOnPath('clarify', 'code', "'plan' -> 'clarify'", "stage 'implement'")
        ]
        'the path with the producer arrives first, the longer one without it after the join was left' | [
            stage('start', [], [], [rule('shortcut', 'produce')]),
            stage('first', [], []),
            stage('second', [], []),
            stage('third', [], []),
            stage('join', [], []),
            stage('after', [required('x')], []),
        ] | [
            side('produce', [], ['x'], 'join')
        ] || [
            noProducerOnPath('after', 'x', "'start' -> 'first' -> 'second' -> 'third' -> 'join' -> 'after'",
            "stage 'produce'")
        ]
        'the search for the path passes a stage that exits to the end' | [
            stage('start', [], [], [rule('detour', 'detour')]),
            stage('last', [], []),
        ] | [
            side('detour', [], [], 'target'),
            side('target', [required('x')], [], 'end', [rule('more', 'writer')]),
            side('writer', [], ['x'], 'end'),
        ] || [
            noProducerOnPath('target', 'x', "'start' -> 'detour' -> 'target'", "stage 'writer'")
        ]
        'a loop back through the start' | [
            stage('plan', [], ['plan-doc']),
            stage('implement', [required('review-report')], ['code']),
            stage('review', [required('code')], ['review-report'], [
                rule('needs-revision', 'plan')
            ]),
        ] | [] || [
            noProducerOnPath('implement', 'review-report', "'plan' -> 'implement'", "stage 'review'")
        ]
    }

    def "the inputs of every stage reachable through side stages are walked, the outputs of side stages produced"() {
        given: 'a side stage produces what a main-line stage after its exit requires'
        def mainLine = [
            stage('implement', [], ['code'], [rule('triage', 'triage')]),
            stage('review', [required('code')], [], [rule('replan', 'replan')]),
        ]
        def sideStages = [
            side('triage', [required('code')], ['triage-notes'], 'replan'),
            side('replan', [optional('triage-notes')], ['plan'], 'review'),
        ]

        expect: 'every reachable consumer is satisfied; replan reads triage-notes only optionally'
        validate(mainLine, sideStages) == []
    }

    def "a stage no path reaches has no path error: TransitionGraphRule refuses it"() {
        given: 'orphan is entered by no rule and no exit'
        def mainLine = [
            stage('implement', [], ['code'])
        ]
        def sideStages = [
            side('orphan', [required('notes')], [], 'end'),
            side('writer', [], ['notes'], 'end'),
        ]

        expect:
        validate(mainLine, sideStages) == []
    }

    def "an edge to an undeclared stage is not followed: TransitionGraphRule refuses it"() {
        given: 'implement goes to a stage nobody declared'
        def mainLine = [
            stage('implement', [], ['code'], [rule('lost', 'nowhere')]),
            stage('review', [required('code')], []),
        ]

        expect:
        validate(mainLine) == []
    }

    def "an empty main line has no start and no path error"() {
        expect: 'StageOrderRule refuses it; the first side stage is no start'
        validate([], [
            side('reader', [required('notes')], [], 'end'),
            side('writer', [], ['notes'], 'end'),
        ]) == []
    }

    def "an empty main line still has the structural reference errors"() {
        expect:
        validate([], [
            side('lonely', [required('notes')], ['notes'], 'end')
        ]) == [
            new ConfigError('stages/lonely/stage.yaml', 'inputs[notes]',
            "internal input references output id 'notes', which is produced by stage 'lonely' itself; " +
            'the producer must be another stage')
        ]
    }

    def "a thirty-stage pipeline with two rules back from most stages is walked quickly"() {
        given: 'each stage produces its own id and requires the previous one; two rules back each'
        def mainLine = (0..<30).collect { int i ->
            stage("s$i", i == 0 ? [] : [required("out${i - 1}")], ["out$i"],
            i < 2 ? [] : [
                rule('back', "s${i - 1}"),
                rule('restart', 's1')
            ])
        }

        when: 'five runs, so the smallest time is that of a warmed JVM, as M1 states its bound'
        def runs = (1..5).collect {
            long started = System.nanoTime()
            def found = validate(mainLine)
            [errors: found, millis: (System.nanoTime() - started).intdiv(1_000_000)]
        }
        def errors = runs.first().errors
        long elapsedMillis = runs*.millis.min()

        then:
        errors == []
        elapsedMillis < 50
    }
}
