package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.adapter.git.state.TaskDecisionDto
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper
import com.github.oinsio.gnomish.app.RegisteredCloneFixture
import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskState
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
 * FR9, FR10 of add-decision-arbiter (design D8, D11): both persistence media — the host worktree
 * ({@link GitTaskRepository}) and the bare objects ({@link GitObjectsTaskRepository}) — write the
 * same decision record for the same append, its scope and the record it supersedes included, and each
 * reads both back. A stage-scoped entry whose stage was removed by hand reads as task on both
 * (task 5.3a).
 */
class DecisionScopeMediaSpec extends Specification implements BareGitRepoFixture {

    private static final String TASK_JSON = '.gnomish-task/task.json'
    private static final Instant AT = Instant.parse('2026-12-07T10:00:00Z')

    @TempDir
    Path tempDir

    private static TaskContext context() {
        new TaskContext('PROJ-1', UntrustedText.tracker('t'), UntrustedText.tracker('b'), [])
    }

    private static TaskState state() {
        StartStates.at('implement')
    }

    /** The host medium's tip task.json after the decision appends, in order. */
    private String hostAppend(Decision... decisions) {
        Path root = Files.createDirectories(tempDir.resolve('host'))
        Path cloneDir = initWorkingRepo(root, 'clone')
        Files.writeString(cloneDir.resolve('a.txt'), 'first')
        commitAll(cloneDir, 'init')
        RegisteredClone registered = RegisteredCloneFixture.registered(root.resolve('home'), cloneDir)
        def repository = new GitTaskRepository(new GitProcessRunner(), registered, ClaimEpochSource.NONE, new VirtualClock())
        repository.createTask(context(), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), state())
        decisions.each {
            repository.apply('PROJ-1', new RunCommand.ArbiterDecided(it, RuleFreeLaw.DEFINITION))
        }
        gitOutput(registered.worktrees().resolve('PROJ-1'), 'show', 'HEAD:' + TASK_JSON)
    }

    /** The bare-object medium's tip task.json after the same appends. */
    private String objectsAppend(Decision... decisions) {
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
        repository.createTask(context(), TaskStart.commit(bareDir, 'refs/heads/base'),
                new BasePin('base', BaseRefKind.BRANCH, BaseRule.EXPLICIT_ARGUMENT), state())
        decisions.each {
            repository.apply('PROJ-1', new RunCommand.ArbiterDecided(it, RuleFreeLaw.DEFINITION))
        }
        gitOutput(bareDir, 'show', 'refs/heads/gnomish/PROJ-1:' + TASK_JSON)
    }

    /** The document's decision entries as the wire records, whose equality is field for field. */
    private static List<TaskDecisionDto> entries(String taskJson) {
        TaskJsonMapper.readDto(UntrustedText.branchDocument(taskJson)).decisions()
    }

    private static List<Decision> readAll(String taskJson) {
        TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(taskJson))).context().decisions()
    }

    private static Decision readBack(String taskJson) {
        readAll(taskJson).first()
    }

    // FR10, D11: the same append writes field-for-field the same record on both media, scope included
    // Scenario: git/git-task-persistence / Both media write identical records
    def "FR10: a decision scoped #scope is recorded identically on both media and reads back as itself"() {
        given:
        def decision = new Decision('keep it', 'implement', 'claude@built-in', AT, scope)

        when:
        def host = hostAppend(decision)
        def objects = objectsAppend(decision)

        then: 'the two media wrote the same decision entry, field for field'
        entries(host) == entries(objects)
        entries(host).first().scope() == (scope == DecisionScope.DEFAULT ? null : scope.wire())

        and: 'each medium reads the decision back with its scope'
        readBack(host) == decision
        readBack(objects) == decision

        where:
        scope << DecisionScope.values()
    }

    // FR10, D8 (second amendment of 2026-12-07), D11: the supersede number is written alike on both media
    // Scenario: git/git-task-persistence / Both media write identical records
    def "FR10: a decision superseding an earlier record is recorded identically on both media and reads back as itself"() {
        given: 'an arbiter decision, then a human reply that supersedes it by its number'
        def first = new Decision('use the cache', 'plan', 'claude@built-in', AT, DecisionScope.STAGE)
        def veto = new Decision('Supersedes: #1\nno cache', 'plan', 'tracker', AT, null, DecisionScope.TASK, 1)

        when:
        def host = hostAppend(first, veto)
        def objects = objectsAppend(first, veto)

        then: 'the two media wrote the same entries, field for field, the number on the second only'
        entries(host) == entries(objects)
        entries(host)*.supersedes() == [null, 1]

        and: 'each medium reads both decisions back as appended'
        readAll(host) == [first, veto]
        readAll(objects) == [first, veto]
    }

    // FR9, D8 (as amended 2026-12-07, task 5.3a): each medium's own document, with a stage-scoped entry's
    // stage removed by hand, reads that entry as task — both media read through the one decision reader
    // Scenario: git/git-task-persistence / A stage scope without a stage reads as task
    def "FR9: a stage-scoped record whose stage was removed by hand reads as task on both media"() {
        given:
        def decision = new Decision('use the cache', 'plan', 'claude@built-in', AT, DecisionScope.STAGE)
        def edited = { String taskJson ->
            assert taskJson.contains('"stage":"plan",')
            taskJson.replace('"stage":"plan",', '')
        }

        when:
        def host = readBack(edited(hostAppend(decision)))
        def objects = readBack(edited(objectsAppend(decision)))

        then:
        [host, objects].every {
            it == new Decision('use the cache', null, 'claude@built-in', AT, DecisionScope.TASK)
        }
    }
}
