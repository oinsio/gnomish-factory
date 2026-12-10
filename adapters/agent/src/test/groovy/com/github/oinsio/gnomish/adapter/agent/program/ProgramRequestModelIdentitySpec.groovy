package com.github.oinsio.gnomish.adapter.agent.program

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.oinsio.gnomish.adapter.law.PipelineLaw
import com.github.oinsio.gnomish.app.port.agent.RoundEnvironmentSource
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.pipeline.ExecutorDeclaration
import com.github.oinsio.gnomish.domain.pipeline.RoundModel
import com.github.oinsio.gnomish.sandbox.environment.HostTaskExecutionEnvironment
import com.github.oinsio.gnomish.subprocess.ProcessLaunch
import com.github.oinsio.gnomish.testfixtures.TestChildEnvironment
import com.github.oinsio.gnomish.testfixtures.standin.StandIn
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * The program executor's row of the identity spec of "The configured model of a round" (design D18 of
 * add-subscription-limit-gate): a real program process (the {@code run-recorded} preset) run by {@link
 * ProgramStageExecutor} keeps the request it read, and the {@code model} of its settings is the model
 * the round's one owner, {@link RoundModel#ofStage}, names for the stage round from the same block and
 * declaration — the declaration's model layered under the block, the block's own model over it.
 */
class ProgramRequestModelIdentitySpec extends Specification {

    @TempDir
    Path workspace

    @TempDir
    Path stderrParent

    @TempDir
    Path links

    HostTaskExecutionEnvironment host

    def setup() {
        host = new HostTaskExecutionEnvironment(
                workspace, new VirtualClock(), TestChildEnvironment.hostAllowlist(), ProcessLaunch.grouped())
        host.materialize('gnomish/TASK-7', null)
    }

    def cleanup() {
        host.dispose()
    }

    /** Runs {@code request} through a program declared by {@code declaration}, and returns the request it read. */
    private Map sentBy(ExecutorDeclaration declaration, Path program, StageExecutor.Request request) {
        def described = new DescribedProgram(declaration, ProgramFixtures.describe(), ['ACME_API_KEY'])
        def round = Mock(RoundEnvironmentSource.Round) {
            environment() >> host
            answerFilePath() >> Path.of(host.scratchRoot(), 'round-answer.json')
        }
        def rounds = Stub(RoundEnvironmentSource) {
            openRound(_) >> round
        }
        new ProgramStageExecutor(new ProgramExecutorFactory(PipelineLaw.ofContent(['instructions.md': 'Build it.\n']), described,
        ProgramFixtures.equipment(stderrParent), new PendingRuns()), rounds).execute(request)
        def answerPath = (StandIn.log(program).toFile().text =~ /GNOMISH_ANSWER_FILE=\[([^\]]+)\]/)[0][1] as String
        new ObjectMapper().readValue(
                new String(host.readFile(answerPath + '.request', 1 << 20).get(), StandardCharsets.UTF_8), Map)
    }

    def "D18: the model a program stage round is judged by is the model of the request it is sent (#name)"() {
        given:
        def program = StandIn.recording(links, 'run-recorded')
        def declaration = ProgramFixtures.declaration([program.toString()], declared)
        def stage = ProgramFixtures.stage(stageModel)

        when:
        def sent = sentBy(declaration, program, ProgramFixtures.round(workspace, stage))

        then:
        RoundModel.ofStage(stage.executor(), [declaration]) == expected
        (sent.settings?.model ?: '') == expected

        where:
        name | declared | stageModel || expected
        'the declaration names one' | [model: 'acme-declared-1'] | '' || 'acme-declared-1'
        'the block overrides it' | [model: 'acme-declared-1'] | 'acme-stage-2' || 'acme-stage-2'
        'neither names one' | [:] | '' || ''
    }
}
