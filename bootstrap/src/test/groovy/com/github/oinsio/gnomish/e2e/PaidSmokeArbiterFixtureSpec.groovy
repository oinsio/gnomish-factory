package com.github.oinsio.gnomish.e2e

import com.github.oinsio.gnomish.adapter.pipeline.PipelineLoader
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.LoadOutcome
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification

/**
 * The working copies {@code PaidSmokeDecisionArbiterSpec} runs against (task 8.2 of
 * add-decision-arbiter, M1), checked in every build: the paid spec runs only by hand, so a manifest
 * that stopped loading, or a control copy that kept its arbiter, would otherwise surface only when
 * money is spent on it.
 *
 * <p>Implements M1 of add-decision-arbiter (test support).
 */
class PaidSmokeArbiterFixtureSpec extends Specification {

    def "M1: the arbitrated copy loads one agent-cli stage with an agent-cli arbiter, a rules file and a cap of one"() {
        when:
        def stage = onlyStage(PaidSmokeArbiterFixture.arbitrated())

        then:
        stage.name() == PaidSmokeArbiterFixture.STAGE
        stage.executor().type() == ExecutorType.AGENT_CLI
        stage.decisions() != null
        stage.decisions().executor().type() == ExecutorType.AGENT_CLI
        stage.decisions().rulesFile() == "stages/${PaidSmokeArbiterFixture.STAGE}/decision-rules.md".toString()
        stage.decisions().maxDecisions() == 1
    }

    def "M1: the control copy is the same stage with no arbiter"() {
        given:
        def arbitrated = onlyStage(PaidSmokeArbiterFixture.arbitrated())

        when:
        def control = onlyStage(PaidSmokeArbiterFixture.control())

        then: 'no arbiter is configured'
        control.decisions() == null

        and: 'everything else is the arbitrated stage'
        control.name() == arbitrated.name()
        control.executor() == arbitrated.executor()
        control.instructionsRef() == arbitrated.instructionsRef()
        control.limits() == arbitrated.limits()
        control.verify() == arbitrated.verify()
    }

    def "M1: the rules file covers the covered fork's choice and tells the arbiter to decline the rest"() {
        given:
        String rules = Files.readString(PaidSmokeArbiterFixture.arbitrated()
                .resolve(".gnomish/stages/${PaidSmokeArbiterFixture.STAGE}/decision-rules.md"))

        expect:
        rules.contains(PaidSmokeArbiterFixture.COVERED_CHOICE)
        PaidSmokeArbiterFixture.COVERED_CHOICE in PaidSmokeArbiterFixture.COVERED.options()
        rules.contains('cannot decide')
        PaidSmokeArbiterFixture.UNCOVERED.options().every {
            !rules.contains(it)
        }
    }

    private static StageDefinition onlyStage(Path copy) {
        def outcome = PipelineLoader.load(copy.resolve('.gnomish'), [:], [:])
        assert outcome instanceof LoadOutcome.Loaded: outcome
        def stages = (outcome as LoadOutcome.Loaded).definition().stages()
        assert stages.size() == 1
        stages[0]
    }
}
