package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.adapter.git.state.InterruptedRoundDenials
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper
import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent
import com.github.oinsio.gnomish.app.port.git.TaskRecord
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.AttemptKey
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
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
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
 * The denials commit of the container's bare-object writer (FR16, FR17, NFR-R4 of
 * fix-egress-denial-channel; design D16): {@link GitObjectsTaskRepository#append} on a real factory
 * clone — the registered envelope with the list appended by identity, {@code task.json} the only
 * path, on the tip, the register moved to it in one transaction; nothing written when the list adds
 * nothing or the registered commit holds no envelope; and over a tip above its register, the range a
 * mid-round admission took carried under the register.
 */
class InterruptedDenialsCommitSpec extends Specification implements BareGitRepoFixture {

    static final String TASK = 'PROJ-1'
    static final String BRANCH = 'gnomish/PROJ-1'
    static final String HEAD = 'refs/heads/' + BRANCH
    static final String REGISTER = 'refs/gnomish-factory/PROJ-1'
    static final BasePin PIN = new BasePin('base', BaseRefKind.BRANCH, BaseRule.EXPLICIT_ARGUMENT)
    static final Denial DENIAL = new Denial(
    new Finding('egress denied: paste.example.com:443', 'paste.example.com:443/upload', null),
    new DenialIdentity('0123456789abcdef0123456789abcdef', '7'))

    @TempDir
    Path tempDir

    Path clone
    RangeAboveRegisterSpec.RecordingGit git = new RangeAboveRegisterSpec.RecordingGit(new GitProcessRunner())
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
                git, clone, new CommitIdentity('gnomish-factory', 'gnomish-factory@localhost'),
                Clock.fixed(Instant.ofEpochSecond(1_700_000_000L), ZoneOffset.UTC), ClaimEpochSource.NONE)
        repository.createTask(new TaskContext(TASK, UntrustedText.tracker('t'), UntrustedText.tracker('b'), []),
        TaskStart.commit(clone, 'refs/remotes/origin/base'), PIN, StartStates.at('implement'))
    }

    private void park() {
        repository.apply(TASK, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(StartStates.at('implement'), FinalContextFixture.ANY,
                new EscalationReport.AttemptsExhausted(1))), TrackerWrite.OWED))
    }

    private String rev(String name) {
        gitOutput(clone, 'rev-parse', name)
    }

    private TaskRecord recordAt(String commit) {
        TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(
                        gitOutput(clone, 'show', commit + ':.gnomish-task/task.json'))))
    }

    // FR16, D16: the receipt's sibling — task.json alone, on the tip, the register with it
    // Scenario: git/git-task-persistence / The denials commit appends the list
    def "FR16: the denials commit writes the denial into the list and changes no other path"() {
        given: 'a parked task whose kept guard held a denial no record reports'
        park()
        def below = rev(HEAD)

        when:
        def written = repository.append(TASK, [DENIAL])

        then: 'one commit on the tip, the register naming it, under the fixed subject'
        written
        def tip = rev(HEAD)
        rev(tip + '^') == below
        rev(REGISTER) == tip
        gitOutput(clone, 'log', '-1', '--format=%s', tip) == ServiceCommitMessages.subject(TaskLifecycleEvent.INTERRUPTED_DENIALS)

        and: 'task.json is the only path it changed, and the list holds the denial with its identity'
        gitOutput(clone, 'diff', '--name-only', below, tip) == '.gnomish-task/task.json'
        recordAt(tip).interruptedRoundDenials() == [DENIAL]

        and: 'every other field is the registered document as written'
        def registered = TaskJsonMapper.readDto(UntrustedText.branchDocument(gitOutput(clone, 'show', below + ':.gnomish-task/task.json')))
        TaskJsonMapper.readDto(UntrustedText.branchDocument(gitOutput(clone, 'show', tip + ':.gnomish-task/task.json'))) ==
                InterruptedRoundDenials.appended(registered, [DENIAL]).get()
    }

    // FR16, NFR-R4: a second settlement of a guard whose denials are recorded writes nothing
    // Scenario: git/git-task-persistence / An entry is appended once
    def "FR16: a denial whose identity the list already holds writes no commit"() {
        given:
        park()
        assert repository.append(TASK, [DENIAL])
        def tip = rev(HEAD)

        when:
        def written = repository.append(TASK, [DENIAL])

        then:
        !written
        rev(HEAD) == tip
        rev(REGISTER) == tip
    }

    // FR16: an empty offer reads no pair and writes nothing
    def "FR16: an empty list writes nothing and reads no pair"() {
        given:
        def tip = rev(HEAD)
        git.calls.clear()

        expect:
        !repository.append(TASK, [])
        git.calls.isEmpty()
        rev(HEAD) == tip
    }

    // FR16, D16: a registered commit with no envelope (a delivered tip after its cleanup) takes no denials commit
    def "FR16: a registered commit carrying no envelope takes no denials commit"() {
        given: 'a completed task whose cleanup commit removed the envelope'
        repository.apply(TASK, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Completed(StartStates.at('implement'), FinalContextFixture.ANY)), TrackerWrite.OWED))
        repository.finishCleanup(TASK)
        def tip = rev(HEAD)

        expect:
        !repository.append(TASK, [DENIAL])
        rev(HEAD) == tip
        rev(REGISTER) == tip
    }

    // FR16, D16: a round killed mid-way leaves admitted gnome commits above the register; the denials
    //     commit stands on them and carries the register over the judged range
    // Scenario: git/git-task-persistence / A denials commit on a tip above its register
    def "FR16: over a tip a mid-round harvest moved, the denials commit stands on the tip and the register names it"() {
        given:
        def registered = rev(REGISTER)
        def admitted = admitMidRound()
        assert rev(HEAD) == admitted && registered != admitted

        when:
        def written = repository.append(TASK, [DENIAL])

        then: 'the commit stands on the harvested tip, keeps its content, and the register names it'
        written
        def tip = rev(HEAD)
        rev(tip + '^') == admitted
        rev(REGISTER) == tip
        gitOutput(clone, 'show', tip + ':gnome.txt') == 'gnome work'
        gitOutput(clone, 'diff', '--name-only', admitted, tip) == '.gnomish-task/task.json'

        and: 'the document is the registered one with the list appended'
        recordAt(tip).interruptedRoundDenials() == [DENIAL]
        recordAt(tip).context() == recordAt(registered).context()
    }

    /** One gnome commit, harvested into the quarantine and admitted mid-round by the clone. */
    private String admitMidRound() {
        def box = new LocalBoxEnvironment(clone, Files.createDirectories(tempDir.resolve('box')))
        box.materialize(BRANCH, null)
        Files.writeString(box.workingCopy.resolve('gnome.txt'), 'gnome work')
        gitOutput(box.workingCopy, 'add', '-A')
        gitOutput(box.workingCopy, 'commit', '-q', '-m', 'gnome work')
        def top = gitOutput(box.workingCopy, 'rev-parse', 'HEAD')
        box.harvest()
        def admission = new HarvestAdmission(new GitProcessRunner(), clone)
        def range = admission.admit(TASK, admission.quarantined(TASK),
                AdmissionRule.midRound(new AttemptKey(TASK, 'implement', 0), RoundToken.of('a' * 40)))
        assert range instanceof AdmittedRange.Admitted
        top
    }
}
