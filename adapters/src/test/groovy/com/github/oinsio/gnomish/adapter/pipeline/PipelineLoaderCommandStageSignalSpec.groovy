package com.github.oinsio.gnomish.adapter.pipeline

import com.github.oinsio.gnomish.domain.pipeline.LoadOutcome
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * A {@code command} stage's transition rules through the real {@link PipelineLoader} (design D24 of
 * add-signal-transitions). The laws here declare no executor, so no describe preflight would run for
 * them: the load is the one judge of the {@code command} built-in.
 * Implements FR1, FR5, UX1 of add-signal-transitions.
 */
class PipelineLoaderCommandStageSignalSpec extends Specification implements PipelineLoaderFixtureSupport {

    @TempDir
    Path root

    /** The main line check then fix; {@code check} runs a command and may be left by {@code failed}, given by {@code by}. */
    private void tree(String by) {
        write('config.yaml', 'schemaVersion: "1"\nautonomy:\n  attemptLimit: 2\n')
        write('pipeline.yaml', 'stages:\n  - check\n  - fix\n')
        ['check', 'fix'].each {
            write("stages/${it}/instructions.md", "${it}\n")
        }
        write('stages/check/stage.yaml', manifest('check', "on: {failed: {goto: fix, by: [${by}]}}\n"))
        write('stages/fix/stage.yaml', manifest('fix', ''))
    }

    private static String manifest(String name, String extra) {
        "purpose: ${name}\nexecutor:\n  type: command\n  command: make ${name}\n" +
                "instructions: stages/${name}/instructions.md\nadvancement: auto\n${extra}"
    }

    // Scenario: pipeline/pipeline-config / A stage rule on a command stage is rejected
    def "FR5, UX1: a command stage's rule by #by fails the load, naming the manifest, the field and the built-in"() {
        given:
        tree(by)

        when:
        def outcome = loadTree()

        then:
        outcome instanceof LoadOutcome.Invalid
        (outcome as LoadOutcome.Invalid).errors()*.render()*.forConsole() == [
            "stages/check/stage.yaml: on.failed.by: rule 'failed' lists 'stage' under 'by', but executor type 'command' " +
            "resolves to the built-in executor 'command', which gives no signal; give the stage an executor that can " +
            "(type agent-cli, or a program whose describe lists 'signals'), or remove 'stage' from 'by'"
        ]

        where:
        by << ['stage', 'human, stage']
    }

    // Scenario: pipeline/pipeline-config / A rule for a human on a command stage loads
    def "FR5: a command stage's rule for a human alone loads"() {
        given:
        tree('human')

        when:
        def outcome = loadTree()

        then:
        outcome instanceof LoadOutcome.Loaded
        (outcome as LoadOutcome.Loaded).definition().stages()[0].transitionRules()*.sources() == [
            [SignalSource.HUMAN] as Set
        ]
    }
}
