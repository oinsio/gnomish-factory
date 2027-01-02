package com.github.oinsio.gnomish.adapter.pipeline

import com.github.oinsio.gnomish.adapter.check.http.HttpCheckParamsValidator
import com.github.oinsio.gnomish.app.ConnectionProfiles
import com.github.oinsio.gnomish.domain.pipeline.ConfigError
import com.github.oinsio.gnomish.domain.pipeline.LoadOutcome
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageExit
import com.github.oinsio.gnomish.httpegress.OperatorEgress
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * {@code pipeline.yaml}'s {@code side:} list loaded end to end through the real {@link
 * PipelineLoader} (design D2, D16 of add-signal-transitions): a side stage is held apart from the
 * main line with its declared {@code exit:}; its directory is consistent because the side list
 * names it, and a side name with no manifest is a located error like a main-line one; and a side
 * stage is a stage, so every per-stage load check holds it to the rule it holds a main-line stage
 * to. Implements FR2 of add-signal-transitions.
 */
class PipelineLoaderSideStageSpec extends Specification implements GnomishTreeWriter {

    @TempDir
    Path root

    Path getRoot() {
        root
    }

    private static final String SIDE_MANIFEST = 'stages/revise-plan/stage.yaml'

    private static final String AGENT = 'executor:\n  type: agent-cli\n  model: some-model\n'

    private static final String COMMAND_CHECK = 'verify:\n  - type: command\n    command: echo ok\n'

    /** Grades an agent-cli block's settings: a {@code refused} key is a located error. */
    private static final CheckSettingsValidator AGENT_JUDGE = { String file, String where, Map settings ->
        settings.containsKey('refused') ? [
            new ConfigError(file, where + '.refused', 'refused by the agent judge')
        ] : []
    } as CheckSettingsValidator

    /** review-plan's rule that enters revise-plan, so the side stage is reached (FR3 of add-signal-transitions). */
    private static final String ENTER_REVISE = 'on:\n  plan-invalid:\n    goto: revise-plan\n    by: [stage]\n'

    /**
     * Main line plan then review-plan, side revise-plan, which review-plan's rule enters when the
     * side list names it; {@code revise} is revise-plan's manifest body.
     */
    private void writeTree(String revise, String pipeline = 'stages:\n  - plan\n  - review-plan\nside:\n  - revise-plan\n') {
        write('config.yaml', 'schemaVersion: "1"\nautonomy:\n  attemptLimit: 2\n')
        write('pipeline.yaml', pipeline)
        writeStage('plan', AGENT + COMMAND_CHECK)
        writeStage('review-plan', AGENT + COMMAND_CHECK + (pipeline.contains('side:') ? ENTER_REVISE : ''))
        writeStage('revise-plan', revise)
    }

    private void writeStage(String name, String body) {
        write("stages/${name}/stage.yaml", "purpose: ${name} the work\ninstructions: stages/${name}/instructions.md\n"
                + 'advancement: auto\n' + body)
        write("stages/${name}/instructions.md", "${name}\n")
    }

    private LoadOutcome load() {
        PipelineLoader.loadConfiguration(root, [:], [http: new HttpCheckParamsValidator()], AGENT_JUDGE,
        new ConnectionAdmission(ConnectionProfiles.none(), [:], OperatorEgress.none()), [] as Set)
        .outcome()
    }

    private PipelineDefinition loaded() {
        def outcome = load()
        assert outcome instanceof LoadOutcome.Loaded, "expected Loaded, got ${outcome}"
        (outcome as LoadOutcome.Loaded).definition()
    }

    private List<ConfigError> invalid() {
        def outcome = load()
        assert outcome instanceof LoadOutcome.Invalid, "expected Invalid, got ${outcome}"
        (outcome as LoadOutcome.Invalid).errors()
    }

    // Scenario: pipeline/pipeline-config / A side stage is declared apart from the main line
    def "FR2: revise-plan under side loads as a side stage with its exit, and the main line holds only plan and review-plan"() {
        given:
        writeTree(AGENT + COMMAND_CHECK + 'exit: review-plan\n')

        when:
        def definition = loaded()

        then:
        definition.stages()*.name() == ['plan', 'review-plan']
        definition.sideStages()*.name() == ['revise-plan']
        definition.sideStages()[0].exit() == Optional.of(new StageExit.ToStage('review-plan'))

        and: 'no main-line stage declares an exit, so a pass of plan leads to review-plan, never to the side stage'
        definition.stages().every { it.exit() == Optional.empty() }
    }

    // FR2: `exit: end` is the end of the pipeline, not a stage named end
    def "FR2: a side stage declaring exit end exits to the end of the pipeline"() {
        given:
        writeTree(AGENT + COMMAND_CHECK + 'exit: end\n')

        expect:
        loaded().sideStages()[0].exit() == Optional.of(new StageExit.End())
    }

    // Scenario: pipeline/pipeline-config / A side stage without an exit is rejected
    def "FR2: a side stage with #declared fails the load with a located error saying to declare exit: <stage> or exit: end"() {
        given:
        writeTree(AGENT + COMMAND_CHECK + exit)

        expect:
        invalid()*.render()*.forConsole() == [
            "stages/revise-plan/stage.yaml: exit: side stage 'revise-plan' declares no exit; declare " +
            "'exit: <stage>' or 'exit: end'"
        ]

        where:
        declared | exit
        'no exit' | ''
        'a blank exit' | 'exit: " "\n'
    }

    // FR2: a side name is a reference like a main-line name; its missing manifest is located on its side entry
    def "FR2: a side stage whose #absent fails the load with a located error naming the expected manifest"() {
        given:
        writeTree(AGENT + COMMAND_CHECK + 'exit: end\n')
        root.resolve(SIDE_MANIFEST).toFile().delete()
        if (dirToo) {
            root.resolve('stages/revise-plan/instructions.md').toFile().delete()
            root.resolve('stages/revise-plan').toFile().delete()
        }

        expect:
        invalid()*.render()*.forConsole() == [
            "pipeline.yaml: side[revise-plan]: side stage 'revise-plan' has no manifest; expected stages/revise-plan/stage.yaml"
        ]

        where:
        absent | dirToo
        'manifest is absent' | false
        'directory is absent' | true
    }

    // Scenario: pipeline/pipeline-config / A stage directory in neither list is rejected
    def "D16: a stage directory listed in neither stages nor side fails the load naming it and the two lists"() {
        given: 'revise-plan has its directory and manifest, but pipeline.yaml lists it nowhere'
        writeTree(AGENT + COMMAND_CHECK + 'exit: end\n', 'stages:\n  - plan\n  - review-plan\n')

        expect:
        invalid()*.render()*.forConsole() == [
            "stages/revise-plan/stage.yaml: stages/revise-plan: dangling stage directory 'revise-plan' is in " +
            "neither 'stages' nor 'side' of pipeline.yaml; add it to 'stages' or 'side', or delete it"
        ]
    }

    // FR2: a side stage is a stage, so each per-stage load check refuses a broken one, at its manifest
    def "FR2: #check refuses a broken side stage, located on its manifest at #where"() {
        given:
        writeTree(revise + 'exit: end\n')
        if (instructionsMissing) {
            root.resolve('stages/revise-plan/instructions.md').toFile().delete()
        }

        when:
        def errors = invalid()

        then:
        errors*.file() == [SIDE_MANIFEST]
        errors*.where() == [where]

        where:
        check | revise | instructionsMissing || where
        'ReferencedFiles' | AGENT + COMMAND_CHECK | true || 'instructions'
        'AgentSettingsValidator' | AGENT + '  settings:\n    refused: 1\n' + COMMAND_CHECK | false || 'executor.settings.refused'
        'CommandSettingsValidator' | 'executor:\n  type: command\n  command: make it\n  settings:\n    maxTurns: 3\n' | false || 'executor.settings.maxTurns'
        'ExternalCheckSeamValidator' | AGENT + externalHttp('method: GET') | false || 'verify[0].params.url'
        'ManifestTargetSeam' | AGENT + externalHttp('url: https://ungranted.example.org/x') | false || 'verify[0].params.url'
        'ProtectedDeclarations' | AGENT + COMMAND_CHECK + 'allows-protected: true\n' | false || 'allows-protected'
        'StageSanityRule' | 'executor:\n  type: agent-cli\n  model: " "\n' + COMMAND_CHECK | false || 'executor.model'
        'ApiExecutorRule' | 'executor:\n  type: api\n  model: some-model\n' + COMMAND_CHECK | false || 'executor.type'
        'StageSignalExecutorRule' | 'executor:\n  type: command\n  command: make it\non:\n  again: {goto: plan, by: [stage]}\n' | false || 'on.again.by'
        'ArbiterOptionRule' | AGENT + COMMAND_CHECK + 'on:\n  again: {goto: plan, by: [arbiter], option: "Again"}\n' | false || 'on.again.by'
        'ExecutorReferenceRule' | 'executor:\n  type: program\n' + COMMAND_CHECK | false || 'executor.name'
        'VerdictCheckRule' | AGENT + external('no-such-executor', 'poll: status') | false || 'verify[0].provider'
    }

    private static String externalHttp(String param) {
        external('http', param)
    }

    private static String external(String provider, String param) {
        """\
verify:
  - type: external
    checkId: gate
    provider: ${provider}
    params:
      ${param}
    interval: 5s
    timeout: 60s
"""
    }
}
