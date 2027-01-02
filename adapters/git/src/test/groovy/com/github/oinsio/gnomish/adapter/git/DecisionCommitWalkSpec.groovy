package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.RegisteredCloneFixture
import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.git.RecordedDecision
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.Replies
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.gitobjects.CommitIdentity
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR8, NFR-R1 of add-decision-arbiter (design D9, D12 step 5): the one reader of a decision commit
 * names, for the last decision a task records, its number and the commit that appended it — on both
 * persistence media, and still after later writes have moved the register past it, so the live note
 * and a pickup's re-posted note name the same commit.
 */
class DecisionCommitWalkSpec extends Specification implements BareGitRepoFixture {

    private static final String TASK = 'PROJ-1'
    private static final Instant AT = Instant.parse('2026-12-07T10:00:00Z')
    private static final Decision FIRST = new Decision('keep it', 'implement', 'claude@built-in', AT, DecisionScope.TASK)
    private static final Decision SECOND = new Decision('drop it', 'implement', 'claude@built-in', AT, DecisionScope.STAGE)

    @TempDir
    Path tempDir

    private final GitProcessRunner runner = new GitProcessRunner()

    /** One medium: the repository its writers and the register live in, and its lifecycle store. */
    private static final class Medium {
        Path repo
        def store
    }

    private static TaskContext context() {
        new TaskContext(TASK, UntrustedText.tracker('t'), UntrustedText.tracker('b'), [])
    }

    private static TaskState state() {
        StartStates.at('implement')
    }

    private Medium host() {
        Path root = Files.createDirectories(tempDir.resolve('host'))
        Path cloneDir = initWorkingRepo(root, 'clone')
        Files.writeString(cloneDir.resolve('a.txt'), 'first')
        commitAll(cloneDir, 'init')
        RegisteredClone registered = RegisteredCloneFixture.registered(root.resolve('home'), cloneDir)
        def store = new GitTaskRepository(runner, registered, ClaimEpochSource.NONE, new VirtualClock())
        store.createTask(context(), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), state())
        new Medium(repo: cloneDir, store: store)
    }

    private Medium objects() {
        Path root = Files.createDirectories(tempDir.resolve('objects'))
        Path work = initWorkingRepo(root, 'seed-work')
        Files.writeString(work.resolve('a.txt'), 'first')
        commitAll(work, 'init')
        Path bareDir = initBareRepo(root, 'origin.git')
        addRemote(work, 'origin', bareDir.toString())
        gitOutput(work, 'push', 'origin', 'HEAD:refs/heads/base')
        def store = new GitObjectsTaskRepository(
                GitObjects.open(bareDir, Files.createDirectories(root.resolve('index'))), runner, bareDir,
                new CommitIdentity('gnomish-factory', 'gnomish-factory@localhost'),
                Clock.fixed(Instant.ofEpochSecond(1_700_000_000L), ZoneOffset.UTC),
                ClaimEpochSource.NONE)
        store.createTask(context(), TaskStart.commit(bareDir, 'refs/heads/base'),
                new BasePin('base', BaseRefKind.BRANCH, BaseRule.EXPLICIT_ARGUMENT), state())
        new Medium(repo: bareDir, store: store)
    }

    private String registered(Path repo) {
        gitOutput(repo, 'rev-parse', FactoryRegisterRefs.of(TASK).name()).trim()
    }

    private Optional<RecordedDecision> last(Path repo) {
        new DecisionCommitWalk(runner).last(repo, TASK)
    }

    // FR8, NFR-R1, D12 step 5: the commit the append registered is the one named, after later writes too
    def "FR8: the #medium medium names each decision's own commit, its number, and keeps naming it after later writes"() {
        given:
        Medium world = build.call(this)

        when: 'the first decision is appended, and a park is recorded over it'
        world.store.apply(TASK, new RunCommand.ArbiterDecided(FIRST, RuleFreeLaw.DEFINITION))
        String firstCommit = registered(world.repo)
        world.store.apply(TASK, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(state(), FinalContextFixture.ANY,
                new EscalationReport.AttemptsExhausted(1))), TrackerWrite.OWED))

        then: 'the register moved, and the read still names the decision commit with number one'
        registered(world.repo) != firstCommit
        last(world.repo).get() == new RecordedDecision(FIRST, 1, firstCommit)

        when: 'a second decision is appended'
        world.store.apply(TASK, Replies.returned(SECOND, RuleFreeLaw.DEFINITION))
        String secondCommit = registered(world.repo)

        then: 'the read names the second, its number two, its own commit'
        last(world.repo).get() == new RecordedDecision(SECOND, 2, secondCommit)
        secondCommit != firstCommit

        where:
        medium | build
        'host' | { DecisionCommitWalkSpec spec -> spec.host() }
        'objects' | { DecisionCommitWalkSpec spec -> spec.objects() }
    }

    // FR8: a task that records no decision, or has no register, owes no note: the read is empty
    def "FR8: a task with no decision, or with no register, reads as no decision"() {
        given:
        Medium world = host()

        expect:
        last(world.repo).isEmpty()
        new DecisionCommitWalk(runner).last(world.repo, 'PROJ-404').isEmpty()
    }

    // FR8: the task store hands the same read out through the port
    def "FR8: the task store's lastDecision is the walk's answer"() {
        given:
        Medium world = host()
        world.store.apply(TASK, new RunCommand.ArbiterDecided(FIRST, RuleFreeLaw.DEFINITION))
        def store = new GitTaskStore(runner, ClaimEpochSource.NONE, VirtualTimeGitRetries.gitInfrastructure(), new VirtualClock())

        expect:
        store.lastDecision(world.repo, TASK).get() == new RecordedDecision(FIRST, 1, registered(world.repo))
    }
}
