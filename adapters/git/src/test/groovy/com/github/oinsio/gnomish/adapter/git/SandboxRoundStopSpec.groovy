package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.git.TaskIdSanitizer
import com.github.oinsio.gnomish.app.port.agent.TerminalClose
import com.github.oinsio.gnomish.app.port.git.CurrentRound
import com.github.oinsio.gnomish.app.workspace.DirectoryWorkspace
import com.github.oinsio.gnomish.domain.engine.EntryExplanation
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.testfixtures.TestLaws
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR8, NFR-R5 of harden-verification-integrity (design D13 as amended 2026-12-02): a sandboxed round's
 * terminal close stops its box through the round box's stop, and only once the closing snapshot
 * returned — the box double refuses every exec, write and harvest after its stop, so a stop that came
 * first would fail the snapshot. Going pending and a discard stop nothing, and neither does a close
 * whose snapshot threw: that box is left running for the run's own keep.
 */
class SandboxRoundStopSpec extends Specification implements BareGitRepoFixture {

    static final String TASK = 'SBX-STOP'
    static final String BRANCH = TaskIdSanitizer.branchName(TASK)

    @TempDir
    Path tempDir

    Path cloneDir
    CurrentRound rounds = new CurrentRound()
    boolean harvestFails

    def setup() {
        cloneDir = initWorkingRepo(tempDir, 'factory-clone')
        commit(cloneDir, 'seed.txt', 'seed')
        gitOutput(cloneDir, 'branch', BRANCH)
        // The branch starts at a registered closing commit, as STARTED leaves it (design D13).
        gitOutput(cloneDir, 'update-ref', 'refs/gnomish-factory/' + BRANCH.substring('gnomish/'.length()), 'refs/heads/' + BRANCH)
    }

    private SandboxRoundEnvironmentSource source() {
        def boxes = 0
        def box = new RoundBox({ RoundToken served ->
            new LocalBoxEnvironment(cloneDir, Files.createDirectories(tempDir.resolve('box' + (boxes++)))) {
                @Override
                void harvest() {
                    if (harvestFails) {
                        throw new HarvestFailedException(BRANCH, UntrustedText.subprocess('transport gone'))
                    }
                    super.harvest()
                }
            }
        }, new GitProcessRunner(), cloneDir, TASK, rounds)
        new SandboxRoundEnvironmentSource(box, TestLaws.empty(), new GitProcessRunner(), cloneDir, TASK, rounds, new VirtualClock())
    }

    private StageExecutor.Request request() {
        def stage = new StageDefinition('build', 'purpose', [], [],
        new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'model-x', [:]), 'instructions.md', [],
        new AutonomyLimits(3), AdvancementMode.AUTO)
        new StageExecutor.Request(new TaskContext(TASK, UntrustedText.tracker('title'), UntrustedText.tracker('body'), []),
        stage, new DirectoryWorkspace(tempDir), 0, [], new EntryExplanation.NoReason())
    }

    private static LocalBoxEnvironment boxOf(round) {
        (LocalBoxEnvironment) round.environment()
    }

    def "FR8, D13: a terminal close stops the round's box after its snapshot was harvested"() {
        given:
        def round = source().openRound(request())
        Files.writeString(boxOf(round).workingCopy.resolve('work.txt'), 'gnome work')

        when:
        round.closeRound(close)

        then: 'the snapshot was harvested and registered first'
        gitOutput(cloneDir, 'show', rounds.closed().attemptCommit() + ':work.txt') == 'gnome work'

        and: 'then the box was stopped'
        boxOf(round).stopped

        where:
        close << TerminalClose.values()
    }

    def "FR8, D13: a round that goes pending keeps its box running, and so does a discarded one"() {
        given:
        def round = source().openRound(request())

        when:
        pending ? round.goPending() : round.discard()

        then:
        !boxOf(round).stopped

        where:
        pending << [true, false]
    }

    def "FR8, D13: a close whose snapshot threw leaves the box running for the run's own keep"() {
        given:
        def round = source().openRound(request())
        Files.writeString(boxOf(round).workingCopy.resolve('work.txt'), 'gnome work')
        harvestFails = true

        when:
        round.closeRound(TerminalClose.VERIFIABLE)

        then:
        thrown(RuntimeException)
        !boxOf(round).stopped
    }
}
