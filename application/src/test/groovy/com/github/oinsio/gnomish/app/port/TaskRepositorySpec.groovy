package com.github.oinsio.gnomish.app.port

import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.RunChange
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.gitobjects.ObjectId
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.lang.reflect.Modifier
import spock.lang.Specification

/**
 * Interface-shape spec for {@link TaskRepository}: a minimal in-memory fake proves {@code
 * createTask} is callable end to end with real domain value objects and records what the port's
 * javadoc says it records, and the shape of the port is pinned (M9 of model-task-run-aggregate):
 * it declares {@code createTask} and inherits {@code apply} from {@link LifecycleEvents}, which
 * declares that one method alone. The lifecycle events themselves are specified on the real media
 * by the git adapter's {@code LifecycleWriteParitySpec} and in memory by {@code
 * InMemoryLifecycleEventsSpec}.
 *
 * <p>Implements FR1 of add-git-workflow; FR3 of harden-task-branch-contract; FR14 of
 * model-task-run-aggregate.
 */
class TaskRepositorySpec extends Specification {

    /** The caller's single peel — the port takes a commit, never a name (FR15). */
    private static final ObjectId START_POINT = ObjectId.of('0123456789abcdef0123456789abcdef01234567')

    /** The metadata that travels beside it. */
    private static final BasePin PIN = new BasePin('release/1.18', BaseRefKind.BRANCH, BaseRule.EXPLICIT_ARGUMENT)

    /** A minimal in-memory {@link TaskRepository}: it records the creation, and applies no event. */
    static class FakeTaskRepository implements TaskRepository {
        final Map<String, ObjectId> startPoints = [:]
        final Map<String, BasePin> pins = [:]
        final Map<String, TaskState> initialStates = [:]

        @Override
        void createTask(TaskContext context, ObjectId lawCommit, BasePin pin, TaskState initialState) {
            startPoints[context.taskId()] = lawCommit
            pins[context.taskId()] = pin
            initialStates[context.taskId()] = initialState
        }

        @Override
        RunChange apply(String taskId, RunCommand command) {
            throw new UnsupportedOperationException('apply')
        }
    }

    def "createTask records the task context and its base reference"() {
        given: 'a repository and a fresh task context'
        def repository = new FakeTaskRepository()
        def context = new TaskContext('TASK-1', UntrustedText.tracker('Fix the widget'), UntrustedText.tracker('Body text'), [])

        when: 'the task is created from a base ref'
        repository.createTask(context, START_POINT, PIN, StartStates.at('build'))

        then: 'the base ref is durably associated with the task'
        repository.startPoints['TASK-1'] == START_POINT
        repository.pins['TASK-1'] == PIN
    }

    // FR3 of harden-task-branch-contract: the initial state is part of the SAME durable write as
    // the context — an implementation may not record the context alone and synthesize state later,
    // because a first-round crash would then leave a branch no resume can read.
    def "createTask records the initial state alongside the task context (FR3)"() {
        given: 'a repository and a fresh task context'
        def repository = new FakeTaskRepository()
        def context = new TaskContext('TASK-1', UntrustedText.tracker('Fix the widget'), UntrustedText.tracker('Body text'), [])
        def initialState = StartStates.at('build')

        when: 'the task is created'
        repository.createTask(context, START_POINT, PIN, initialState)

        then: 'the starting position is recorded with it'
        repository.initialStates['TASK-1'] == initialState
    }

    // M9, FR14 of model-task-run-aggregate: no method takes a state the caller computed but createTask
    def "the port declares createTask and inherits apply, the one method of LifecycleEvents"() {
        expect: 'TaskRepository declares createTask alone, beside what it extends'
        declared(TaskRepository) == ['createTask']
        TaskRepository.interfaces as List == [LifecycleEvents]

        and: 'LifecycleEvents declares apply alone'
        declared(LifecycleEvents) == ['apply']
        LifecycleEvents.getMethod('apply', String, RunCommand).returnType == RunChange
    }

    private static List<String> declared(Class<?> type) {
        type.declaredMethods.findAll {
            !it.synthetic && !Modifier.isStatic(it.modifiers)
        }*.name.sort()
    }
}
