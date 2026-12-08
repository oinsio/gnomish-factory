package com.github.oinsio.gnomish.adapter.pipeline

import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.pipeline.ConfigError
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * The {@code scope} key of a stage's {@code decisions:} section loaded end to end through the real
 * {@link PipelineLoader} (FR1, FR9 of add-decision-arbiter; design D8 as amended 2026-12-07): the
 * section's one owner reads {@code task} and {@code stage} through the scope vocabulary's one reader,
 * an absent key as {@code task}, and refuses any other token as a located error naming the key. That
 * the scope read here is the one the arbiter's recorded consult carries is
 * {@code DecisionTransitionScopeSpec}'s, in {@code :domain}.
 */
class PipelineLoaderDecisionsScopeSpec extends Specification implements DecisionsFixtureSupport {

    @TempDir
    Path root

    Path getRoot() {
        root
    }

    private static final String SECTION = '''\
  executor:
    type: agent-cli
    model: arbiter-model
  rulesFile: stages/plan/decision-rules.md
'''

    // FR9, D8: both tokens of the vocabulary load onto the section; the recording is DecisionTransitionScopeSpec's
    def "FR9: a section declaring scope #token loads with scope #scope"() {
        given:
        writeDecisions(SECTION + "  scope: ${token}\n")

        expect:
        loaded().decisions().scope() == scope

        where:
        scope << DecisionScope.values()
        token = scope.wire()
    }

    // FR9, D8: absent reads as task; that the consult records it is DecisionTransitionScopeSpec's
    def "FR9: a section that names no scope loads with scope task"() {
        given:
        writeDecisions(SECTION)

        expect:
        loaded().decisions().scope() == DecisionScope.TASK
    }

    // Scenario: pipeline/pipeline-config / An unknown scope value is rejected
    def "FR9: a section declaring scope '#token' fails to load with a located error naming the stage and the key"() {
        given:
        writeDecisions(SECTION + "  scope: ${token}\n")

        expect:
        loadInvalid() == [
            new ConfigError(MANIFEST, 'decisions.scope', "unknown scope '${token}'; use 'task' or 'stage'".toString())
        ]

        where:
        token << [
            'item',
            'TASK',
            'Stage',
            'global'
        ]
    }
}
