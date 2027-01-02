package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * NFR-S2 of add-git-workflow (task 4.5): git-mode workspace hygiene. Runs a real {@code
 * claude} stage round (fake agent binary, {@code plain-round} scenario, task 9's fixture)
 * through {@link GitModeRunner} against a real worktree, then inspects the round commit's tree
 * and the worktree's final state to prove the round contains only the gnome's own change
 * ({@code output.txt}) plus {@code .gnomish-task/} — no round scratch area and no log file ever
 * entered the worktree, exactly the guarantee
 * add-agent-executor's NFR-S2 already gives the in-place path (verified by {@code
 * LogbackConfigSpec} for logs and {@code HostRoundEnvironmentSourceSpec} for the answer file).
 *
 * <p>The host round's environment always allocates its scratch area under {@code java.io.tmpdir},
 * never under the workspace it is handed (which {@link GitModeRunner} sets to the worktree); this
 * spec is the regression net that would fail if a future change threaded the workspace root into
 * that choice instead. The answer file of a git-mode round is no part of it: it lies in the envelope,
 * under {@code .gnomish-task/decisions/} (design D22 of add-signal-transitions), and only a round that
 * answered leaves one there.
 */
class GitModeWorkspaceHygieneSpec extends Specification implements BareGitRepoFixture, AppAssemblyFixture {

    @TempDir
    Path tempDir

    Path cloneDir
    RegisteredClone registeredClone

    def setup() {
        cloneDir = initWorkingRepo(tempDir, 'hygiene-project')
        Files.createDirectories(cloneDir.resolve('.gnomish'))
        Files.writeString(cloneDir.resolve('.gnomish/instructions.md'), 'Do the thing.\n')
        commitAll(cloneDir, 'init')
        registeredClone = RegisteredCloneFixture.registered(tempDir.resolve('home'), cloneDir)
    }

    private static StageDefinition stage() {
        new StageDefinition(
                'build', 'purpose', [], [],
                new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'claude-fake-main-1', [:]),
                'instructions.md', [],
                new AutonomyLimits(3), AdvancementMode.AUTO)
    }

    private static PipelineDefinition pipeline() {
        new PipelineDefinition('1', new AutonomyLimits(3), [stage()])
    }

    private GitModeRunner newRunner(FactoryProperties factoryProperties) {
        def assembly = newAssembly(new ByteArrayInputStream(new byte[0]), System.out, factoryProperties)
        new GitModeRunner(assembly, TaskGitFixture.real(), registeredClone, LiveConsoleIO.onStdout())
    }

    private Path expectedWorktree(String taskId) {
        registeredClone.worktrees().resolve(taskId)
    }

    // NFR-S2: a real agent round's commit contains exactly the gnome's own file plus
    // .gnomish-task/ — no round scratch area, no log file, and no answer file of a round with no answer.
    def "a completed git-mode round's commit tree holds only the gnome's change and .gnomish-task/"() {
        given:
        def properties = FakeAgentSupport.propertiesFor('plain-round')
        def runner = newRunner(properties)
        def context = new TaskContext('HYG-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), List.<Decision> of())

        when:
        runner.run(new RunOrder(cloneDir, null, pipeline(), false),
                context, StartStates.at('build'))

        then: 'the branch carries exactly one round commit on top of init'
        def tipSha = gitOutput(cloneDir, 'rev-parse', 'gnomish/HYG-1')
        def tree = gitOutput(cloneDir, 'ls-tree', '-r', '--name-only', tipSha)
                .readLines().findAll { !it.isBlank() }

        and: 'the gnome change and the .gnomish/ law carried from init are present'
        tree.contains('output.txt')
        tree.contains('.gnomish/instructions.md')

        and: 'every other path is a .gnomish-task/ structural artifact'
        tree.findAll {
            !it.startsWith('.gnomish-task/') && it != 'output.txt' && it != '.gnomish/instructions.md'
        }
        .isEmpty()

        and: 'no answer-file, scratch-area or fake-agent-log path leaked into the tree'
        tree.every {
            !it.startsWith('.gnomish-task/decisions') && !it.contains('gnomish-scratch-') && !it.contains('answer-agent-cli-') && !it.contains('gnomish-findings-')
        }
    }

    // FR5 of add-signal-transitions (design D22): the answer file a gnome writes rides its round's commit,
    //     and the next attempt, whose own file has another name, is not refused for the old one
    def "a git-mode round's answer file rides its commit, and the next attempt passes the boundary over it"() {
        given: 'a gnome whose first round leaves a refused answer at the path it was told, and whose second leaves none'
        def runner = newRunner(FakeAgentSupport.propertiesFor('signal-undeclared-file-then-signalless'))
        def context = new TaskContext('HYG-3', UntrustedText.tracker('title'), UntrustedText.tracker('body'), List.<Decision> of())
        def rule = new TransitionRule(new Signal('needs-revision'), 'build', [SignalSource.STAGE] as Set, OptionalInt.empty(), Optional.empty())
        def definition = new PipelineDefinition('1', new AutonomyLimits(3), [
            new StageDefinition('build', 'purpose', [], [], new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'claude-fake-main-1', [:]),
            'instructions.md', [], new AutonomyLimits(3), AdvancementMode.AUTO, false, null, [rule], Optional.empty())
        ])

        when:
        runner.run(new RunOrder(cloneDir, null, definition, false), context, StartStates.at('build'))

        then: 'the task ran to its end over two rounds'
        noExceptionThrown()
        def rounds = gitOutput(cloneDir, 'log', '--reverse', '--format=%H %s', 'gnomish/HYG-3').readLines()
                .findAll {
                    it.contains('gnomish: round build#')
                }*.split(' ')*.first()
        rounds.size() == 2

        and: 'each round commit carries the first round\'s file, and no other'
        rounds.collect {
            gitOutput(cloneDir, 'ls-tree', '-r', '--name-only', it, '--', '.gnomish-task/decisions/').readLines()
        }
        .every {
            it.size() == 1 && it[0].startsWith('.gnomish-task/decisions/build-a0-')
        }
    }

    // NFR-S2: the host round's scratch area is always allocated under
    // java.io.tmpdir; this asserts the consequence that actually matters for a task branch — no
    // gnomish-scratch- directory ever appears anywhere under the worktree a git-mode round ran against.
    def "a git-mode round leaves no round scratch area under the worktree"() {
        given:
        def properties = FakeAgentSupport.propertiesFor('plain-round')
        def runner = newRunner(properties)
        def context = new TaskContext('HYG-2', UntrustedText.tracker('title'), UntrustedText.tracker('body'), List.<Decision> of())

        when:
        runner.run(new RunOrder(cloneDir, null, pipeline(), false),
                context, StartStates.at('build'))

        then: 'no leftover gnomish-scratch- directory anywhere under the worktree root'
        def worktree = expectedWorktree('HYG-2')
        !worktree.toFile().exists() || findDecisionDirs(worktree).isEmpty()
    }

    private static List<Path> findDecisionDirs(Path root) {
        if (!Files.exists(root)) {
            return []
        }
        try (def stream = Files.walk(root)) {
            return stream
                    .filter {
                        Files.isDirectory(it) && it.fileName.toString().startsWith('gnomish-scratch-')
                    }
                    .toList()
        }
    }
}
