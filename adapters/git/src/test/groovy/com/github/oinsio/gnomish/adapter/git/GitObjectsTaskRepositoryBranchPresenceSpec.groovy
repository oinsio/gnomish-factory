package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.git.GitTaskRepositoryException
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.gitobjects.GitObjectsException
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR12 of fix-torn-pair-read (design D11): how {@link GitObjectsTaskRepository#createTask} asks
 * whether the task branch already exists. A tag called by the branch's full name is no branch, and a
 * ref store that cannot be read is neither a free name nor a taken one.
 */
class GitObjectsTaskRepositoryBranchPresenceSpec extends Specification implements RefStoreDamageFixture {

    static final String TASK = 'T-1'
    static final String HEAD = TaskBranchRefs.head(TASK)

    @TempDir
    Path tempDir

    Path clone

    def setup() {
        clone = initTaskWorkingRepo(tempDir, 'OTHER')
    }

    private void createTask(start = TaskStart.commit(clone, 'HEAD')) {
        def objects = GitObjects.open(clone.resolve('.git'), Files.createDirectories(tempDir.resolve('index')))
        new GitObjectsTaskRepository(objects, new GitProcessRunner(), clone, new VirtualClock(), ClaimEpochSource.NONE)
                .createTask(
                new TaskContext(TASK, UntrustedText.tracker('title'), UntrustedText.tracker('body'), []),
                start, new BasePin('main', BaseRefKind.BRANCH, BaseRule.EXPLICIT_ARGUMENT), StartStates.at('build'))
    }

    // Scenario: git/git-task-persistence / A tag of the same name does not stand in for a missing ref
    def "FR12: a tag called by the branch's full name does not make the task branch already exist"() {
        given:
        gitOutput(clone, 'tag', HEAD, plumbCommit(clone, currentHead(clone), 'tagged'))

        when:
        createTask()

        then: 'the branch is created on the start commit, not on the tag'
        def created = gitOutput(clone, 'show-ref', '--verify', '--hash', HEAD)
        gitOutput(clone, 'rev-parse', created + '^') == currentHead(clone)
    }

    // Scenario: git/git-task-persistence / A ref store that cannot be opened hides no ref
    def "FR12: a store that cannot be opened refuses the creation with git's reason, not as a taken or a moved branch"() {
        given:
        def start = TaskStart.commit(clone, 'HEAD')
        cutRefTablesInHalf(clone)

        when:
        createTask(start)

        then: 'the type is not the one a fresh run reports as a wrong --task-id or --base'
        def refused = thrown(RuntimeException)
        !(refused instanceof GitTaskRepositoryException)
        refused instanceof GitObjectsException
        refused.message.startsWith("could not read ${HEAD}: git show-ref exited 1: error: ")
    }
}
