package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.sandbox.environment.FactoryDockerLabels
import com.github.oinsio.gnomish.testfixtures.logging.AllowsUnexpectedLogEvents
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * NFR-R3, FR12, design D15 as amended 2026-11-30 of harden-verification-integrity (task 3.1a; ADR
 * 0021 decision 7): the claim's tenure is the owner's lease, and its end in the {@code finally} of
 * {@code TakeClaimAndWork.dispatchAfterClaim} is the one release. Each row leaves a claimed container
 * {@code take} through one of the exits the review of task 3.1 found releasing nothing — with its box
 * kept, or with no keep and no dispose at all — and every row ends alike: the tenure is gone from the
 * book, the box's objects are still there with the epoch they were created under, and no live tenure
 * holds one of them, which is what a killed process's empty book answers. The sweep converges such a
 * box as after a kill (task 3.2's verdict, task 3.3's matrix); this spec pins the half the book owns.
 *
 * <p>The world ({@link UnsettledExitWorld}) runs the production claim chain over the production
 * container support and a scripted daemon; each row breaks one call ({@link UnsettledExitFaults}).
 */
@AllowsUnexpectedLogEvents(reason = 'each row drives a run through a failure on purpose; the exit, not its log line, is the subject')
class UnsettledRunExitSpec extends Specification implements BareGitRepoFixture, AppAssemblyFixture, ServeObservabilityFixture {

    @TempDir
    Path tempDir

    UnsettledExitWorld world

    def setup() {
        Path cloneDir = initWorkingRepo(tempDir, 'clone')
        writeMinimalProject(cloneDir)
        // The law's one check verifies in a fresh box, so the check-binding row has a box to leave.
        def stage = cloneDir.resolve('.gnomish/stages/build/stage.yaml')
        Files.writeString(stage, Files.readString(stage).replace('advancement: auto', '''\
verify:
  - type: command
    command: 'true'
    verifyIn: fresh-box
advancement: auto'''))
        commitAll(cloneDir, 'init')
        addConvergedOrigin(cloneDir, tempDir)
        def assembly = newAssembly(new ByteArrayInputStream(new byte[0]), sink(),
                FakeAgentSupport.propertiesFor('plain-round'))
        world = new UnsettledExitWorld(TaskGitFixture.real(), assembly, cloneDir, currentBranch(cloneDir), tempDir)
    }

    // Scenario: sandbox/sandbox-lifecycle / A run that ends without settling its box
    def "NFR-R3, D15: a run that leaves through #exit ends its tenure, and no live tenure holds an object of its box"() {
        given:
        fault(world)

        when:
        def result = world.take(pipeline())
        def objects = world.objects()

        then: 'the run left through the exit the row names'
        left(result)

        and: 'the tenure ended with the run'
        world.git.epochs().epochFor(UnsettledExitWorld.REF.id()).isEmpty()

        and: 'the box was not disposed: its objects are still there, every one with the epoch it was created under'
        objects.keySet().any { it.startsWith('gnomish-box-') }
        objects.values()*.get(FactoryDockerLabels.EPOCH_LABEL).toSet().size() == 1
        objects.values().every { it[FactoryDockerLabels.EPOCH_LABEL] != null }

        and: 'no live tenure holds one of them — the answer the empty book of a killed process gives'
        world.unheld(objects) == objects.keySet()
        world.unheldAfterKill(objects) == objects.keySet()

        where:
        [exit, fault, left] << UnsettledExits.ROWS
    }

    def "D15: the check-binding row leaves its fresh verification box behind beside the round box"() {
        given:
        world.supportFault = { new UnsettledExitFaults.CheckBindingThrows(it) }

        when:
        world.take(pipeline())
        def objects = world.objects()

        then: 'the verification box the binding created is still there, under its suffixed task label, and unheld'
        def verification = objects.findAll {
            it.value[FactoryDockerLabels.TASK_LABEL] == UnsettledExitWorld.KEY + '-v'
        }
        !verification.isEmpty()
        world.unheld(verification) == verification.keySet()
    }

    def "D15: the resume rows judge the resume's own box — the first run's box was salvaged and disposed by it"() {
        given:
        UnsettledExits.resumeOver(world, true)

        when:
        world.take(pipeline())

        then:
        world.docker.runs.contains([
            'rm',
            '-f',
            'gnomish-box-' + UnsettledExitWorld.KEY + '-s1'
        ])
        world.objects().keySet() == [
            'gnomish-box-' + UnsettledExitWorld.KEY + '-s2',
            'gnomish-net-' + UnsettledExitWorld.KEY + '-s2',
            'gnomish-vol-' + UnsettledExitWorld.KEY + '-s2'
        ] as Set
    }

    private static PipelineDefinition pipeline() {
        new PipelineDefinition('1', new AutonomyLimits(3), [
            new StageDefinition('build', 'purpose', [], [],
            new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'model-x', [:]),
            'stages/build/instructions.md', [], new AutonomyLimits(3), AdvancementMode.AUTO)
        ])
    }

    private static PrintStream sink() {
        new PrintStream(new ByteArrayOutputStream(), true, 'UTF-8')
    }
}
