package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.agent.RoundClose
import com.github.oinsio.gnomish.app.port.git.ClosedRound
import com.github.oinsio.gnomish.app.port.git.CurrentRound
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.workspace.DirectoryWorkspace
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.domain.branch.EnvelopePaths
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.fake.RoundStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR19 of migrate-verify-to-executor-contract (design D22): the host snapshot's medium on the real
 * medium — its boundary verdict before any commit, a commit step that fails landing nothing, the
 * decoration's round source over the run's cell, the empty round, and the step's two kill windows.
 */
class HostSnapshotMediumSpec extends Specification implements HostSnapshotRound {

    @TempDir
    Path tempDir

    def setup() {
        setupHostRound()
    }

    // FR19 (design D22): a snapshot that could not be committed fails the round's mechanics — the
    // engine's infrastructure failure — and lands nothing
    def "FR19: a snapshot whose #step fails throws a persist failure naming it, and moves nothing"() {
        given:
        def registered = registeredId(cloneDir, TASK)

        when:
        runRound(completed(), new OneStepAnswers(runner, matches, GitCommandResult.of(1, '', 'fatal: refused\n'))) {
            gnomeWorks()
        }

        then:
        def failure = thrown(GitPersistFailedException)
        failure.message.contains(step)
        registeredId(cloneDir, TASK) == registered
        cell.snapshot().isEmpty()

        where:
        step << [
            'restore of the factory-owned paths',
            'git add -A',
            'git show-ref refs/heads/gnomish/',
            'git commit-tree'
        ]
        matches << [
            { List a ->
                a[0] == 'restore'
            },
            { List a ->
                a[0] == 'add'
            },
            { List a ->
                a[0] == 'show-ref' && !a[1].startsWith('--')
            },
            { List a ->
                a[0] == 'commit-tree'
            }
        ]
    }

    // FR13 of harden-logging-observability; FR19 (design D22): a HEAD read that established no tip is
    // cannot-verify — the snapshot is declined, never judged on a blank base
    def "FR19: a HEAD that names no ref declines the snapshot"() {
        given:
        def registered = registeredId(cloneDir, TASK)
        def garbled = new OneStepAnswers(runner, { List a ->
            a == [
                'symbolic-ref',
                '--quiet',
                'HEAD'
            ]
        }, GitCommandResult.of(0, 'not-a-ref\n', ''))

        when:
        runRound(completed(), garbled) { gnomeWorks() }

        then:
        registeredId(cloneDir, TASK) == registered
        cell.snapshot().isEmpty()
    }

    // FR19 (design D22): the medium's verdict is the boundary's own — the committed half first, a
    // read that established nothing cannot-verify — never a clean answer by default
    def "FR19: the worktree medium judges #shape"() {
        given:
        setup.call(this)
        def order = new SnapshotOrder(new AttemptKey(TASK, 'implement', ROUND), cell.opened(), 'unused', cell.registeredChain())

        expect:
        new WorktreeSnapshot(git.call(this), worktree(), TASK, ClaimEpochSource.NONE).judge(order).getClass().simpleName == verdict

        where:
        shape | setup | git || verdict
        'a forged service subject as violated' | { s ->
            Files.writeString(s.worktree().resolve('A.java'), 'x'); s.commitAll(s.worktree(), 'gnomish: round x#0')
        } | { s ->
            s.runner
        } || 'Violated'
        'an unreadable HEAD as cannot-verify' | { s -> } | { s ->
            new OneStepAnswers(s.runner, { List a ->
                a == [
                    'symbolic-ref',
                    '--quiet',
                    'HEAD'
                ]
            }, GitCommandResult.of(128, '', 'fatal: bad\n'))
        } || 'CannotVerify'
        'a HEAD naming no ref as cannot-verify' | { s -> } | { s ->
            new OneStepAnswers(s.runner, { List a ->
                a == [
                    'symbolic-ref',
                    '--quiet',
                    'HEAD'
                ]
            }, GitCommandResult.of(0, 'garbled\n', ''))
        } || 'CannotVerify'
        'an envelope edit as violated' | { s ->
            Files.writeString(s.worktree().resolve('.gnomish-task/task.json'), '{}')
        } | { s ->
            s.runner
        } || 'Violated'
    }

    // Scenario: pipeline/stage-transitions / Another file under the state directory is still a violation on a host
    // FR5 of add-signal-transitions (design D22): the round's own answer file is the one path under the
    //     state directory a host round may change, in either half of the boundary, at the snapshot and at
    //     the round close alike
    def "FR5: #change left #how is #verdict at the snapshot and at the round close"() {
        given:
        def registered = registeredId(cloneDir, TASK)
        def own = EnvelopePaths.answerFile(new AttemptKey(TASK, 'implement', ROUND), cell.opened()).relative()
        def path = worktree().resolve(changed.call(own))
        Files.createDirectories(path.parent)
        Files.writeString(path, '{}')
        if (how == 'committed by the gnome') {
            gitOutput(worktree(), 'add', '-A')
            gitOutput(worktree(), 'commit', '-q', '-m', 'gnome round')
        }
        def order = new SnapshotOrder(new AttemptKey(TASK, 'implement', ROUND), cell.opened(), 'unused', cell.registeredChain())

        when: 'the snapshot judges the worktree'
        def judged = new WorktreeSnapshot(runner, worktree(), TASK, ClaimEpochSource.NONE).judge(order)

        then:
        judged.getClass().simpleName == verdict
        verdict == 'Clean' || (judged as RangeVerdict.Violated).reason().contains(changed.call(own))

        when: 'and the round close judges it, with no snapshot below'
        def refusal = null
        try {
            persistRound()
        } catch (RoundBoundaryViolationException violation) {
            refusal = violation.message
        }

        then: 'the round commit lands with the file, or the violation names the path and nothing moves'
        verdict == 'Clean' ? refusal == null : refusal.contains(changed.call(own))
        verdict == 'Clean' ? fileAt(tip(), own) == '{}' : registeredId(cloneDir, TASK) == registered

        where:
        [change, changed, verdict, how] << [
            [
                [
                    'the round\'s own answer file',
                    { String answer ->
                        answer
                    },
                    'Clean'
                ],
                [
                    'an answer file of another token',
                    { String answer ->
                        '.gnomish-task/decisions/implement-a1-' + 'b' * 40 + '.json'
                    },
                    'Violated'
                ],
                [
                    'an answer file of another attempt',
                    { String answer ->
                        answer.replace('-a1-', '-a0-')
                    },
                    'Violated'
                ],
                [
                    'a file under a directory named as the answer file',
                    { String answer ->
                        answer + '/inner.json'
                    },
                    'Violated'
                ],
                [
                    'the task record',
                    { String answer ->
                        '.gnomish-task/task.json'
                    },
                    'Violated'
                ]
            ],
            [
                'uncommitted',
                'committed by the gnome'
            ]
        ].combinations().collect { row, how -> row + [how] }
    }

    // Scenario: pipeline/stage-transitions / An ignore rule does not hide the answer file
    // FR5, NFR-R1 of add-signal-transitions (design D22 as amended): whoever wrote the rule
    def "FR5, NFR-R1: an ignore rule of #whose over the state directory does not keep the answer file out of the snapshot and the round commit"() {
        given:
        AdversarialGitConfig.assertInEffect(runner)
        rule.call(this)

        when:
        runRound(completed()) {
            Files.createDirectories(ownAnswerFile().parent)
            Files.writeString(ownAnswerFile(), '{"signal":"needs-revision"}')
        }

        then: 'the snapshot carries it and the ignored build output stays out'
        def answer = worktree().relativize(ownAnswerFile()).toString()
        cell.snapshot().get().registered() == tip()
        fileAt(tip(), answer) == '{"signal":"needs-revision"}'
        gitOutput(cloneDir, 'ls-tree', '-r', '--name-only', tip()).readLines().every {
            !it.startsWith('build/')
        }

        when: 'the round closes above it'
        persistRound()

        then: 'with its trace, which the same rule covers'
        changedIn(tip()).any {
            it.endsWith('trace.jsonl')
        }
        gitOutput(worktree(), 'status', '--porcelain', '--ignored', '--', '.gnomish-task') == ''

        where:
        whose | rule
        'the project' | { s ->
            s.ignoredBuildOutput()
            s.commit(s.worktree(), '.gitignore', '.gnomish-task/\nbuild/\n')
        }
        'the round\'s own edits' | { s ->
            s.ignoredBuildOutput()
            Files.writeString(s.worktree().resolve('.gitignore'), '.gnomish-task/\nbuild/\n')
        }
        'the round\'s own edits, on files' | { s ->
            Files.writeString(s.worktree().resolve('.gitignore'), '*.json\n*.jsonl\n')
        }
        'the operator' | { s ->
            AdversarialGitConfig.operatorIgnores(s.worktree(), '.gnomish-task/')
        }
    }

    void ignoredBuildOutput() {
        Files.createDirectories(worktree().resolve('build'))
        Files.writeString(worktree().resolve('build/out.bin'), 'output')
    }

    def "FR5: a round close whose '#command' git refuses fails the write naming it, and moves nothing"() {
        given:
        def registered = registeredId(cloneDir, TASK)
        def argv = command.split(' ').drop(1).toList()
        def git = new OneStepAnswers(runner, { List a ->
            a == argv
        }, GitCommandResult.of(1, '', 'fatal: refused\n'))
        def key = new AttemptKey(TASK, 'implement', ROUND)

        when:
        new GitAttemptPersistence(git, worktree(), TASK, ClaimEpochSource.NONE, cell, new VirtualClock())
                .persist(TASK, RoundStates.recorded(key), new ToolTrace(key, []))

        then:
        def failure = thrown(GitPersistFailedException)
        failure.message.contains(command)
        failure.message.contains('fatal: refused')
        registeredId(cloneDir, TASK) == registered

        where:
        command << [
            'git add -A',
            'git add -f -- .gnomish-task'
        ]
    }

    // Scenario: pipeline/stage-transitions / An ignored stray file under the state directory is still a violation
    def "FR5: an ignored stray file, #stray, is a violation at the snapshot and at the round close"() {
        given:
        def registered = registeredId(cloneDir, TASK)
        Files.writeString(worktree().resolve('.gitignore'), '.gnomish-task/\n')
        def path = worktree().resolve(stray)
        Files.createDirectories(path.parent)
        Files.writeString(path, 'planted')
        def order = new SnapshotOrder(new AttemptKey(TASK, 'implement', ROUND), cell.opened(), 'unused', cell.registeredChain())

        when:
        def judged = new WorktreeSnapshot(runner, worktree(), TASK, ClaimEpochSource.NONE).judge(order)

        then: 'by its own path, not by the directory git would fold it into'
        (judged as RangeVerdict.Violated).reason().contains(stray)

        when:
        persistRound()

        then:
        def violation = thrown(RoundBoundaryViolationException)
        violation.message.contains(stray)
        registeredId(cloneDir, TASK) == registered

        where:
        stray << [
            '.gnomish-task/notes.txt',
            '.gnomish-task/deep/er/notes.txt',
            '.gnomish-task/decisions/planted.json'
        ]
    }

    // FR1 of wire-host-mid-round-push; FR19 (design D22): the round source the decoration builds opens
    // its rounds in the cell it was handed, the one the persistence reads
    def "FR19: the host-git decoration's round source opens its rounds in the run's cell"() {
        given:
        def host = Stub(com.github.oinsio.gnomish.app.port.agent.RoundEnvironmentSource)

        expect:
        new GitHostRounds(runner, new VirtualClock(), ClaimEpochSource.NONE).decorate(host, cell).identity().is(cell)
    }

    // FR19 (design D22): an empty round is still snapshotted, as the box's --allow-empty is
    def "FR19: a completed round that changed nothing still gets its snapshot commit"() {
        given:
        def registered = registeredId(cloneDir, TASK)

        when:
        runRound(completed()) {}

        then:
        def snapshot = tip()
        snapshot != registered
        registeredId(cloneDir, TASK) == snapshot
        gitOutput(cloneDir, 'rev-parse', snapshot + '^{tree}') == gitOutput(cloneDir, 'rev-parse', registered + '^{tree}')
    }

    // Kill window of design D22: a kill after the snapshot's ref transaction and before the round's
    // persist leaves the snapshot registered — the interrupted verification the one recogniser reads
    def "FR19: a kill after the host snapshot leaves it registered, read by the one recogniser as an interrupted verification"() {
        given:
        def token = cell.opened()

        when: 'the round snapshots, and the factory dies before the persist'
        runRound(completed()) { gnomeWorks() }
        def snapshot = tip()

        then:
        def pending = new SnapshotTipCheck(runner, cloneDir).inspect(TASK)
        pending.isPresent()
        pending.get().attemptCommit() == snapshot
        pending.get().stage() == 'implement'
        pending.get().round() == ROUND
        pending.get().token() == token
    }

    // Kill window of design D22: a kill before the snapshot's ref transaction leaves the register on
    // the previous closing commit — "during the agent", the ordinary resume's
    def "FR19: a snapshot whose ref transaction never landed leaves the round to the ordinary resume"() {
        given:
        def registered = registeredId(cloneDir, TASK)
        gnomeWorks()

        when: 'the medium is judged and nothing is committed: the state a kill before the transaction leaves'
        def verdict = new WorktreeSnapshot(runner, worktree(), TASK, ClaimEpochSource.NONE).judge(
                new SnapshotOrder(new AttemptKey(TASK, 'implement', ROUND), cell.opened(), 'unused', cell.registeredChain()))

        then:
        verdict instanceof RangeVerdict.Clean
        registeredId(cloneDir, TASK) == registered
        new SnapshotTipCheck(runner, cloneDir).inspect(TASK).isEmpty()
    }
}
