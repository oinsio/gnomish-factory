package com.github.oinsio.gnomish.adapter.agent.program

import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ConfigError
import com.github.oinsio.gnomish.domain.pipeline.ExecutorDeclaration
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Severity
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.Threshold
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck
import com.github.oinsio.gnomish.domain.pipeline.fixture.SideStageLaw
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.testfixtures.JudgeChecks
import java.time.Duration
import spock.lang.Specification

/**
 * Where a {@code program} verdict check binds in this change (FR1, FR3 of
 * migrate-verify-to-executor-contract; design D18, "A {@code program} check outside a fresh box";
 * proposal NG14): every check in a run with fresh boxes, since no check declares its box (FR10,
 * design D11 of harden-verification-integrity). In a host run every check naming one of the law's
 * programs is one located error naming the check and the executor; a built-in's check is never this
 * owner's.
 */
class ProgramCheckPlacementSpec extends Specification {

    static VerifyCheck.Executor program(String id) {
        new VerifyCheck.Executor(VerifyCheck.Token.EXECUTOR, 'acme', id, [:], Duration.ofSeconds(30),
        Duration.ofMinutes(10), VerifyCheck.TimeoutClass.QUALITY, [], Threshold.ERROR, [], Severity.DEFAULT)
    }

    static PipelineDefinition law(List<VerifyCheck> checks) {
        def stage = new StageDefinition('build', 'p', [], [], new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'm', [:]),
        'i.md', checks, new AutonomyLimits(1), AdvancementMode.AUTO)
        new PipelineDefinition('1', new AutonomyLimits(1), [stage], null, [
            new ExecutorDeclaration('acme', ExecutorDeclaration.Type.PROGRAM, ['/opt/acme'], [:], [], [])
        ])
    }

    def "FR3, FR10: a program check in a run with fresh boxes binds, and so does every built-in's check"() {
        expect:
        ProgramCheckPlacement.refusals(law([
            program('lint'),
            VerifyChecks.command('true')
        ]), true).isEmpty()
    }

    def "FR1, FR3: a host run refuses the program check at its manifest and verify index, naming the check and the executor"() {
        when:
        def errors = ProgramCheckPlacement.refusals(law([
            VerifyChecks.command('true'),
            program('lint')
        ]), false)

        then:
        errors == [
            new ConfigError('stages/build/stage.yaml', 'verify[1]',
            "check 'lint' names program executor 'acme', which runs only in a fresh box: "
            + 'a host-mode run has no fresh box; run the stage in container mode')
        ]
    }

    // FR4 of extract-agent-round-runner (design D2): a judge whose block is a program is placed as its
    //     check round is — a fresh box — so a host run refuses it alike; an agent judge is never this
    //     owner's (its exemption: the host environment)
    def "FR4: a program judge #outcome #medium, and an agent judge binds anywhere"() {
        when:
        def errors = ProgramCheckPlacement.refusals(law([
            JudgeChecks.agent('agent.md', 'opus'),
            JudgeChecks.program('review.md', 'acme')
        ]), boxes)

        then:
        errors == expected

        where:
        medium | boxes || outcome | expected
        'in a box' | true || 'binds' | []
        'on the host' | false || 'is refused' | [
            new ConfigError('stages/build/stage.yaml', 'verify[1]',
            "check 'review.md' names program executor 'acme', which runs only in a fresh box: "
            + 'a host-mode run has no fresh box; run the stage in container mode')
        ]
    }

    // FR2 of add-signal-transitions: a rule may enter the side stage, so its checks are placed too
    def "FR2: a side stage's program check is refused on the host as a main-line stage's is"() {
        given:
        def law = law([program('lint')])

        expect:
        ProgramCheckPlacement.refusals(SideStageLaw.aside(law), false) == ProgramCheckPlacement.refusals(law, false)
        ProgramCheckPlacement.refusals(law, false).size() == 1
    }
}
