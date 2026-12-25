package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.TaskRepository
import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.GitTaskRepositoryException
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent
import com.github.oinsio.gnomish.baseref.BaseDecision
import com.github.oinsio.gnomish.baseref.BaseResolution
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.baseref.UnderdeterminedCause
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.gitobjects.ObjectId
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * FR6, FR7 of add-git-workflow: the fresh-run task-creation step. Two facts belong to it and
 * nothing else — an absent {@code --base} resolves to the clone's current {@code HEAD} through
 * {@link com.github.oinsio.gnomish.baseref.BaseRefResolver} (FR4, FR10 of
 * add-base-ref-resolution) rather than a hand-rolled default, and a creation failure on a FRESH
 * run is an operator mistake, so it is remapped to a {@link UsageException} (exit code 2)
 * carrying what to do about it rather than propagating as a git-layer fault.
 *
 * <p>{@link GitFreshTaskSupport#createTask} itself never resolves anything: it threads the
 * caller's already-peeled law commit and its pin through to {@link TaskRepository#createTask}
 * (FR15, FR7 of add-base-ref-resolution) rather than re-deriving either — resolution itself is
 * {@link GitFreshTaskSupport#resolveManualBase}'s job, tested separately below.
 *
 * <p>Added by task 8.7 of split-into-modules (design D13(c)); widened by task 6.3 of
 * add-base-ref-resolution.
 */
class GitFreshTaskSupportSpec extends Specification {

    private static final TaskContext CONTEXT = new TaskContext('PROJ-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), List.<Decision> of())

    /** The caller's single peel — what the branch starts from (FR15). */
    private static final ObjectId LAW_COMMIT = ObjectId.of('0123456789abcdef0123456789abcdef01234567')

    // FR15, FR7: the start commit and the pin are handed to the port exactly as given — the commit
    // the caller peeled, and the ref/rule that named it.
    def "passes the peeled commit and its pin through to the repository unchanged"() {
        given:
        def taskRepository = Mock(TaskRepository)
        def pin = new BasePin('release/1.2', null, BaseRule.EXPLICIT_ARGUMENT)

        when:
        GitFreshTaskSupport.createTask(taskRepository, 'PROJ-1', CONTEXT, LAW_COMMIT, pin, StartStates.at('build'))

        then:
        1 * taskRepository.createTask(CONTEXT, LAW_COMMIT, pin, _)
    }

    // FR7: only the git-layer failure is remapped. Any other fault propagates unchanged, so a real
    // bug is not disguised as an operator mistake with a misleading exit code.
    def "remaps a creation failure into a usage error naming the task and the way out"() {
        given:
        def taskRepository = Stub(TaskRepository) {
            createTask(_, _, _, _) >> {
                throw new GitTaskRepositoryException('PROJ-1', TaskLifecycleEvent.STARTED, 'branch exists', UntrustedText.factory('gnomish/PROJ-1'))
            }
        }
        when:
        GitFreshTaskSupport.createTask(
                taskRepository, 'PROJ-1', CONTEXT, LAW_COMMIT, BasePin.UNPINNED, StartStates.at('build'))

        then:
        def ex = thrown(UsageException)
        ex.message.startsWith('could not start git-mode task "PROJ-1"')
        ex.message.contains('branch exists')
        ex.message.contains('--resume')
    }

    // FR12 of fix-torn-pair-read: the port's one failure type also carries a git step that was
    // refused, where another task id or another base helps nobody. Each piece of advice names the
    // reason it answers, so none of them is untrue for the failure it follows.
    def "ties each piece of advice to the reason it answers"() {
        given:
        def taskRepository = Stub(TaskRepository) {
            createTask(_, _, _, _) >> {
                throw new GitTaskRepositoryException('PROJ-1', TaskLifecycleEvent.STARTED, 'creating branch',
                UntrustedText.subprocess('the git branch exited 128: fatal: no space left'))
            }
        }

        when:
        GitFreshTaskSupport.createTask(
                taskRepository, 'PROJ-1', CONTEXT, LAW_COMMIT, BasePin.UNPINNED, StartStates.at('build'))

        then:
        def ex = thrown(UsageException)
        ex.message == 'could not start git-mode task "PROJ-1": failed to record task started for taskId "PROJ-1"' +
                ' (creating branch): the git branch exited 128: fatal: no space left. This is a fresh run, not --resume.' +
                ' If the branch already exists, pick a different --task-id or resume the existing task.' +
                ' If the base commit is not in this clone, fix --base.' +
                ' For any other reason another --task-id or --base does not help: repair what the reason names.'
    }

    // FR5, design D5 of type-untrusted-text: a `getMessage()` fold is a mint site. The lower
    // exception's message may quote what git said, and this one is built from it and printed to
    // the operator, so the quote re-enters a carrier at the fold instead of travelling as the
    // raw String the lower exception happens to hold.
    def "re-mints the folded detail, so a forged record in it cannot survive the fold"() {
        given: 'a git-layer failure whose detail forges a second record and drives the terminal'
        def hostile = "boom\n[2J2026-01-01 00:00:00 ERROR forged record\r"
        def taskRepository = Stub(TaskRepository) {
            createTask(_, _, _, _) >> {
                throw new GitTaskRepositoryException(
                'PROJ-1', TaskLifecycleEvent.STARTED, 'git commit', UntrustedText.subprocess(hostile))
            }
        }

        when:
        GitFreshTaskSupport.createTask(
                taskRepository, 'PROJ-1', CONTEXT, LAW_COMMIT, BasePin.UNPINNED, StartStates.at('build'))

        then: 'the usage error still names the failure'
        def ex = thrown(UsageException)
        ex.message.contains('git commit')

        and: 'and nothing in it can open a second record or drive a terminal'
        !ex.message.contains('\n')
        !ex.message.contains('\r')
        !ex.message.contains('')
    }

    // FR7: only the git-layer failure is remapped. Any other fault propagates unchanged.
    def "lets a non-git failure propagate unchanged"() {
        given:
        def boom = new IllegalStateException('boom')
        def taskRepository = Stub(TaskRepository) {
            createTask(_, _, _, _) >> { throw boom }
        }
        when:
        GitFreshTaskSupport.createTask(
                taskRepository, 'PROJ-1', CONTEXT, LAW_COMMIT, BasePin.UNPINNED, StartStates.at('build'))

        then:
        def thrownEx = thrown(IllegalStateException)
        thrownEx.is(boom)
    }

    // FR6: an explicit --base wins outright.
    def "resolveManualBase resolves an explicit --base as EXPLICIT_ARGUMENT"() {
        expect:
        def decision = GitFreshTaskSupport.resolveManualBase('release/1.2')
        decision.ref() == 'release/1.2'
        decision.rule() == BaseRule.EXPLICIT_ARGUMENT
    }

    // FR6, FR10: an absent --base resolves to the literal "HEAD" via BaseRefResolver, tagged
    // LOCAL_HEAD — the port requires a non-blank baseRef, and MANUAL mode with an absent designator
    // and no configured default falls through to the clone's local HEAD, same as the old
    // hand-rolled default.
    def "resolveManualBase resolves an absent --base to the literal HEAD tagged LOCAL_HEAD"() {
        expect:
        def decision = GitFreshTaskSupport.resolveManualBase(null)
        decision.ref() == 'HEAD'
        decision.rule() == BaseRule.LOCAL_HEAD
    }

    // FR4, FR10: requireResolved is the one place a BaseResolution is unwrapped, so both of its
    // branches are tested here directly — a hand-built Resolved and a hand-built Underdetermined —
    // rather than relying on resolveManualBase's own call path, which can never produce
    // Underdetermined at this call site (MANUAL mode with an absent designator and no configured
    // default always resolves).
    def "requireResolved returns the resolved decision unchanged"() {
        given:
        def decision = new BaseDecision('release/1.2', BaseRule.EXPLICIT_ARGUMENT, 'explicit --base argument')
        def resolution = new BaseResolution.Resolved(decision)

        expect:
        GitFreshTaskSupport.requireResolved(resolution, {
            new IllegalStateException('should not be called')
        }).is(decision)
    }

    // FR4, FR10: an Underdetermined outcome is routed to the caller-supplied exception factory,
    // which names the reason resolution gave up on.
    def "requireResolved throws the exception built from an underdetermined outcome"() {
        given:
        def resolution = new BaseResolution.Underdetermined(
                UnderdeterminedCause.NO_DEFAULT_BRANCH, [], 'no base was named and the repository default branch is unknown')

        when:
        GitFreshTaskSupport.requireResolved(resolution, { underdetermined ->
            new IllegalStateException(underdetermined.reason())
        })

        then:
        def ex = thrown(IllegalStateException)
        ex.message == 'no base was named and the repository default branch is unknown'
    }

    // FR4, FR10: unreachableOnManualPath is the exact exception factory resolveManualBase hands to
    // requireResolved — structurally unreachable from resolveManualBase's own call path (MANUAL
    // mode with an absent designator and no configured default never underdetermines), so it is
    // exercised directly here with a hand-built Underdetermined rather than left as untestable dead
    // code.
    def "unreachableOnManualPath names the underdetermined reason in its message"() {
        given:
        def resolution = new BaseResolution.Underdetermined(
                UnderdeterminedCause.DESIGNATOR_CONFLICT,
                [
                    UntrustedText.tracker('a'),
                    UntrustedText.tracker('b')
                ],
                'the task names more than one base')

        expect:
        def ex = GitFreshTaskSupport.unreachableOnManualPath(resolution)
        ex instanceof IllegalStateException
        ex.message.contains('the task names more than one base')
    }
}
