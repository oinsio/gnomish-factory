package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.adapter.engine.InMemoryAttemptPersistence
import com.github.oinsio.gnomish.adapter.pipeline.TrackerValidatorStub
import com.github.oinsio.gnomish.app.console.SystemConsoleIO
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.VisitOpening
import com.github.oinsio.gnomish.testfixtures.standin.StandIn
import java.nio.file.Files
import java.nio.file.Path
import org.springframework.beans.factory.support.DefaultListableBeanFactory
import org.springframework.boot.DefaultApplicationArguments
import spock.lang.Specification
import spock.lang.TempDir

/**
 * The identity spec of design D23 of model-task-run-aggregate (FR14): an in-place run applies an
 * arbiter's decision to the task run it keeps in memory, by the rule a branch write asks, and the
 * engine continues from the run that answer applied. The real in-place drive, {@link
 * ManualRunDrive#drive}, runs on the production assembly over a clone it writes no ref to: the
 * gnome (the fake agent) asks on its first round, the stage's arbiter (the same
 * binary under the decisions block's model) chooses the first option through the real consult, and
 * the next round completes. The drive is built through the composition root's own bean method,
 * over a round persistence the spec holds, so the spec reads the rounds the run recorded.
 *
 * <p>Without the attachment in {@code driveInPlace} the consult has no decision log, refuses, and
 * the run ends aborted after its first round.
 */
class InPlaceArbiterDecisionSpec extends Specification implements AppAssemblyFixture, ManualRunPipelineFixture {

    @TempDir
    Path tempDir

    // Scenario: pipeline/decision-arbiter / An in-place run continues in a visit the decision opened
    def "FR14, D23: an in-place run continues after the arbiter's decision in a visit the decision opened"() {
        given: 'an in-place workspace whose one stage has an arbiter, the gnome asking once and then completing'
        Path workspace = Files.createDirectories(tempDir.resolve('workspace'))
        writeArbiteredPipeline(workspace)
        // The consult of a read-only arbiter takes the working copy's state through git, so the
        // workspace is a clone; the run itself writes no ref and no task folder there.
        makeProjectRootAGitClone(workspace)
        def refsBefore = gitOutput(workspace, 'for-each-ref')
        def link = StandIn.link(tempDir.resolve('decision-then-plain'), 'agent-arbitered')
        def properties = new FactoryProperties('factory-01', link.toString(), null, null)
        def persistence = new InMemoryAttemptPersistence()
        def output = new ByteArrayOutputStream()
        def drive = drive(workspace, properties, persistence, new PrintStream(output, true, 'UTF-8'))

        when: 'the in-place drive runs the task'
        drive.drive(new DefaultApplicationArguments(
                        "--dir=${workspace}".toString(),
                        '--task=do the thing',
                        '--task-id=inplace-arbiter-1',
                        '--mode=in-place'))

        then: 'the run completed: the gnome asked, the arbiter was consulted, the next round ran'
        noExceptionThrown()
        def argv = FakeAgentSupport.capturedInvocations(tempDir.resolve('decision-then-plain.log'))
        argv.size() == 3

        and: 'the asking round was recorded unburned, its consult counted'
        persistence.entries().size() == 2
        def asking = persistence.entries()[0].state()
        asking.attempts()*.result() == [
            AttemptRecord.Result.DECISION_NEEDED
        ]
        asking.consultsUsed() == 1

        and: 'the next round ran in the visit the decision opened, from round 0 with the history restarted'
        def after = persistence.entries()[1].state()
        def decidedVisit = asking.visit().next(VisitOpening.DECIDED)
        after.attempts().size() == 1
        after.attempts()[0].visit() == decidedVisit.number()
        after.attempts()[0].round() == 0
        after.attempts()[0].result() == AttemptRecord.Result.PASSED

        and: 'the decision was in the run\'s context: the terminal text lists it, by the arbiter'
        def printed = output.toString('UTF-8')
        printed.contains('Decisions:')
        printed.contains('refactor')

        and: 'nothing was written outside the process: no ref moved or was added, no task folder in the workspace'
        gitOutput(workspace, 'for-each-ref') == refsBefore
        !Files.exists(workspace.resolve('.gnomish-task'))
    }

    /** The in-place drive as the root's bean method builds it, over {@code persistence}. */
    private ManualRunDrive drive(Path workspace, FactoryProperties properties, InMemoryAttemptPersistence persistence,
            PrintStream output) {
        def manualRun = new ManualRunConfiguration()
        def clone = RegisteredCloneFixture.lazy {
            RegisteredCloneFixture.unregistered(tempDir.resolve('home/.gnomish'), workspace)
        }
        def scope = RegisteredCloneFixture.projectScope(clone, properties)
        def assembly = newAssembly(null, output, properties).withRunSummary(pickupHolder)
        manualRun.manualRunDrive(
                scope,
                new PipelineStartup(TrackerValidatorStub.plainSource(), manualRun.workspaceFactory(), properties),
                new AdHocTaskSynthesizer(rootTimeEquipment().clock(), new Random()),
                assembly,
                persistence,
                new SystemConsoleIO(new ByteArrayInputStream(new byte[0]), output),
                // An in-place run reaches no git-mode runner.
                new DefaultListableBeanFactory().getBeanProvider(ManualRunners))
    }

    private void writeArbiteredPipeline(Path workspace) {
        write(workspace, 'config.yaml', 'schemaVersion: "1"\nautonomy:\n  attemptLimit: 3\n')
        write(workspace, 'pipeline.yaml', 'stages:\n  - build\n')
        write(workspace, 'stages/build/stage.yaml', '''\
purpose: build the thing
executor:
  type: agent-cli
  model: model-x
instructions: stages/build/instructions.md
verify:
  - type: builtin
    name: files_exist
    params:
      files: []
advancement: auto
decisions:
  executor:
    type: agent-cli
    model: arbiter-model
  rulesFile: stages/build/rules.md
  maxDecisions: 3
''')
        write(workspace, 'stages/build/instructions.md', 'build it\n')
        write(workspace, 'stages/build/rules.md', 'Rule 1: prefer the refactor.\n')
    }
}
