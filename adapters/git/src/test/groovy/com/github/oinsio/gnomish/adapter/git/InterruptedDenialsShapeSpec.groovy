package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper
import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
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
 * The denials commit changes no shape (FR16, FR17 of fix-egress-denial-channel; design D16,
 * {@code crash-consistency.md} item 12): over the three tips the settlement writes it on — a round
 * killed mid-way (gnome commits admitted above the register), a recorded park and a recorded abort —
 * every reader of the pair that decides on a commit subject or on the registered envelope answers for
 * the commit what it answered for the commit below, and the next pickup's lifecycle commit lands over
 * it as it would have.
 *
 * <p>The readers are those task 8.1 listed: the branch classifier (through {@code
 * GitShowTip.isCleanupCommit} for its cleanup fact), {@link SnapshotTipCheck}, the usage walk, the
 * decision walk, the salvage trailer read and, by the next lifecycle commit landing, the range
 * judgement above the register. {@code PendingChain}, {@code RoundSubject.parse} and {@code
 * SnapshotJudgement} are reached only behind a snapshot or a pending subject, which no such tip has.
 */
class InterruptedDenialsShapeSpec extends Specification implements BareGitRepoFixture {

    static final String TASK = 'PROJ-1'
    static final String BRANCH = 'gnomish/PROJ-1'
    static final String HEAD = 'refs/heads/' + BRANCH
    static final String REGISTER = 'refs/gnomish-factory/PROJ-1'
    static final BasePin PIN = new BasePin('base', BaseRefKind.BRANCH, BaseRule.EXPLICIT_ARGUMENT)
    static final Denial DENIAL = new Denial(new Finding('egress denied: paste.example.com:443', null, null),
    new DenialIdentity('0123456789abcdef0123456789abcdef', '7'))
    static final TaskState STAGE = StartStates.at('implement')

    @TempDir
    Path tempDir

    def runner = new GitProcessRunner()
    Path clone
    GitObjectsTaskRepository repository

    def setup() {
        Path seed = initWorkingRepo(tempDir, 'seed')
        Files.writeString(seed.resolve('a.txt'), 'first')
        commitAll(seed, 'init')
        Path origin = initBareRepo(tempDir, 'origin.git')
        addRemote(seed, 'origin', origin.toString())
        gitOutput(seed, 'push', 'origin', 'HEAD:refs/heads/base')
        clone = tempDir.resolve('factory-clone')
        seedClone(tempDir, origin.toString(), clone)
        repository = new GitObjectsTaskRepository(
                GitObjects.open(clone.resolve('.git'), Files.createDirectories(tempDir.resolve('index'))),
                runner, clone, new CommitIdentity('gnomish-factory', 'gnomish-factory@localhost'),
                Clock.fixed(Instant.ofEpochSecond(1_700_000_000L), ZoneOffset.UTC), ClaimEpochSource.NONE)
        repository.createTask(new TaskContext(TASK, UntrustedText.tracker('t'), UntrustedText.tracker('b'), []),
        TaskStart.commit(clone, 'refs/remotes/origin/base'), PIN, STAGE)
        repository.apply(TASK, new RunCommand.ArbiterDecided(new Decision('proceed', 'implement', 'operator', Instant.EPOCH, DecisionScope.TASK), RuleFreeLaw.DEFINITION))
    }

    // FR16, FR17, D16: every reader answers alike, and the next pickup's commit lands over the denials commit
    // Scenario: git/git-task-persistence / The denials commit changes no shape
    def "FR16: on #tip the denials commit leaves every reader's answer and the next pickup as they were"() {
        given:
        arrange(this)
        def below = rev(HEAD)
        def answersBelow = answers()

        when:
        assert repository.append(TASK, [DENIAL])

        then: 'every reader answers what it answered for the commit below'
        def denials = rev(HEAD)
        answers() == answersBelow
        !salvageCommit().names(TASK, below, below, denials)

        when: "the next pickup's lifecycle commit"
        next(repository)

        then: 'it lands on the denials commit, and the list is kept'
        def after = rev(HEAD)
        rev(after + '^') == denials
        rev(REGISTER) == after
        TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(
                        gitOutput(clone, 'show', after + ':.gnomish-task/task.json')))).interruptedRoundDenials() == [DENIAL]

        where:
        tip | arrange | next
        'a round killed mid-way' | { InterruptedDenialsShapeSpec s ->
            s.admitMidRound()
        } | { GitObjectsTaskRepository r ->
            r.apply(TASK, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Paused(STAGE, FinalContextFixture.ANY, 'implement')), TrackerWrite.NONE))
        }
        'a recorded park' | { InterruptedDenialsShapeSpec s ->
            s.parked()
        } | { GitObjectsTaskRepository r ->
            r.apply(TASK, new RunCommand.ReturnWithoutReply())
        }
        'a recorded abort' | { InterruptedDenialsShapeSpec s ->
            s.aborted()
        } | { GitObjectsTaskRepository r ->
            r.apply(TASK, new RunCommand.ReturnWithoutReply())
        }
    }

    /** What each reader answers for the pair as it stands. */
    private Map<String, Object> answers() {
        def registered = new FactoryRegisterRead(runner).registered(clone, TASK).get()
        [
            shape : new GitTaskBranches(runner, ClaimEpochSource.NONE, VirtualTimeGitRetries.gitInfrastructure())
            .classifyShape(clone, TASK),
            cleanup : new GitShowTip(runner, clone, registered).isCleanupCommit(),
            snapshot : new SnapshotTipCheck(runner, clone).inspect(TASK),
            usage : new UsageHistoryWalker(runner, VirtualTimeGitRetries.gitInfrastructure()).walk(clone, TASK),
            decision : new DecisionCommitWalk(runner).last(clone, TASK),
        ]
    }

    private SalvageCommit salvageCommit() {
        new SalvageCommit(runner, clone, new PairCommitWrite(GitObjects.open(clone.resolve('.git'),
                Files.createDirectories(tempDir.resolve('salvage-index')))), ClaimEpochSource.NONE,
                Clock.fixed(Instant.EPOCH, ZoneOffset.UTC))
    }

    private String rev(String name) {
        gitOutput(clone, 'rev-parse', name)
    }

    void parked() {
        repository.apply(TASK, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(STAGE, FinalContextFixture.ANY,
                new EscalationReport.AttemptsExhausted(1))), TrackerWrite.NONE))
    }

    void aborted() {
        repository.apply(TASK, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Aborted(STAGE, FinalContextFixture.ANY,
                new AttemptKey(TASK, 'implement', 0), UntrustedText.factory('killed'))), TrackerWrite.NONE))
    }

    /** One gnome commit, harvested into the quarantine and admitted mid-round: the tip above its register. */
    void admitMidRound() {
        def box = new LocalBoxEnvironment(clone, Files.createDirectories(tempDir.resolve('box')))
        box.materialize(BRANCH, null)
        Files.writeString(box.workingCopy.resolve('gnome.txt'), 'gnome work')
        gitOutput(box.workingCopy, 'add', '-A')
        gitOutput(box.workingCopy, 'commit', '-q', '-m', 'gnome work')
        box.harvest()
        def admission = new HarvestAdmission(runner, clone)
        assert admission.admit(TASK, admission.quarantined(TASK),
        AdmissionRule.midRound(new AttemptKey(TASK, 'implement', 0), RoundToken.of('a' * 40))) instanceof AdmittedRange.Admitted
        assert rev(HEAD) != rev(REGISTER)
    }
}
