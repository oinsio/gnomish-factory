package com.github.oinsio.gnomish.domain.pipeline

import spock.lang.Specification

/**
 * TransitionGraphRule: the law's transition graph over the main line and the side stages is
 * refused when it is provably broken (design D3 of add-signal-transitions): a rule or an exit
 * naming no declared stage, a side stage no path from the start reaches, stages with no path to
 * the end, a cycle of exits alone. Each refusal is located and reads as what is wrong, where, and
 * one way to fix it (UX1); the checks are linear in stages plus rules (NFR-P1). The same refusals
 * through the real loader are {@code PipelineLoaderTransitionGraphSpec}'s.
 * Implements FR3, NFR-P1, UX1 of add-signal-transitions.
 */
class TransitionGraphRuleSpec extends Specification {

    private static StageDefinition stage(String name, List<TransitionRule> rules = [], StageExit exit = null) {
        new StageDefinition(
                name, "Purpose of $name", [], [],
                new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'some-model', [:]),
                "stages/$name/instructions.md", [], new AutonomyLimits(3), AdvancementMode.AUTO,
                false, null, rules, Optional.ofNullable(exit))
    }

    private static StageDefinition side(String name, String exit, List<TransitionRule> rules = []) {
        stage(name, rules, StageExit.fromWire(exit))
    }

    private static TransitionRule rule(String signal, String target) {
        new TransitionRule(new Signal(signal), target, [SignalSource.STAGE] as Set, OptionalInt.empty(), Optional.empty())
    }

    private static PipelineDefinition model(List<StageDefinition> mainLine, List<StageDefinition> sideStages = []) {
        new PipelineDefinition(SchemaVersionRule.SUPPORTED_VERSION, new AutonomyLimits(3), mainLine, null, [], [], sideStages)
    }

    /** plan, then review, whose {@code reviewRules} may enter the side stages. */
    private static List<StageDefinition> mainLine(List<TransitionRule> reviewRules = []) {
        [
            stage('plan'),
            stage('review', reviewRules)
        ]
    }

    private static List<ConfigError> validate(PipelineDefinition model) {
        TransitionGraphRule.validate(model)
    }

    private static ConfigError unreachable(String name) {
        new ConfigError('pipeline.yaml', "side[$name]",
                "side stage '$name' is reached by no path from the start of the pipeline: no rule or exit of a " +
                "reachable stage leads to it; add a rule whose 'goto' is '$name' to a stage the pipeline reaches, " +
                "or remove '$name'")
    }

    private static ConfigError withoutEnd(String quoted, String located) {
        new ConfigError("stages/$located/stage.yaml", 'exit',
                "stages $quoted have no path to the end of the pipeline: every exit and rule of them leads only " +
                'to one another; give one of them an exit that reaches the end, or a rule to a stage that does')
    }

    private static ConfigError exitCycle(String quoted, String located) {
        new ConfigError("stages/$located/stage.yaml", 'exit',
                "stages $quoted form a cycle of exits with no transition rule on it, so a task would loop without " +
                'end; a cycle must pass a transition rule, which is counted: give one of these stages an exit that ' +
                'leaves the cycle')
    }

    private static ConfigError undeclaredGoto(String stage, String signal, String target) {
        new ConfigError("stages/$stage/stage.yaml", "on.${signal}.goto",
                "the rule for signal '$signal' of stage '$stage' goes to '$target', which is in neither 'stages' " +
                "nor 'side' of pipeline.yaml; name a declared stage in 'goto', or declare '$target'")
    }

    private static ConfigError undeclaredExit(String stage, String target) {
        new ConfigError("stages/$stage/stage.yaml", 'exit',
                "the exit of side stage '$stage' names '$target', which is in neither 'stages' nor 'side' of " +
                "pipeline.yaml; name a declared stage or 'end', or declare '$target'")
    }

    // --- sound graphs --------------------------------------------------------

    // FR3: a pipeline with no rule and no side stage is the main line alone, which is sound
    def "a main line with no rule and no side stage yields no error"() {
        expect:
        validate(model(mainLine())) == []
    }

    // FR3: a side stage entered by a rule, leaving by its exit, and a backward rule are sound
    def "a side stage entered by a rule and a backward rule yield no error"() {
        given:
        def law = model(mainLine([
            rule('needs-revision', 'plan'),
            rule('plan-invalid', 'revise-plan')
        ]), [side('revise-plan', 'review')])

        expect:
        validate(law) == []
    }

    // FR3: a cycle that passes a transition rule is counted, so it is legal
    def "a cycle that passes a rule yields no error"() {
        given: 'a exits to b, and b goes back to a by a rule'
        def law = model(mainLine([rule('detour', 'a')]), [
            side('a', 'b'),
            side('b', 'end', [rule('again', 'a')])
        ])

        expect:
        validate(law) == []
    }

    // FR3: an empty main line has no start; StageOrderRule refuses it, this rule stays silent
    def "an empty main line yields no error, whatever its side stages"() {
        expect:
        validate(model([], [side('orphan', 'end')])) == []
    }

    // --- an unreachable stage ------------------------------------------------

    // Scenario: pipeline/pipeline-config / An unreachable side stage is rejected
    def "FR3: a side stage targeted by no rule and the exit of no stage is refused, naming it and saying to add a rule or remove it"() {
        when:
        def errors = validate(model(mainLine(), [side('orphan', 'end')]))

        then: 'what: reached by no path; where: its side entry of pipeline.yaml; fix: a rule to it, or remove it'
        errors == [unreachable('orphan')]
        errors[0].message().contains("side stage 'orphan' is reached by no path from the start")
        errors[0].where() == 'side[orphan]'
        errors[0].message().contains("add a rule whose 'goto' is 'orphan'")
        errors[0].message().contains("or remove 'orphan'")
    }

    // FR3: a stage reached only from an unreachable stage is itself unreachable
    def "FR3: a side stage entered only from an unreachable side stage is refused too"() {
        given: 'a exits to b, and c enters a by a rule, but nothing reaches a or c'
        def law = model(mainLine(), [
            side('a', 'b'),
            side('b', 'end'),
            side('c', 'end', [rule('go', 'a')])
        ])

        expect:
        validate(law) == [
            unreachable('a'),
            unreachable('b'),
            unreachable('c')
        ]
    }

    // --- no way to the end ---------------------------------------------------

    // Scenario: pipeline/pipeline-config / A stage with no way to the end is rejected
    def "FR3: two side stages that exit to each other with no rule leaving them are refused, naming both"() {
        given: 'review enters a; a and b exit to each other'
        def law = model(mainLine([rule('detour', 'a')]), [
            side('a', 'b'),
            side('b', 'a')
        ])

        when:
        def errors = validate(law)

        then: 'one error for the trapped pair, then the cycle of exits it also forms'
        errors == [
            withoutEnd("'a', 'b'", 'a'),
            exitCycle("'a' -> 'b' -> 'a'", 'a')
        ]

        and: 'what: no path to the end; where: both stages, on the first one exit; fix: an exit that reaches the end'
        errors[0].message().startsWith("stages 'a', 'b' have no path to the end of the pipeline")
        errors[0].file() == 'stages/a/stage.yaml'
        errors[0].where() == 'exit'
        errors[0].message().contains('give one of them an exit that reaches the end')
    }

    // FR3: stages trapped apart are one error each; stages joined by an edge are one group
    def "FR3: each connected group of trapped stages is one error, naming its stages in declaration order"() {
        given: 'a and b trap each other; c leads into d, which traps itself by a rule'
        def law = model(mainLine([
            rule('to-b', 'b'),
            rule('to-c', 'c')
        ]), [
            side('a', 'b'),
            side('b', 'a'),
            side('c', 'd'),
            side('d', 'end', [rule('again', 'd')]),
        ])

        expect: 'd exits to the end, so only a and b are trapped'
        validate(law) == [
            withoutEnd("'a', 'b'", 'a'),
            exitCycle("'a' -> 'b' -> 'a'", 'a')
        ]

        when: 'd exits to itself instead, so c and d are trapped too'
        def trapped = model(law.stages(), [
            side('a', 'b'),
            side('b', 'a'),
            side('c', 'd'),
            side('d', 'd', [rule('again', 'd')]),
        ])

        then:
        validate(trapped) == [
            withoutEnd("'a', 'b'", 'a'),
            withoutEnd("'c', 'd'", 'c'),
            exitCycle("'a' -> 'b' -> 'a'", 'a'),
            exitCycle("'d' -> 'd'", 'd')
        ]
    }

    // FR3: a group names its stages in declaration order, not in the order the edges join them
    def "FR3: a trapped group joined out of declaration order names its stages in declaration order"() {
        given: 'a exits to c, c to b, b back to c'
        def law = model(mainLine([rule('detour', 'a')]), [
            side('a', 'c'),
            side('b', 'c'),
            side('c', 'b')
        ])

        expect:
        validate(law) == [
            withoutEnd("'a', 'b', 'c'", 'a'),
            exitCycle("'c' -> 'b' -> 'c'", 'c')
        ]
    }

    // FR3: a rule leaving a trap of exits is a way to the end
    def "FR3: a stage whose exit loops but whose rule reaches the end is not refused as having no way to the end"() {
        given:
        def law = model(mainLine([rule('detour', 'a')]), [
            side('a', 'a', [rule('done', 'review')])
        ])

        expect: 'only the cycle of exits is refused'
        validate(law) == [exitCycle("'a' -> 'a'", 'a')]
    }

    // FR3: what is not provable is not refused: an unknown exit is taken to reach the end
    def "FR3: a side stage declaring no exit is not refused by this rule (the manifest check refuses it)"() {
        given: 'a declares no exit, and b exits to a'
        def law = model(mainLine([
            rule('detour', 'a'),
            rule('other', 'b')
        ]), [stage('a'), side('b', 'a')])

        expect:
        validate(law) == []
    }

    // FR3: a blank goto is the structural tier's refusal; here it is an unknown edge, not an error
    def "FR3: a rule with a #declared goto yields no error of this rule and counts as a way to the end"() {
        given: 'a exits to itself; its only other way out is the rule with no target'
        def law = model(mainLine([rule('detour', 'a')]), [
            side('a', 'a', [rule('out', target)])
        ])

        expect: 'only the cycle of exits'
        validate(law) == [exitCycle("'a' -> 'a'", 'a')]

        where:
        declared | target
        'missing' | ''
        'blank' | ' '
    }

    // --- an undeclared target ------------------------------------------------

    // Scenario: pipeline/pipeline-config / A rule that targets an undeclared stage is rejected
    def "FR3: a rule whose goto names a stage in neither list is refused, naming the stage, the signal and the target"() {
        when:
        def errors = validate(model(mainLine([
            rule('needs-revision', 'nowhere')
        ])))

        then: 'one error, and no cascade'
        errors == [
            undeclaredGoto('review', 'needs-revision', 'nowhere')
        ]

        and: "what: an undeclared target; where: review's manifest, the rule's goto; fix: name a declared stage"
        errors[0].file() == 'stages/review/stage.yaml'
        errors[0].where() == 'on.needs-revision.goto'
        errors[0].message().contains("the rule for signal 'needs-revision' of stage 'review' goes to 'nowhere'")
        errors[0].message().contains("name a declared stage in 'goto', or declare 'nowhere'")
    }

    // FR3: a side stage's only way out through an undeclared target is the target's error alone
    def "FR3: a side stage whose only way out names an undeclared stage yields the target's error alone"() {
        given:
        def law = model(mainLine([
            rule('to-a', 'a'),
            rule('to-b', 'b')
        ]), [
            side('a', 'a', [rule('out', 'nowhere')]),
            side('b', 'nowhere')
        ])

        expect: "a's exit loops, so its cycle is refused; nothing is refused as having no way to the end"
        validate(law) == [
            undeclaredGoto('a', 'out', 'nowhere'),
            undeclaredExit('b', 'nowhere'),
            exitCycle("'a' -> 'a'", 'a')
        ]
    }

    // --- a cycle of exits ----------------------------------------------------

    // Scenario: pipeline/pipeline-config / A cycle of exits alone is rejected
    def "FR3: side stages cycling through their exits with no rule on the cycle are refused, naming the cycle"() {
        given: 'a and b exit to each other; a rule leaves a, so the end is reachable'
        def law = model(mainLine([rule('detour', 'a')]), [
            side('a', 'b', [rule('escape', 'review')]),
            side('b', 'a')
        ])

        when:
        def errors = validate(law)

        then:
        errors == [
            exitCycle("'a' -> 'b' -> 'a'", 'a')
        ]

        and: 'what: a cycle of exits; where: its stages, on the first one exit; fix: pass a counted rule'
        errors[0].message().startsWith("stages 'a' -> 'b' -> 'a' form a cycle of exits with no transition rule on it")
        errors[0].file() == 'stages/a/stage.yaml'
        errors[0].where() == 'exit'
        errors[0].message().contains('a cycle must pass a transition rule, which is counted')
    }

    // FR3: a cycle is reported once, from where its walk entered it, without the tail leading in
    def "FR3: a cycle entered from a tail, and walked again from another stage, is reported once without the tail"() {
        given: 'c exits into the cycle a, b; d exits into it too'
        def law = model(mainLine([
            rule('to-c', 'c'),
            rule('to-d', 'd')
        ]), [
            side('c', 'a'),
            side('a', 'b', [rule('escape', 'review')]),
            side('b', 'a'),
            side('d', 'b')
        ])

        expect:
        validate(law) == [
            exitCycle("'a' -> 'b' -> 'a'", 'a')
        ]
    }

    // --- the four checks together --------------------------------------------

    // UX1: one pass reports every check, in the order of the four checks
    def "a law broken for every check yields the four errors in check order"() {
        given:
        def law = model(mainLine([
            rule('lost', 'nowhere'),
            rule('to-a', 'a')
        ]), [
            side('a', 'a'),
            side('orphan', 'end')
        ])

        expect:
        validate(law) == [
            undeclaredGoto('review', 'lost', 'nowhere'),
            unreachable('orphan'),
            withoutEnd("'a'", 'a'),
            exitCycle("'a' -> 'a'", 'a')
        ]
    }

    // NFR-R1: the returned list is immutable
    def "the returned error list is immutable"() {
        when:
        validate(model(mainLine(), [side('orphan', 'end')])).add(unreachable('x'))

        then:
        thrown(UnsupportedOperationException)
    }

    // --- performance ---------------------------------------------------------

    // Scenario: pipeline/pipeline-config / A thirty-stage pipeline is checked quickly
    def "NFR-P1: a pipeline of thirty stages and sixty rules is checked in under 50 ms"() {
        given: 'twenty main-line stages and ten side stages; every stage has two rules'
        List<String> sideNames = (0..<10).collect { "side-$it".toString() }
        List<StageDefinition> main = (0..<20).collect { int i ->
            stage("main-$i", [
                rule('to-side', sideNames[i % 10]),
                rule('back', 'main-0')
            ])
        }
        List<StageDefinition> sides = (0..<10).collect { int i ->
            side(sideNames[i], i == 9 ? 'end' : sideNames[i + 1], [
                rule('to-main', "main-${i * 2}".toString()),
                rule('to-side', sideNames[(i + 3) % 10])
            ])
        }
        def law = model(main, sides)

        when: 'five runs, so the smallest time is that of a warmed JVM, as M1 states its bound'
        def runs = (1..5).collect {
            long started = System.nanoTime()
            def found = validate(law)
            [errors: found, millis: (System.nanoTime() - started).intdiv(1_000_000)]
        }
        def errors = runs.first().errors
        long elapsedMillis = runs*.millis.min()

        then:
        errors == []
        (main + sides).sum { it.transitionRules().size() } == 60
        elapsedMillis < 50
    }
}
