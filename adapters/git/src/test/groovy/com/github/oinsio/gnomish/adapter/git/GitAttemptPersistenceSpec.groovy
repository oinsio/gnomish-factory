package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.adapter.git.state.StateJsonDto
import com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper
import com.github.oinsio.gnomish.adapter.git.state.StatePositionDto
import com.github.oinsio.gnomish.adapter.git.state.StateVisitDto
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.ToolCall
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.VisitOpening
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.PassPipelines
import com.github.oinsio.gnomish.domain.engine.fake.RoundStates
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR2, NFR-R1 of add-git-workflow: a round is persisted as one commit of the
 * entire working tree (gnome changes + state.json + trace.jsonl); persist
 * failure is a strict port — it throws, never swallowed.
 */
class GitAttemptPersistenceSpec extends Specification implements BareGitRepoFixture {

    @TempDir
    Path tempDir

    def runner = new GitProcessRunner()
    Path repo

    def setup() {
        repo = initTaskWorkingRepo(tempDir)
    }

    private void gnomeCommit(String fileName) {
        new File(repo.toFile(), fileName).text = 'gnome wrote this'
        runner.run(repo, 'add', fileName)
        runner.run(repo, '-c', 'user.email=gnome@b.c', '-c', 'user.name=gnome', 'commit', '-m', 'gnome work')
    }

    private static TaskState sampleState() {
        StartStates.at('implement')
    }

    private static ToolTrace sampleTrace(String stage, int round) {
        new ToolTrace(new AttemptKey('PROJ-1', stage, round), [
            new ToolCall(0, 'bash', Instant.parse('2026-07-18T09:00:00Z'), Duration.ofMillis(100))
        ])
    }

    // Scenario: git/git-task-persistence / Host round atomicity
    def "FR2: persisting a round produces exactly one new commit on top of the previous HEAD"() {
        given:
        def persistence = HostRoundPersistence.over(runner, repo, 'PROJ-1', ClaimEpochSource.NONE)
        def headBefore = currentHead(repo)

        when:
        persistence.persist('PROJ-1', RoundStates.recorded(sampleTrace('implement', 0).key()), sampleTrace('implement', 0))

        then:
        def log = runner.run(repo, 'log', '--format=%H', "${headBefore}..HEAD")
        log.stdout().forParsing().trim().readLines().size() == 1
    }

    // Scenario: git/git-task-persistence / Host round atomicity
    def "FR2: the commit contains a round-trippable state.json and the trace file at the correct path"() {
        given:
        def persistence = HostRoundPersistence.over(runner, repo, 'PROJ-1', ClaimEpochSource.NONE)
        def trace = sampleTrace('implement', 2)
        def state = RoundStates.recorded(trace.key())

        when:
        persistence.persist('PROJ-1', state, trace)

        then:
        def stateJson = runner.run(repo, 'show', 'HEAD:.gnomish-task/state.json').stdout()
        def rebuilt = StateJsonMapper.fromDto(StateJsonMapper.readDto(stateJson))
        rebuilt == state

        and:
        def traceFile = runner.run(repo, 'show', 'HEAD:.gnomish-task/attempts/implement/2/trace.jsonl')
        traceFile.exitCode() == 0
        traceFile.stdout().forParsing().contains('"tool":"bash"')
    }

    private static AttemptRecord roundOf(String stage, int round, AttemptRecord.Result result) {
        AttemptRecords.identified('PROJ-1', stage, AttemptRecords.TOKEN, round, result, RoundStates.STARTED_AT, [],
        ExecutorUsage.none(), [], Stop.none())
    }

    private static TaskState inVisit(String stage, StageVisit visit) {
        new TaskState(new Position.AtStage(stage), visit, 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0)
    }

    private StateJsonDto stateAt(String ref) {
        StateJsonMapper.readDto(runner.run(repo, 'show', "${ref}:.gnomish-task/state.json").stdout())
    }

    // FR1, FR2 of model-task-run-aggregate (design D2, D3): the pass of an auto stage that is not
    // the last opens the next visit in its own round commit, the round recorded under the closed one
    // Scenario: git/git-task-persistence / An advancing pass opens the next visit in its own commit
    // Scenario: git/git-task-persistence / A passing round keeps the number of the visit it ran in
    def "FR1: an advancing pass in visit 3 commits the next stage in visit 4 with its round in visit 3"() {
        given:
        def persistence = HostRoundPersistence.over(runner, repo, 'PROJ-1', ClaimEpochSource.NONE)
        def pipeline = PassPipelines.auto('plan', 'implement')
        def passed = inVisit('plan', new StageVisit(3, VisitOpening.DECIDED)).recordPassAndAdvance(
                roundOf('plan', 0, AttemptRecord.Result.PASSED), pipeline.findStage('plan'), pipeline,
                ExecutorVersions.none())
        def headBefore = currentHead(repo)

        when:
        persistence.persist('PROJ-1', passed, sampleTrace('plan', 0))

        then: 'one commit'
        runner.run(repo, 'log', '--format=%H', "${headBefore}..HEAD").stdout().forParsing().trim().readLines().size() == 1

        and: 'it records the next stage, visit 4 opened by the advance, and the round under visit 3'
        def written = stateAt('HEAD')
        written.position() == new StatePositionDto.AtStage('atStage', 'implement')
        written.visit() == new StateVisitDto(4, 'advanced', null, null, null)
        written.attempts()*.visit() == [3]
    }

    // FR1 of model-task-run-aggregate: a failed round with attempts left is recorded in the visit
    // the commit before it was in
    // Scenario: git/git-task-persistence / A failed round opens no visit
    def "FR1: a failed round commit records the visit of the commit before it"() {
        given:
        def persistence = HostRoundPersistence.over(runner, repo, 'PROJ-1', ClaimEpochSource.NONE)
        def first = inVisit('implement', new StageVisit(2, VisitOpening.RESUMED)).recordQualityFailure(
                roundOf('implement', 0, AttemptRecord.Result.QUALITY_FAILURE), ExecutorVersions.none())
        persistence.persist('PROJ-1', first, sampleTrace('implement', 0))
        def second = first.recordQualityFailure(
                roundOf('implement', 1, AttemptRecord.Result.QUALITY_FAILURE), ExecutorVersions.none())

        when:
        persistence.persist('PROJ-1', second, sampleTrace('implement', 1))

        then:
        stateAt('HEAD~1').visit() == new StateVisitDto(2, 'resumed', null, null, null)
        stateAt('HEAD').visit() == stateAt('HEAD~1').visit()
        stateAt('HEAD').attempts()*.visit() == [2, 2]
    }

    def "FR2: the commit message is the round subject of the recorded round"() {
        given:
        def persistence = HostRoundPersistence.over(runner, repo, 'PROJ-1', ClaimEpochSource.NONE)

        when:
        persistence.persist('PROJ-1', RoundStates.recorded(sampleTrace('verify', 3).key()), sampleTrace('verify', 3))

        then:
        def message = runner.run(repo, 'log', '-1', '--format=%s').stdout().forParsing().trim()
        message == ServiceCommitMessages.round(RoundStates.roundOf(new AttemptKey('T-1', 'verify', 3)))
    }

    // FR14 of define-executor-contract (design D13): the subject is rendered from the recorded
    // round — a pass that advances the position in the same commit still names its own stage
    // Scenario: git/git-task-persistence / Subject and record agree by construction
    def "FR14: the round subject names the recorded round's stage and number, not the position's stage"() {
        given: 'the implement stage passes its first round and the same state advances to review'
        def persistence = HostRoundPersistence.over(runner, repo, 'PROJ-1', ClaimEpochSource.NONE)
        def record = RoundStates.roundOf(new AttemptKey('PROJ-1', 'implement', 0))
        def pipeline = PassPipelines.auto('implement', 'review')
        def state = StartStates.at('implement')
                .recordPassAndAdvance(record, pipeline.findStage('implement'), pipeline, ExecutorVersions.none())

        when:
        persistence.persist('PROJ-1', state, sampleTrace('implement', 0))

        then: 'the subject equals the record\'s own rendering and spells the record\'s stage and round'
        def subject = runner.run(repo, 'log', '-1', '--format=%s').stdout().forParsing().trim()
        subject == ServiceCommitMessages.round(state.attempts().last())
        subject == "gnomish: round ${record.stage()}#${record.round()}".toString()
        state.position() == new Position.AtStage('review')
    }

    // FR13 of harden-task-branch-contract: the round commit carries the tenure's epoch as a
    //     trailer, so a later reader can tell this instance's rounds from a superseded holder's —
    //     and the subject stays exactly the string ServiceCommitMessages fixed.
    def "FR13: the round commit carries the tenure's claim epoch as a trailer"() {
        given:
        def held = { String id ->
            Optional.of(new ClaimEpoch(4711))
        } as ClaimEpochSource
        def persistence = HostRoundPersistence.over(runner, repo, 'PROJ-1', held)

        when:
        persistence.persist('PROJ-1', RoundStates.recorded(sampleTrace('verify', 3).key()), sampleTrace('verify', 3))

        then:
        def full = runner.run(repo, 'log', '-1', '--format=%B').stdout()
        full.contains('Gnomish-Claim-Epoch: 4711')
        runner.run(repo, 'log', '-1', '--format=%s').stdout().forParsing().trim() == ServiceCommitMessages.round(RoundStates.roundOf(new AttemptKey('T-1', 'verify', 3)))
    }

    // FR13: a writer holding no claim stamps nothing — the pre-contract shape stays legal
    def "FR13: a claimless round commit carries no epoch trailer"() {
        given:
        def persistence = HostRoundPersistence.over(runner, repo, 'PROJ-1', ClaimEpochSource.NONE)

        when:
        persistence.persist('PROJ-1', RoundStates.recorded(sampleTrace('verify', 3).key()), sampleTrace('verify', 3))

        then:
        !runner.run(repo, 'log', '-1', '--format=%B').stdout().forParsing().contains('Gnomish-Claim-Epoch')
    }

    def "FR2: pre-existing uncommitted gnome file changes are included in the same round commit"() {
        given:
        def persistence = HostRoundPersistence.over(runner, repo, 'PROJ-1', ClaimEpochSource.NONE)
        new File(repo.toFile(), 'gnome-change.txt').text = 'written by the gnome'

        when:
        persistence.persist('PROJ-1', RoundStates.recorded(sampleTrace('implement', 0).key()), sampleTrace('implement', 0))

        then:
        def show = runner.run(repo, 'show', '--stat', 'HEAD').stdout()
        show.contains('gnome-change.txt')
        def status = runner.run(repo, 'status', '--porcelain')
        status.stdout().forParsing().trim().isEmpty()
    }

    // Scenario: git/git-task-persistence / A persist failure aborts the task
    def "NFR-R1: a persist failure throws GitPersistFailedException instead of failing silently"() {
        given: 'a valid task-branch worktree whose git index lock is already held, forcing git add/commit to fail'
        def persistence = HostRoundPersistence.over(runner, repo, 'PROJ-1', ClaimEpochSource.NONE)
        new File(repo.toFile(), '.git/index.lock').text = 'held by another process'

        when:
        persistence.persist('PROJ-1', RoundStates.recorded(sampleTrace('implement', 0).key()), sampleTrace('implement', 0))

        then:
        def e = thrown(GitPersistFailedException)
        e.message.contains('PROJ-1')
    }

    // Scenario: git/git-task-persistence / Fine-grained gnome history is preserved
    def "NFR-R1: a pair git could not read fails the persist, naming the command, and lands nothing"() {
        given:
        def unread = new OneStepAnswers(runner, { List a ->
            a[0] == 'show-ref' && !a[1].startsWith('--')
        }, GitCommandResult.of(128, '', 'fatal: boom'))
        def persistence = HostRoundPersistence.over(unread, repo, 'PROJ-1', ClaimEpochSource.NONE)
        def tipBefore = currentHead(repo)

        when:
        persistence.persist('PROJ-1', RoundStates.recorded(sampleTrace('implement', 0).key()), sampleTrace('implement', 0))

        then:
        def e = thrown(GitPersistFailedException)
        e.message.contains('git show-ref refs/heads/gnomish/PROJ-1')
        e.message.contains('fatal: boom')
        currentHead(repo) == tipBefore
    }

    def "FR12: gnome commits during the round are preserved and the round-closing commit builds on them"() {
        given:
        def persistence = HostRoundPersistence.over(runner, repo, 'PROJ-1', ClaimEpochSource.NONE)
        def headBefore = currentHead(repo)
        gnomeCommit('gnome-1.txt')
        gnomeCommit('gnome-2.txt')
        gnomeCommit('gnome-3.txt')

        when:
        persistence.persist('PROJ-1', RoundStates.recorded(sampleTrace('implement', 0).key()), sampleTrace('implement', 0))

        then: 'all three gnome commits plus the round-closing commit reach the branch'
        def log = runner.run(repo, 'log', '--format=%H', "${headBefore}..HEAD")
        log.stdout().forParsing().trim().readLines().size() == 4
    }

    // Scenario: git/git-task-persistence / A host round boundary checks the worktree
    // Scenario: git/git-task-persistence / History rewrite aborts
    def "FR12: a history rewrite since the previous round tip aborts persist"() {
        given: 'the adapter remembers HEAD at construction as the previous tip'
        def persistence = HostRoundPersistence.over(runner, repo, 'PROJ-1', ClaimEpochSource.NONE)

        and: 'the gnome discards that tip entirely: an orphan commit replaces the branch history'
        runner.run(repo, 'checkout', '-q', '--orphan', 'rewritten-history')
        new File(repo.toFile(), 'rewritten.txt').text = 'rewritten history'
        runner.run(repo, 'add', 'rewritten.txt')
        runner.run(repo, '-c', 'user.email=gnome@b.c', '-c', 'user.name=gnome', 'commit', '-m', 'orphan root')
        runner.run(repo, 'branch', '-f', 'gnomish/PROJ-1', 'rewritten-history')
        runner.run(repo, 'checkout', '-q', 'gnomish/PROJ-1')

        when:
        persistence.persist('PROJ-1', RoundStates.recorded(sampleTrace('implement', 0).key()), sampleTrace('implement', 0))

        then:
        thrown(RoundBoundaryViolationException)
    }

    // Scenario: git/git-task-persistence / A host round boundary checks the worktree
    def "FR12: HEAD off the task branch aborts persist"() {
        given:
        def persistence = HostRoundPersistence.over(runner, repo, 'PROJ-1', ClaimEpochSource.NONE)
        runner.run(repo, 'checkout', '-q', '-b', 'not-the-task-branch')

        when:
        persistence.persist('PROJ-1', RoundStates.recorded(sampleTrace('implement', 0).key()), sampleTrace('implement', 0))

        then:
        thrown(RoundBoundaryViolationException)
    }

    // Scenario: git/git-task-persistence / A host round boundary checks the worktree
    def "FR12: a gnome commit touching .gnomish-task/ aborts persist"() {
        given:
        def persistence = HostRoundPersistence.over(runner, repo, 'PROJ-1', ClaimEpochSource.NONE)
        new File(repo.toFile(), '.gnomish-task').mkdirs()
        new File(repo.toFile(), '.gnomish-task/tampered.txt').text = 'gnome should not write here'
        runner.run(repo, 'add', '.gnomish-task/tampered.txt')
        runner.run(repo, '-c', 'user.email=gnome@b.c', '-c', 'user.name=gnome', 'commit', '-m', 'gnome tampers')

        when:
        persistence.persist('PROJ-1', RoundStates.recorded(sampleTrace('implement', 0).key()), sampleTrace('implement', 0))

        then:
        thrown(RoundBoundaryViolationException)
    }

    def "FR11: with no origin remote configured, persist succeeds normally and pushes nothing"() {
        given:
        def persistence = HostRoundPersistence.over(runner, repo, 'PROJ-1', ClaimEpochSource.NONE)

        when:
        persistence.persist('PROJ-1', RoundStates.recorded(sampleTrace('implement', 0).key()), sampleTrace('implement', 0))

        then:
        noExceptionThrown()
        def log = runner.run(repo, 'log', '-1', '--format=%s')
        log.stdout().forParsing().trim() == ServiceCommitMessages.round(RoundStates.roundOf(new AttemptKey('T-1', 'implement', 0)))
        runner.run(repo, 'remote', 'get-url', 'origin').exitCode() != 0
    }

    def "FR11: with origin configured, persist pushes the round commit to the remote's task branch"() {
        given:
        def bareRepo = initBareRepo(tempDir, 'origin.git')
        FixtureGitConfig.addRemote(repo, 'origin', bareRepo.toString())
        def persistence = HostRoundPersistence.over(runner, repo, 'PROJ-1', ClaimEpochSource.NONE)

        when:
        persistence.persist('PROJ-1', RoundStates.recorded(sampleTrace('implement', 0).key()), sampleTrace('implement', 0))

        then:
        def localHead = currentHead(repo)
        def remoteHead = runner.run(bareRepo, 'rev-parse', 'gnomish/PROJ-1').stdout().forParsing().trim()
        remoteHead == localHead
    }

    // Scenario: git/git-task-persistence / Push failure does not stop work
    def "FR11: a push failure does not throw and the local commit still lands"() {
        given: 'origin points at a path that is not a git repository at all, so push fails cleanly'
        def notARepo = tempDir.resolve('not-a-repo')
        notARepo.toFile().mkdirs()
        FixtureGitConfig.addRemote(repo, 'origin', notARepo.toString())
        def persistence = HostRoundPersistence.over(runner, repo, 'PROJ-1', ClaimEpochSource.NONE)
        def headBefore = currentHead(repo)

        when:
        persistence.persist('PROJ-1', RoundStates.recorded(sampleTrace('implement', 0).key()), sampleTrace('implement', 0))

        then:
        noExceptionThrown()
        def log = runner.run(repo, 'log', '--format=%H', "${headBefore}..HEAD")
        log.stdout().forParsing().trim().readLines().size() == 1
    }
}
