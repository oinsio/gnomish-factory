package com.github.oinsio.gnomish.adapter.pipeline

import com.github.oinsio.gnomish.domain.pipeline.LoadOutcome
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * The rules a stage writes for its arbiter through the real {@link PipelineLoader} (design D8 of
 * add-signal-transitions, as amended during task 7.2): the stage has an arbiter, and each rule's
 * option text is its own.
 * Implements FR1, FR9, UX1 of add-signal-transitions.
 */
class PipelineLoaderArbiterRuleSpec extends Specification implements PipelineLoaderFixtureSupport {

    private static final String DECISIONS =
    'decisions:\n  executor:\n    type: agent-cli\n    model: m\n  rulesFile: decision-rules.md\n'

    @TempDir
    Path root

    /** The main line plan then implement, {@code extra} appended to implement's manifest. */
    private LoadOutcome load(String extra) {
        write('config.yaml', 'schemaVersion: "1"\nautonomy:\n  attemptLimit: 2\n')
        write('pipeline.yaml', 'stages:\n  - plan\n  - implement\n')
        write('decision-rules.md', 'Prefer the smaller change.\n')
        ['plan', 'implement'].each {
            write("stages/${it}/instructions.md", "${it}\n")
            write("stages/${it}/stage.yaml", manifest(it, it == 'implement' ? extra : ''))
        }
        loadTree()
    }

    private static String manifest(String name, String extra) {
        "purpose: ${name}\nexecutor:\n  type: agent-cli\n  model: m\ninstructions: stages/${name}/instructions.md\n" +
                "verify:\n  - type: command\n    command: echo ok\nadvancement: auto\n${extra}"
    }

    private static List<String> rendered(LoadOutcome outcome) {
        assert outcome instanceof LoadOutcome.Invalid
        outcome.errors()*.render()*.forConsole()
    }

    // Scenario: pipeline/pipeline-config / An arbiter rule on a stage with no arbiter is rejected
    def "FR9, UX1: a rule for the arbiter on a stage with no decisions section fails the load, naming the manifest, the field and both remedies"() {
        expect:
        rendered(load('on: {plan-invalid: {goto: plan, by: [arbiter], option: "The plan is wrong"}}\n')) == [
            "stages/implement/stage.yaml: on.plan-invalid.by: rule 'plan-invalid' lists 'arbiter' under 'by', but the " +
            "stage declares no 'decisions' section, so no arbiter is consulted there; declare 'decisions', or remove " +
            "'arbiter' from 'by' together with the rule's 'option'"
        ]
    }

    // Scenario: pipeline/pipeline-config / A rule for a human on a stage with no arbiter loads
    def "FR9: a rule for a human alone on a stage with no decisions section loads"() {
        when:
        def outcome = load('on: {plan-invalid: {goto: plan, by: [human]}}\n')

        then:
        outcome instanceof LoadOutcome.Loaded
        (outcome as LoadOutcome.Loaded).definition().stages()[1].transitionRules()*.sources() == [
            [SignalSource.HUMAN] as Set
        ]
    }

    // Scenario: pipeline/pipeline-config / Two rules with one option text are rejected
    def "FR1, UX1: two rules for the arbiter with one option text fail the load at the second rule's option"() {
        expect:
        rendered(load(DECISIONS + '''\
on:
  plan-invalid: {goto: plan, by: [arbiter], option: "The plan is wrong"}
  split-task: {goto: plan, by: [arbiter], option: "The plan is wrong"}
''')) == [
                    "stages/implement/stage.yaml: on.split-task.option: rule 'split-task' declares the same 'option' text as rule " +
                    "'plan-invalid', so a choice of it would give two signals; give each rule of the stage an option text of its own"
                ]
    }

    def "FR9: two rules for the arbiter with option texts of their own load beside a decisions section"() {
        expect:
        load(DECISIONS + '''\
on:
  plan-invalid: {goto: plan, by: [arbiter], option: "The plan is wrong"}
  split-task: {goto: plan, by: [arbiter], option: "The task is too large"}
''') instanceof LoadOutcome.Loaded
    }
}
