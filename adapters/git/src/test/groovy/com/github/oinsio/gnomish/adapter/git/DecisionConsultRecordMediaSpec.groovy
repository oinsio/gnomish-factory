package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper
import com.github.oinsio.gnomish.adapter.git.state.TaskStateJson
import com.github.oinsio.gnomish.app.RegisteredCloneFixture
import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionCapReached
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.RecordedConsult
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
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
 * NFR-O1, UX2 of add-decision-arbiter (design D17 as amended at task 7.1a): a task parked on a
 * decision request its arbiter could not decide, or on a spent cap, keeps the consult and the cap in
 * the task record's last escalation on both persistence media — the host worktree ({@link
 * GitTaskRepository}) and the bare objects ({@link GitObjectsTaskRepository}) — both writing it
 * through the one task-record mapper, so the two documents carry the same escalation, field for field.
 */
class DecisionConsultRecordMediaSpec extends Specification implements BareGitRepoFixture {

    private static final String TASK_JSON = '.gnomish-task/task.json'
    private static final Instant AT = Instant.parse('2026-12-07T10:00:00Z')

    @TempDir
    Path tempDir

    private static TaskContext context(List<Decision> decisions = []) {
        new TaskContext('PROJ-1', UntrustedText.tracker('t'), UntrustedText.tracker('b'), decisions)
    }

    private static TaskState state() {
        StartStates.at('implement')
    }

    private static TaskOutcome parked(EscalationReport report) {
        new TaskOutcome.Escalated(state(), FinalContextFixture.ANY, report)
    }

    /** The host medium's tip task.json after the park. */
    private String hostPark(EscalationReport report, List<Decision> decisions = []) {
        Path root = Files.createDirectories(tempDir.resolve('host'))
        Path cloneDir = initWorkingRepo(root, 'clone')
        Files.writeString(cloneDir.resolve('a.txt'), 'first')
        commitAll(cloneDir, 'init')
        RegisteredClone registered = RegisteredCloneFixture.registered(root.resolve('home'), cloneDir)
        def repository = new GitTaskRepository(new GitProcessRunner(), registered, ClaimEpochSource.NONE, new VirtualClock())
        repository.createTask(context(decisions), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), state())
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(parked(report)), TrackerWrite.OWED))
        gitOutput(registered.worktrees().resolve('PROJ-1'), 'show', 'HEAD:' + TASK_JSON)
    }

    /** The bare-object medium's tip task.json after the same park. */
    private String objectsPark(EscalationReport report, List<Decision> decisions = []) {
        Path root = Files.createDirectories(tempDir.resolve('objects'))
        Path work = initWorkingRepo(root, 'seed-work')
        Files.writeString(work.resolve('a.txt'), 'first')
        commitAll(work, 'init')
        Path bareDir = initBareRepo(root, 'origin.git')
        addRemote(work, 'origin', bareDir.toString())
        gitOutput(work, 'push', 'origin', 'HEAD:refs/heads/base')
        def repository = new GitObjectsTaskRepository(
                GitObjects.open(bareDir, Files.createDirectories(root.resolve('index'))), new GitProcessRunner(), bareDir,
                new CommitIdentity('gnomish-factory', 'gnomish-factory@localhost'),
                Clock.fixed(Instant.ofEpochSecond(1_700_000_000L), ZoneOffset.UTC),
                ClaimEpochSource.NONE)
        repository.createTask(context(decisions), TaskStart.commit(bareDir, 'refs/heads/base'),
                new BasePin('base', BaseRefKind.BRANCH, BaseRule.EXPLICIT_ARGUMENT), state())
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(parked(report)), TrackerWrite.OWED))
        gitOutput(bareDir, 'show', 'refs/heads/gnomish/PROJ-1:' + TASK_JSON)
    }

    private static EscalationReport lastEscalation(String taskJson) {
        TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(taskJson))).lastEscalation()
    }

    private static def escalationNode(String taskJson) {
        TaskStateJson.mapper().readTree(taskJson).get('lastEscalation')
    }

    // Scenario: git/git-task-persistence / A parked decision request keeps its consult
    def "NFR-O1, UX2: a request the arbiter could not decide is parked with its consult on both media"() {
        given:
        def consult = new RecordedConsult('claude@built-in', DecisionScope.TASK, AT,
                new RecordedConsult.CannotDecide(UntrustedText.agent('no rule covers it')), [])
        def report = new EscalationReport.DecisionNeeded(UntrustedText.agent('Ship it?'), ConsultOptions.ofGnome([
            UntrustedText.agent('yes'),
            UntrustedText.agent('no')
        ]), [consult])

        when:
        def host = hostPark(report)
        def objects = objectsPark(report)

        then: 'the two media wrote the same escalation, field for field'
        escalationNode(host) == escalationNode(objects)

        and: 'each reads the consult back with its author, its outcome and its analysis'
        [host, objects].every {
            def read = lastEscalation(it) as EscalationReport.DecisionNeeded
            def kept = read.consults().first()
            kept.author() == 'claude@built-in'
                    && kept.outcome() instanceof RecordedConsult.CannotDecide
                    && (kept.outcome() as RecordedConsult.CannotDecide).reason().raw() == 'no rule covers it'
                    && read.capReached() == null
        }
    }

    // Scenario: git/git-task-persistence / A spent cap names its decisions by number
    def "NFR-C1, UX2: a request parked on a spent cap names the stage's arbiter decisions by number on both media"() {
        given: 'a human decision, then two arbiter decisions in the stage, the second overruling the first record'
        def human = new Decision('keep the endpoint', 'implement', 'tracker', AT, null, DecisionScope.TASK, null)
        def first = new Decision('use the cache', 'implement', 'claude@built-in', AT, DecisionScope.STAGE)
        def second = new Decision('drop the cache', 'implement', 'claude@built-in', AT.plusSeconds(60), null,
                DecisionScope.STAGE, 1)
        def decisions = [human, first, second]
        def cap = DecisionCapReached.of(2, decisions, 'implement')
        def report = new EscalationReport.DecisionNeeded(UntrustedText.agent('Ship it?'), ConsultOptions.ofGnome([UntrustedText.agent('yes')]), [], cap)

        when:
        def host = hostPark(report, decisions)
        def objects = objectsPark(report, decisions)

        then: 'the two media wrote the same escalation, the cap naming the records by their numbers'
        escalationNode(host) == escalationNode(objects)
        escalationNode(host).get('capReached').get('decided').collect {
            it.asInt()
        } == [2, 3]

        and: 'each reads back the records the decision list holds under those numbers, the superseding link included'
        cap.decided() == [first, second]
        [host, objects].every {
            def read = (lastEscalation(it) as EscalationReport.DecisionNeeded).capReached()
            read == cap && read.decided()[1].supersedes() == 1
        }
    }
}
