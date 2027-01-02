package com.github.oinsio.gnomish.adapter.pipeline

import com.github.oinsio.gnomish.domain.pipeline.ArtifactInput
import com.github.oinsio.gnomish.domain.pipeline.LoadOutcome
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.TransitionLimits
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * A stage manifest's {@code on:} rules, an internal input's {@code optional:} flag and the two
 * transition limits, loaded end to end through the real {@link PipelineLoader} (design D1, D4, D6
 * of add-signal-transitions). A rule maps to the typed {@link TransitionRule}; a rule the
 * structural tier refuses is a located error on the manifest at {@code on.<signal>.<field>}; the
 * limits resolve like the attempt limit, from {@code config.yaml} with a rule's own {@code limit}
 * winning, and a resolved limit below 1 is a located error naming its key. A main-line stage
 * declares no {@code exit:}. The side list is {@code PipelineLoaderSideStageSpec}'s.
 * Implements FR1, FR2, FR4, FR7 of add-signal-transitions.
 */
class PipelineLoaderTransitionRulesSpec extends Specification implements InvalidFixtureSupport {

    @TempDir
    Path root

    Path getRoot() {
        root
    }

    /** The section a stage with a rule for its arbiter declares; its rules file is in every tree. */
    private static final String DECISIONS =
    'decisions:\n  executor:\n    type: agent-cli\n    model: arbiter-model\n  rulesFile: decision-rules.md\n'

    /** A two-stage tree, implement then review, with {@code reviewRules} appended to review's manifest. */
    private void writeTree(String reviewRules, String config = 'schemaVersion: "1"\nautonomy:\n  attemptLimit: 2\n') {
        write('config.yaml', config)
        write('pipeline.yaml', 'stages:\n  - implement\n  - review\n')
        write('stages/implement/stage.yaml', manifest('implement', ''))
        write('stages/implement/instructions.md', 'implement it\n')
        write('stages/review/stage.yaml', manifest('review', reviewRules))
        write('stages/review/instructions.md', 'review it\n')
        write('decision-rules.md', 'Prefer the smaller change.\n')
    }

    private static String manifest(String name, String extra) {
        """\
purpose: ${name} the work
executor:
  type: agent-cli
  model: ${name}-model
instructions: stages/${name}/instructions.md
verify:
  - type: command
    command: echo ok
advancement: auto
""" + extra
    }

    private PipelineDefinition loaded() {
        def outcome = PipelineLoader.load(root, [:], TrackerValidatorStub.acceptingGithubActions())
        assert outcome instanceof LoadOutcome.Loaded, "expected Loaded, got ${outcome}"
        (outcome as LoadOutcome.Loaded).definition()
    }

    private StageDefinition review() {
        loaded().stages().find { it.name() == 'review' }
    }

    private List<String> rendered() {
        loadInvalid().collect { it.render().forConsole() }
    }

    // Scenario: pipeline/pipeline-config / A rule is loaded into the typed definition
    def "FR1: review's needs-revision rule loads with the target implement, the source stage and no limit of its own"() {
        given:
        writeTree('''\
on:
  needs-revision:
    goto: implement
    by: [stage]
''')

        expect:
        review().transitionRules() == [
            new TransitionRule(new Signal('needs-revision'), 'implement', [SignalSource.STAGE] as Set, OptionalInt.empty(), Optional.empty())
        ]
        review().transitionRules()[0].limit() == OptionalInt.empty()
    }

    // FR1: every field of a rule maps, and the rules keep the manifest's declaration order
    def "FR1: a rule's limit, option and several sources load, rules in declaration order"() {
        given:
        writeTree(DECISIONS + '''\
on:
  plan-invalid:
    goto: implement
    by: [arbiter, human]
    limit: 2
    option: "The plan is wrong; revise it"
  needs-revision:
    goto: implement
    by: [stage]
''')

        expect:
        review().transitionRules() == [
            new TransitionRule(new Signal('plan-invalid'), 'implement',
            [
                SignalSource.ARBITER,
                SignalSource.HUMAN
            ] as Set, OptionalInt.of(2), Optional.of('The plan is wrong; revise it')),
            new TransitionRule(new Signal('needs-revision'), 'implement', [SignalSource.STAGE] as Set, OptionalInt.empty(), Optional.empty())
        ]
    }

    // Scenario: pipeline/pipeline-config / An arbiter rule without an option text is rejected
    def "FR1: a rule listing arbiter with #declared is a located error naming the stage, the signal and option"() {
        given:
        writeTree(DECISIONS + """\
on:
  needs-revision:
    goto: implement
    by: [stage, arbiter]
${option}""")

        expect:
        rendered() == [
            "stages/review/stage.yaml: on.needs-revision.option: rule 'needs-revision' lists 'arbiter' under " +
            "'by' and declares no 'option'; declare the text offered to the arbiter"
        ]

        where:
        declared | option
        'no option' | ''
        'a blank option' | '    option: "  "\n'
    }

    // FR1: `option` is required exactly when `by` lists arbiter, so one with no arbiter is refused
    def "FR1: a rule declaring an option without arbiter under by is a located error"() {
        given:
        writeTree('''\
on:
  needs-revision:
    goto: implement
    by: [stage]
    option: "Send it back"
''')

        expect:
        rendered() == [
            "stages/review/stage.yaml: on.needs-revision.option: rule 'needs-revision' declares 'option' but " +
            "does not list 'arbiter' under 'by'; remove 'option' or add 'arbiter'"
        ]
    }

    // Scenario: pipeline/pipeline-config / A rule with an unknown source is rejected
    def "FR1: a rule listing gnome under by is a located error naming the stage, the signal and the allowed sources"() {
        given:
        writeTree('''\
on:
  needs-revision:
    goto: implement
    by: [stage, gnome]
''')

        expect:
        rendered() == [
            "stages/review/stage.yaml: on.needs-revision.by[1]: rule 'needs-revision' lists unknown source " +
            "'gnome'; allowed sources are stage, arbiter, human"
        ]
    }

    // FR1: `goto` names the target and `by` is a non-empty list, so a rule without either is refused
    def "FR1: a rule with #fault is a located error at #where"() {
        given:
        writeTree("on:\n  needs-revision:\n${body}")

        expect:
        rendered() == [
            "stages/review/stage.yaml: ${where}: ${message}" as String
        ]

        where:
        fault | body || where | message
        'no goto' | '    by: [stage]\n' || 'on.needs-revision.goto' | "missing required field 'goto'"
        'a blank goto' | '    goto: " "\n    by: [stage]\n' || 'on.needs-revision.goto' | "missing required field 'goto'"
        'no by' | '    goto: implement\n' || 'on.needs-revision.by' | "rule 'needs-revision' lists no source under 'by'; allowed sources are stage, arbiter, human"
        'an empty by' | '    goto: implement\n    by: []\n' || 'on.needs-revision.by' | "rule 'needs-revision' lists no source under 'by'; allowed sources are stage, arbiter, human"
    }

    // FR1: a signal key with no rule under it names nothing to go to
    def "FR1: a signal declared with no rule is a located error"() {
        given:
        writeTree('on:\n  needs-revision:\n')

        expect:
        rendered() == [
            "stages/review/stage.yaml: on.needs-revision: signal 'needs-revision' declares no rule; " +
            "declare 'goto' and 'by'"
        ]
    }

    private static final String GRAMMAR = 'a signal name consists of lowercase letters, digits and hyphens, ' +
    'begins with a letter or a digit and is at most 64 characters long'

    // Scenario: pipeline/pipeline-config / A rule with an empty signal name is rejected
    def "FR1, UX1: a rule under an empty name is a located error at on. stating the grammar"() {
        given:
        writeTree('on: {"": {goto: implement, by: [stage]}}\n')

        expect:
        rendered() == [
            "stages/review/stage.yaml: on.: '' is not a signal name; ${GRAMMAR}" as String
        ]
    }

    // Scenario: pipeline/pipeline-config / A signal name no human could type is rejected
    def "FR1, UX1: a rule under a name with an inner space and a space at the end is a located error"() {
        given:
        writeTree('on:\n  "needs revision ":\n    goto: implement\n    by: [stage]\n')

        expect:
        rendered() == [
            "stages/review/stage.yaml: on.needs revision : 'needs revision ' is not a signal name; ${GRAMMAR}" as String
        ]
    }

    // Scenario: pipeline/pipeline-config / A signal name with an uppercase letter is rejected
    def "FR1: a name with an uppercase letter fails the load, and the well-named rule beside it does not load either"() {
        given:
        writeTree('on:\n  Needs-Revision: {goto: implement, by: [human]}\n  replan: {goto: implement, by: [human]}\n')

        when:
        def outcome = PipelineLoader.load(root, [:], TrackerValidatorStub.acceptingGithubActions())

        then: 'the outcome carries errors and no definition, so no rule of the stage exists'
        outcome instanceof LoadOutcome.Invalid
        rendered() == [
            "stages/review/stage.yaml: on.Needs-Revision: 'Needs-Revision' is not a signal name; ${GRAMMAR}" as String
        ]
    }

    // FR1, UX1: one pass names every fault, a misnamed rule's other fields and later rules included
    def "FR1: every misnamed rule is reported in one load, with the other faults of the rules"() {
        given:
        writeTree('''\
on:
  Replan: {goto: implement, by: [gnome], limit: 0}
  "@team":
  again: {by: [stage]}
''')

        expect:
        rendered() == [
            "stages/review/stage.yaml: on.Replan: 'Replan' is not a signal name; ${GRAMMAR}",
            "stages/review/stage.yaml: on.Replan.by[0]: rule 'Replan' lists unknown source 'gnome'; allowed sources are " +
            'stage, arbiter, human',
            "stages/review/stage.yaml: on.@team: '@team' is not a signal name; ${GRAMMAR}",
            "stages/review/stage.yaml: on.@team: signal '@team' declares no rule; declare 'goto' and 'by'",
            "stages/review/stage.yaml: on.again.goto: missing required field 'goto'",
            'stages/review/stage.yaml: on.Replan.limit: non-positive transition rule limit 0; the resolved limit must be at least 1'
        ]*.toString()
    }

    // FR1, UX1: the rule under a wrong name is not in the model, so the graph the model would have
    //     without it is not judged: `rework` is reached by that rule, and calling it unreachable would mislead
    def "FR1: a misnamed rule of a #line stage yields its own error and none about the stage it leads to"() {
        given:
        writeTree('on:\n  replan: {goto: rework, by: [stage]}\n')
        write('pipeline.yaml', 'stages:\n  - implement\n  - review\nside:\n  - rework\n  - polish\n')
        ['rework', 'polish'].each {
            write("stages/${it}/instructions.md", "${it}\n")
            write("stages/${it}/stage.yaml", manifest(it, 'exit: end\n'))
        }
        write("stages/${stage}/stage.yaml", manifest(stage, rules))

        expect:
        rendered() == [
            "stages/${stage}/stage.yaml: on.Polish: 'Polish' is not a signal name; ${GRAMMAR}" as String
        ]

        where:
        line | stage | rules
        'main-line' | 'review' | 'on:\n  replan: {goto: rework, by: [stage]}\n  Polish: {goto: polish, by: [stage]}\n'
        'side' | 'rework' | 'exit: end\non:\n  Polish: {goto: polish, by: [stage]}\n'
    }

    // FR2: a main-line stage's exit is the next stage of the list, so it declares none
    def "FR2: a main-line stage declaring an exit is a located error"() {
        given:
        writeTree('exit: end\n')

        expect:
        rendered() == [
            "stages/review/stage.yaml: exit: main-line stage 'review' declares an exit; its exit is the next " +
            "stage of 'stages' or the end, so remove 'exit' or list the stage under 'side'"
        ]
    }

    // Scenario: pipeline/pipeline-config / A pipeline with no rule loads as before
    def "FR1, FR2: a law with no on:, side: or optional: loads into the definition the constructors before them build"() {
        given:
        writeTree('')
        def definition = loaded()

        expect: 'no stage carries a rule or an exit, and no side stage or configured limit exists'
        definition.stages().every {
            it.transitionRules().isEmpty() && it.exit() == Optional.empty()
        }
        definition.sideStages().isEmpty()
        definition.transitionLimits() == TransitionLimits.DEFAULTS

        and: 'the definition equals the one built with the constructors that predate the capability'
        definition == new PipelineDefinition(
                definition.schemaVersion(), definition.defaultLimits(),
                definition.stages().collect {
                    before(it)
                }, definition.tracker(), definition.executors(),
                definition.protectedGlobs())
    }

    private static StageDefinition before(StageDefinition stage) {
        new StageDefinition(
                stage.name(), stage.purpose(), stage.inputs(), stage.outputs(), stage.executor(),
                stage.instructionsRef(), stage.verify(), stage.limits(), stage.advancement(),
                stage.allowsProtected(), stage.decisions())
    }

    // FR4: an internal input is required unless it declares `optional: true`
    def "FR4: an internal input declaring optional #declared loads as optional #optional"() {
        given:
        write('config.yaml', 'schemaVersion: "1"\nautonomy:\n  attemptLimit: 2\n')
        write('pipeline.yaml', 'stages:\n  - implement\n  - review\n')
        write('stages/implement/stage.yaml', manifest('implement', 'outputs:\n  - id: impl-diff\n'))
        write('stages/implement/instructions.md', 'implement it\n')
        write('stages/review/stage.yaml', manifest('review',
                "inputs:\n  - kind: internal\n    producerOutputId: impl-diff\n${declared}"))
        write('stages/review/instructions.md', 'review it\n')

        expect:
        review().inputs() == [
            new ArtifactInput.Internal('impl-diff', optional)
        ]

        where:
        declared || optional
        '' || false
        '    optional: false\n' || false
        '    optional: true\n' || true
    }

    // Scenario: pipeline/pipeline-config / The defaults apply when nothing is declared
    def "FR7: with neither key declared and no limit on the rule, the rule's limit is 5 and the task limit 15"() {
        given:
        writeTree('on:\n  needs-revision:\n    goto: implement\n    by: [stage]\n')
        def definition = loaded()
        def rule = definition.stages()[1].transitionRules()[0]

        expect:
        definition.transitionLimits().ruleLimitFor(rule) == 5
        definition.transitionLimits().taskLimit() == 15
    }

    // Scenario: pipeline/pipeline-config / A rule's limit wins over the configured default
    def "FR7: with transitionRuleLimit 4 a rule declaring limit 2 resolves to 2 and every other rule to 4"() {
        given:
        writeTree('''\
on:
  needs-revision:
    goto: implement
    by: [stage]
    limit: 2
  needs-tests:
    goto: implement
    by: [stage]
''', 'schemaVersion: "1"\nautonomy:\n  attemptLimit: 2\n  transitionRuleLimit: 4\n  transitionTaskLimit: 9\n')
        def definition = loaded()
        def rules = definition.stages()[1].transitionRules()

        expect:
        rules.collect {
            definition.transitionLimits().ruleLimitFor(it)
        } == [2, 4]
        definition.transitionLimits() == new TransitionLimits(4, 9)
    }

    // FR7: 1 is the least limit a key or a rule may declare
    def "FR7: a limit of 1 on each key and on a rule loads"() {
        given:
        writeTree('on:\n  needs-revision:\n    goto: implement\n    by: [stage]\n    limit: 1\n',
                'schemaVersion: "1"\nautonomy:\n  attemptLimit: 2\n  transitionRuleLimit: 1\n  transitionTaskLimit: 1\n')
        def definition = loaded()

        expect:
        definition.transitionLimits() == new TransitionLimits(1, 1)
        definition.stages()[1].transitionRules()[0].limit() == OptionalInt.of(1)
    }

    // Scenario: pipeline/pipeline-config / A limit below one is rejected
    def "FR7: a resolved #key of #value is a located error naming the key"() {
        given:
        writeTree('', "schemaVersion: \"1\"\nautonomy:\n  attemptLimit: 2\n  ${key}: ${value}\n")

        expect:
        rendered() == [
            "config.yaml: autonomy.${key}: non-positive ${what} ${value}; the resolved limit must be at least 1" as String
        ]

        where:
        key | value || what
        'transitionRuleLimit' | 0 || 'transition rule limit'
        'transitionTaskLimit' | -1 || 'transition task limit'
    }

    // Scenario: pipeline/pipeline-config / A limit below one is rejected
    def "FR7: a rule's own limit of 0 is a located error naming the rule's limit key"() {
        given:
        writeTree('on:\n  needs-revision:\n    goto: implement\n    by: [stage]\n    limit: 0\n')

        expect:
        rendered() == [
            "stages/review/stage.yaml: on.needs-revision.limit: non-positive transition rule limit 0; " +
            "the resolved limit must be at least 1"
        ]
    }

    // FR7: the transition limits are config.yaml keys; a stage declares a rule's limit, never these
    def "FR7: a stage's autonomy block declaring #key is a located error"() {
        given:
        writeTree("autonomy:\n  ${key}: 3\n")

        expect:
        rendered() == [
            "stages/review/stage.yaml: autonomy.${key}: '${key}' is a config.yaml key; a stage declares a " +
            "rule's own 'limit' under 'on'" as String
        ]

        where:
        key << [
            'transitionRuleLimit',
            'transitionTaskLimit'
        ]
    }
}
