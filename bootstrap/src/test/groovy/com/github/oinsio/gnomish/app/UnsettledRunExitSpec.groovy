package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

class UnsettledRunExitSpec extends Specification implements BareGitRepoFixture, AppAssemblyFixture, ServeObservabilityFixture {

    @TempDir
    Path tempDir

    UnsettledExitWorld world

    def setup() {
        Path cloneDir = initWorkingRepo(tempDir, 'clone')
        writeMinimalProject(cloneDir)
        commitAll(cloneDir, 'init')
        addConvergedOrigin(cloneDir, tempDir)
        def assembly = newAssembly(new ByteArrayInputStream(new byte[0]), sink(),
                FakeAgentSupport.propertiesFor('plain-round'))
        world = new UnsettledExitWorld(TaskGitFixture.real(), assembly, cloneDir, currentBranch(cloneDir), tempDir)
    }

    def "probe #exit"() {
        given:
        fault(world)

        when:
        def result = world.take(pipeline())

        then:
        println "EXIT: $exit"
        println "RESULT: ${result.getClass().simpleName} ${result.hasProperty('cause') ? result.cause : result}".take(200) + " CAUSE: " + (result.properties.cause?.toString()?.take(400))
        println "TAIL: ${world.docker.runs.drop(13).collect { it.take(3) }}"
        println "OBJECTS: ${world.objects().keySet()}"
        println "RUNS: ${world.docker.runs.collect { it.take(3) }}"
        println "UNHELD: ${world.unheld(world.objects())}"
        true

        where:
        exit << ['engine', 'createdBranch', 'recordAborted', 'revocation', 'keepListing']
        fault << [
            { UnsettledExitWorld w -> w.supportFault = { new UnsettledExitFaults.EngineThrows(it) } },
            { UnsettledExitWorld w -> w.gitFault = { g -> g.withBranches(new UnsettledExitFaults.AdoptionThrowsAfterBox(g.branches(), { w.docker.runs.any { it.take(2) == ['run', '-d'] } })) } },
            { UnsettledExitWorld w -> w.supportFault = { new UnsettledExitFaults.RecordAbortedThrows(it) } },
            { UnsettledExitWorld w -> w.lossFlag.claimLost(UnsettledExitWorld.REF, 'the claim was lost') },
            { UnsettledExitWorld w ->
                def scripted = w.docker.onRun
                w.docker.onRun = { List<String> args -> args.take(2) == ['ps', '-a'] ? com.github.oinsio.gnomish.sandbox.environment.DockerResult.of(1, '', 'daemon gone') : scripted(args) }
            },
        ]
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
