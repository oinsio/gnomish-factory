package com.github.oinsio.gnomish.app.condition

import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.DecisionsSection
import com.github.oinsio.gnomish.domain.pipeline.ExecutorDeclaration
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Sandbox
import com.github.oinsio.gnomish.domain.pipeline.Severity
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.Threshold
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck
import com.github.oinsio.gnomish.domain.pipeline.fixture.SideStageLaw
import java.time.Duration
import spock.lang.Specification

/**
 * {@link DeclaredExecutors}: the executors a law declares, the set the in-force rule reads (FR6 of
 * add-subscription-limit-gate, design D6) — the declarations, and every block and check by the
 * registry name it resolves to.
 */
class DeclaredExecutorsSpec extends Specification {

    private static StageDefinition.Executor block(ExecutorType type, String name = null) {
        new StageDefinition.Executor(type, 'opus', [:], Sandbox.none(), name)
    }

    private static VerifyCheck.Executor check(String executor) {
        new VerifyCheck.Executor(VerifyCheck.Token.EXECUTOR, executor, 'id', [:], Duration.ZERO, Duration.ZERO,
        VerifyCheck.TimeoutClass.QUALITY, [], Threshold.DEFAULT, [], Severity.DEFAULT)
    }

    private static StageDefinition stage(StageDefinition.Executor executor, List<VerifyCheck> verify = [],
            DecisionsSection decisions = null) {
        new StageDefinition('s', 'purpose', [], [], executor, 'instructions.md', verify, new AutonomyLimits(3),
        AdvancementMode.AUTO, false, decisions)
    }

    private static DeclaredExecutors of(List<StageDefinition> stages, List<String> declared = []) {
        DeclaredExecutors.of(new PipelineDefinition('1', new AutonomyLimits(3), stages, null, declared.collect {
            new ExecutorDeclaration(it, ExecutorDeclaration.Type.PROGRAM, ['/opt/' + it], [:], [], [])
        }))
    }

    // FR6: every place a law names an executor declares it
    def "FR6: the declarations, the stage blocks, the checks, the judges and the arbiters are declared"() {
        when:
        def executors = of([
            stage(block(ExecutorType.AGENT_CLI), [
                check('sonar'),
                new VerifyCheck.Judge('criteria.md', block(ExecutorType.PROGRAM, 'judge-x'), Severity.DEFAULT)
            ]),
            stage(block(ExecutorType.COMMAND), [], new DecisionsSection(block(ExecutorType.PROGRAM, 'arbiter-x'),
            'rules.md', 3, DecisionScope.TASK)),
        ], ['unused'])

        then:
        [
            'claude',
            'sonar',
            'judge-x',
            'command',
            'arbiter-x',
            'unused'
        ].every {
            executors.declares(it)
        }
        !executors.declares('acme')
        !executors.declares('')
    }

    // FR6: an executor check naming no executor declares nothing
    def "FR6: a blank check executor declares no name"() {
        expect:
        !of([
            stage(block(ExecutorType.PROGRAM, 'p'), [check('')])
        ]).declares('')
        of([
            stage(block(ExecutorType.PROGRAM, 'p'), [check('')])
        ]).declares('p')
    }

    // FR6: a law of no stages declares only its declarations
    def "FR6: a law with no stage declares its declarations only"() {
        expect:
        of([], ['acme']).declares('acme')
        !of([], ['acme']).declares('claude')
    }

    // FR2 of add-signal-transitions: a rule may enter the side stage, so the law declares its executors
    def "FR2: the executors a side stage names are declared"() {
        given:
        def law = new PipelineDefinition('1', new AutonomyLimits(3), [
            stage(block(ExecutorType.PROGRAM, 'planner'), [check('sonar')])
        ])

        expect:
        ['planner', 'sonar'].every {
            DeclaredExecutors.of(SideStageLaw.aside(law)).declares(it)
        }
    }
}
