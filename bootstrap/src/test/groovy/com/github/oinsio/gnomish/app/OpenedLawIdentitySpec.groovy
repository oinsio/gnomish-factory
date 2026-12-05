package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.adapter.check.ShellCommandCheckRunner
import com.github.oinsio.gnomish.app.workspace.DirectoryWorkspace
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.testfixtures.TestChildEnvironment
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR1 of harden-verification-integrity (design D8 as amended 2026-12-04, its identity spec): a run
 * opens its law once, and every environment of the run is sealed with the tree that opening read at
 * the run's first seal. On a real working tree — the in-place mode's law, which the gnome writes —
 * a law file edited after the first check's environment was sealed does not reach a later check's
 * environment, and the engine assembly takes back the very opening the describe preflight carried.
 */
class OpenedLawIdentitySpec extends Specification implements AppAssemblyFixture {

    @TempDir
    Path tempDir

    // Scenario: verification/sealed-assets / A working-tree law is sealed as the run first read it
    def "FR1: a working-tree law edited after the first seal reaches a later environment as the first seal read it"() {
        given: 'a run bound to a working tree, its law opened once through the composition root'
        Path workspace = Files.createDirectories(tempDir.resolve('work'))
        Path script = workspace.resolve('.gnomish/verify/run-tests.sh')
        Files.createDirectories(script.parent)
        Files.writeString(script, 'echo first-reading\n')
        def assembly = newAssembly(FakeAgentSupport.propertiesFor('plain-round'))
        def opened = assembly.openLaw(LawBinding.workingTree(workspace))
        def runner = new ShellCommandCheckRunner(new VirtualClock()).forRun(TestChildEnvironment.hostAllowlist(), opened.environmentLaw())

        when: 'a first check of the run gets its environment, then the gnome edits the law file in the tree'
        check(runner, workspace, 'seen-first.txt')
        Files.writeString(script, 'echo gnome-edit\n')

        and: 'a later check of the same run gets its environment'
        check(runner, workspace, 'seen-later.txt')

        then: 'the later environment holds the file as the first seal read it; the tree holds the edit'
        Files.readString(workspace.resolve('seen-first.txt')) == 'echo first-reading\n'
        Files.readString(workspace.resolve('seen-later.txt')) == 'echo first-reading\n'
        Files.readString(script) == 'echo gnome-edit\n'

        when: 'the run describes and assembles with the law it opened'
        def described = assembly.describe(new RunOrder(workspace, null, new PipelineDefinition('1', new AutonomyLimits(1), []), false),
        new DescribeMedium.NoStageRuns(), [], opened) as DescribedLaw

        then: 'the engine assembly takes back the same opening, never a second one'
        described.law().is(opened)
        RunLaw.of(described.law()).is(opened)
    }

    def "FR1: the engine assembly refuses a law no opening of the root produced"() {
        given:
        def foreign = OpenedLaws.of(LawBinding.workingTree(tempDir))

        when:
        RunLaw.of(foreign)

        then:
        def e = thrown(IllegalArgumentException)
        e.message.contains('RunAssembly.openLaw')
    }

    /** One command check of the run, copying what its environment's law directory holds into {@code into}. */
    private static void check(ShellCommandCheckRunner runner, Path workspace, String into) {
        def result = ShellCheckRounds.run(runner,
                VerifyChecks.command('cp "$GNOMISH_LAW_DIR/verify/run-tests.sh" ' + into), new DirectoryWorkspace(workspace))
        assert !(result instanceof ExecutionResult.Failed)
    }
}
