package com.github.oinsio.gnomish.adapter.pipeline

import com.github.oinsio.gnomish.domain.pipeline.LoadOutcome
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * The transition graph refused through the real {@link PipelineLoader} when it is provably broken
 * (design D3 of add-signal-transitions): the loader runs {@code TransitionGraphRule} over the main
 * line and the side stages, and each refusal reaches the author as one rendered line saying what
 * is wrong, where, and one way to fix it (UX1). The rule's cases in full, and the thirty-stage
 * bound, are {@code TransitionGraphRuleSpec}'s.
 * Implements FR3, UX1 of add-signal-transitions.
 */
class PipelineLoaderTransitionGraphSpec extends Specification implements InvalidFixtureSupport {

    @TempDir
    Path root

    Path getRoot() {
        root
    }

    /**
     * Main line plan then review; {@code side} the {@code pipeline.yaml} side list; {@code review}
     * appended to review's manifest; {@code sides} each side stage's name to its manifest extra.
     */
    private void writeTree(String review, Map<String, String> sides = [:]) {
        write('config.yaml', 'schemaVersion: "1"\nautonomy:\n  attemptLimit: 2\n')
        String side = sides ? 'side:\n' + sides.keySet().collect {
            "  - ${it}\n"
        }.join('') : ''
        write('pipeline.yaml', 'stages:\n  - plan\n  - review\n' + side)
        writeStage('plan', '')
        writeStage('review', review)
        sides.each { name, extra -> writeStage(name, extra) }
    }

    private void writeStage(String name, String extra) {
        write("stages/${name}/stage.yaml", """\
purpose: ${name} the work
executor:
  type: agent-cli
  model: ${name}-model
instructions: stages/${name}/instructions.md
verify:
  - type: command
    command: echo ok
advancement: auto
""" + extra)
        write("stages/${name}/instructions.md", "${name} it\n")
    }

    private static String rules(Map<String, String> targets) {
        'on:\n' + targets.collect { signal, target ->
            "  ${signal}:\n    goto: ${target}\n    by: [stage]\n"
        }.join('')
    }

    private List<String> rendered() {
        loadInvalid().collect { it.render().forConsole() }
    }

    // FR3: a sound graph with a side stage and a backward rule loads
    def "FR3: review entering a side stage that exits back, and a backward rule, load"() {
        given:
        writeTree(rules('needs-revision': 'plan', 'plan-invalid': 'revise-plan'), ['revise-plan': 'exit: review\n'])

        expect:
        PipelineLoader.load(root, [:], TrackerValidatorStub.acceptingGithubActions()) instanceof LoadOutcome.Loaded
    }

    // Scenario: pipeline/pipeline-config / An unreachable side stage is rejected
    def "FR3: a side stage no rule targets and no stage exits to fails the load, naming it and saying to add a rule or remove it"() {
        given:
        writeTree('', ['orphan': 'exit: end\n'])

        expect: 'what: reached by no path; where: its side entry; fix: a rule that targets it, or remove it'
        rendered() == [
            "pipeline.yaml: side[orphan]: side stage 'orphan' is reached by no path from the start of the " +
            "pipeline: no rule or exit of a reachable stage leads to it; add a rule whose 'goto' is 'orphan' to " +
            "a stage the pipeline reaches, or remove 'orphan'"
        ]
    }

    // Scenario: pipeline/pipeline-config / A stage with no way to the end is rejected
    def "FR3: two side stages exiting to each other with no rule leaving them fail the load, naming both"() {
        given:
        writeTree(rules('detour': 'a'), ['a': 'exit: b\n', 'b': 'exit: a\n'])

        expect: 'what: no path to the end; where: both stages, on a exit; fix: an exit that reaches the end'
        rendered().contains(
                "stages/a/stage.yaml: exit: stages 'a', 'b' have no path to the end of the pipeline: every exit " +
                'and rule of them leads only to one another; give one of them an exit that reaches the end, or a ' +
                'rule to a stage that does')
    }

    // Scenario: pipeline/pipeline-config / A rule that targets an undeclared stage is rejected
    def "FR3: a rule whose goto names a stage in neither list fails the load, naming the stage, the signal and the target"() {
        given:
        writeTree(rules('needs-revision': 'nowhere'))

        expect: "what: an undeclared target; where: review's rule goto; fix: name a declared stage"
        rendered() == [
            "stages/review/stage.yaml: on.needs-revision.goto: the rule for signal 'needs-revision' of stage " +
            "'review' goes to 'nowhere', which is in neither 'stages' nor 'side' of pipeline.yaml; name a declared " +
            "stage in 'goto', or declare 'nowhere'"
        ]
    }

    // FR3: a side stage's exit is a target like a rule's goto
    def "FR3: a side stage whose exit names a stage in neither list fails the load, naming the stage and the exit"() {
        given:
        writeTree(rules('detour': 'a'), ['a': 'exit: nowhere\n'])

        expect:
        rendered() == [
            "stages/a/stage.yaml: exit: the exit of side stage 'a' names 'nowhere', which is in neither 'stages' " +
            "nor 'side' of pipeline.yaml; name a declared stage or 'end', or declare 'nowhere'"
        ]
    }

    // Scenario: pipeline/pipeline-config / A cycle of exits alone is rejected
    def "FR3: side stages cycling through their exits with no rule on the cycle fail the load, naming the cycle"() {
        given: 'a rule leaves a, so the end is reachable, but the exits a, b form a cycle'
        writeTree(rules('detour': 'a'), ['a': 'exit: b\n' + rules('escape': 'review'), 'b': 'exit: a\n'])

        expect: 'what: a cycle of exits; where: its stages, on a exit; fix: a cycle must pass a counted rule'
        rendered() == [
            "stages/a/stage.yaml: exit: stages 'a' -> 'b' -> 'a' form a cycle of exits with no transition rule on " +
            'it, so a task would loop without end; a cycle must pass a transition rule, which is counted: give one ' +
            'of these stages an exit that leaves the cycle'
        ]
    }
}
