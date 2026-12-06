package com.github.oinsio.gnomish.adapter.pipeline

import com.github.oinsio.gnomish.domain.pipeline.ConfigError
import com.github.oinsio.gnomish.domain.pipeline.LoadOutcome
import com.github.oinsio.gnomish.domain.pipeline.Severity
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR6 of harden-verification-integrity: a verify check of any form may declare {@code severity:
 * blocking | advisory}, default {@code blocking}; the loader reads it through the vocabulary's one
 * reader, {@link Severity#fromWire}, and an unknown token is a located error.
 */
class PipelineLoaderSeveritySpec extends Specification implements PipelineLoaderFixtureSupport {

    @TempDir
    Path root

    /** The plan manifest with every check given {@code line}, plus one check of each other form. */
    private LoadOutcome loadPlanWith(String line) {
        writeValidTree()
        write('stages/plan/stage.yaml', '''\
purpose: plan the work
outputs:
  - id: plan-doc
executor:
  type: agent-cli
  model: some-model
instructions: stages/plan/instructions.md
verify:
  - type: builtin
    name: files_exist
LINE
  - type: command
    command: echo ok
LINE
  - type: external
    checkId: ci
    interval: 5s
    timeout: 60s
LINE
  - executor: github-actions
    checkId: ci
    interval: 5s
    timeout: 60s
LINE
  - type: judge
    criteriaFile: stages/plan/accept.md
    executor:
      type: agent-cli
      model: judge-model
LINE
advancement: auto
'''.replace('LINE\n', line))
        loadTree()
    }

    private static List<VerifyCheck> planChecks(LoadOutcome outcome) {
        (outcome as LoadOutcome.Loaded).definition().findStage('plan').verify()
    }

    // Scenario: pipeline/pipeline-config / Severity token round-trips
    def "FR6: every severity written to the manifest reads back as itself, and an unknown token is a located error"() {
        when: 'every constant is written to the wire, on every check form, and loaded'
        def readBack = Severity.values().collectEntries { severity ->
            [(severity): planChecks(loadPlanWith("    severity: ${severity.wire()}\n"))*.severity()]
        }

        then: 'each reads back as itself on all five forms'
        readBack == Severity.values().collectEntries { [(it): [it] * 5] }

        when: 'a token naming no severity is written'
        def outcome = loadPlanWith('    severity: fatal\n')

        then: 'each check reports a located error naming the token'
        (outcome as LoadOutcome.Invalid).errors() == (0..4).collect {
            new ConfigError('stages/plan/stage.yaml', "verify[${it}].severity".toString(),
            "unknown severity 'fatal'; use 'blocking' or 'advisory'")
        }
    }

    // FR6: a check that declares no severity is blocking, and the judge's round view carries its own
    def "FR6: an undeclared severity is blocking on every form, and a judge's check-round view keeps its severity"() {
        expect:
        planChecks(loadPlanWith(''))*.severity() == [Severity.BLOCKING] * 5

        and:
        def judge = planChecks(loadPlanWith('    severity: advisory\n'))[4] as VerifyCheck.Judge
        judge.asExecutorCheck().severity() == Severity.ADVISORY
    }
}
