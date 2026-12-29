package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.git.TaskStart
import com.github.oinsio.gnomish.app.git.TaskIdSanitizer
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.testfixtures.logging.AllowsUnexpectedLogEvents
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files

/**
 * FR3, FR4, FR9, FR10, NFR-R1 of make-run-headless (design D2, D7, D8): {@code gnomish run
 * --resume}'s {@code escalated} arm on the host, over a real clone and a bare origin — the
 * operator's {@code --decision} resolved through {@code EscalationResume} and landed with the
 * attempts reset in ONE commit; an {@code AttemptsExhausted} resumed without a decision rerun and
 * re-parked identically with the park recorded once; a {@code DecisionNeeded} resumed without a
 * decision refused with nothing written; a decision over a non-escalated outcome refused as a usage
 * error with nothing written. Standard input is empty throughout: a headless resume reads nothing
 * (FR6).
 */
class GitResumeDecisionSpec extends GitResumeSpecBase {

    // FR5, FR8, UX2; FR3, NFR-R1 of make-run-headless: outcome escalated with --decision appends
    // the decision and resets the attempts in ONE commit — the first commit after the park — pushed
    // to the bare origin, then continues to completion. No prompt is printed, nothing is read.
    // Scenario: cli/manual-run / Resume of an escalated task
    // Scenario: pipeline/stage-engine / Decision and reset are inseparable
    def "run() with outcome escalated and --decision lands the decision and the reset in one commit, then continues to completion"() {
        given: 'a task branch on a real origin, escalated after one persisted round'
        def bare = initBareRepo(tempDir, 'origin.git')
        addRemote(cloneDir, 'origin', bare.toString())
        gitOutput(cloneDir, 'push', 'origin', 'HEAD:refs/heads/main')
        def taskId = 'PROJ-11'
        def branch = TaskIdSanitizer.branchName(taskId)
        repository().createTask(context(taskId), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('build'))
        def afterRound = new TaskState(new Position.AtStage('build'), StageVisit.first(), 2, [], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0)
        persistOneRound(taskId, afterRound)
        def report = new EscalationReport.DecisionNeeded(UntrustedText.agent('continue?'), ConsultOptions.ofGnome([
            UntrustedText.agent('yes'),
            UntrustedText.agent('no')
        ]))
        repository().apply(taskId, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(afterRound, FinalContextFixture.ANY, report)), TrackerWrite.OWED))
        def parkTip = gitOutput(cloneDir, 'rev-parse', branch).trim()
        def out = new ByteArrayOutputStream()

        when: 'stdin is empty; the decision is the flag'
        newResumeRunner(new ByteArrayInputStream(new byte[0]), new PrintStream(out, true, 'UTF-8'))
                .run(new RunOrder(cloneDir, null, pipeline(), false), taskId, 'go ahead')

        then: 'no prompt and no restated question reached the console'
        def printed = out.toString('UTF-8')
        !printed.contains('Decision (empty to resume without one)')
        !printed.contains('continue?')

        and: 'the task reached completion and the worktree is gone'
        gitExitCode(cloneDir, 'rev-parse', '--verify', branch) == 0
        !Files.exists(expectedWorktree(taskId))

        and: 'NFR-R1: the commit right after the park carries BOTH the decision and the attempts reset, on the bare origin'
        def decisionCommit = gitOutput(bare, 'rev-list', '--ancestry-path', '--reverse', "${parkTip}..refs/heads/${branch}")
                .readLines().first().trim()
        def taskJson = gitOutput(bare, 'show', "${decisionCommit}:.gnomish-task/task.json")
        taskJson.contains('go ahead')
        taskJson.contains('"outcome":null')
        def stateJson = gitOutput(bare, 'show', "${decisionCommit}:.gnomish-task/state.json")
        stateJson.contains('"attemptsUsed":0')
        gitOutput(bare, 'show', "${parkTip}:.gnomish-task/state.json").contains('"attemptsUsed":2')
    }

    // FR3, FR10 of make-run-headless (design D8, "Idempotence"; task 2.6): an AttemptsExhausted
    // park resumed without --decision resets the attempts in memory only, reruns the round and
    // exhausts the same limit again. The re-park's task.json is byte for byte the one on the tip,
    // so recordOutcome makes no second lifecycle commit and the resume ends on RunParkedException
    // (exit 10) — not on git's "nothing to commit" surfaced as a GitTaskRepositoryException.
    // FR7 of make-checkpoint-gate-durable: the reset lands as the one resumed commit before the round
    def "run() over an AttemptsExhausted park and no --decision lands the resumed commit, reruns and re-parks identically"() {
        given: 'a task on a real origin, parked with its attempts exhausted, as a run park records it'
        def bare = initBareRepo(tempDir, 'origin.git')
        addRemote(cloneDir, 'origin', bare.toString())
        gitOutput(cloneDir, 'push', 'origin', 'HEAD:refs/heads/main')
        def taskId = 'PROJ-16'
        def branch = TaskIdSanitizer.branchName(taskId)
        def pipeline = ParkPipelines.escalating()
        repository().createTask(context(taskId), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('build'))
        def spent = new TaskState(new Position.AtStage('build'), StageVisit.first(), 1, [], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0)
        persistOneRound(taskId, spent)
        repository().apply(taskId, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(spent, FinalContextFixture.ANY, new EscalationReport.AttemptsExhausted(1))), TrackerWrite.NONE))
        def parkedTaskJson = gitOutput(cloneDir, 'show', "${branch}:.gnomish-task/task.json")

        when:
        newResumeRunner(new ByteArrayInputStream(new byte[0]), new PrintStream(new ByteArrayOutputStream(), true, 'UTF-8'))
                .run(new RunOrder(cloneDir, null, pipeline, false), taskId, null)

        then: 'the rerun parks on the same spent limit'
        def stop = thrown(RunParkedException)
        (stop.outcome() as TaskOutcome.Escalated).report() == new EscalationReport.AttemptsExhausted(1)

        and: 'the tip carries the identical document again, on both replicas'
        gitOutput(cloneDir, 'show', "${branch}:.gnomish-task/task.json") == parkedTaskJson
        gitOutput(bare, 'rev-parse', "refs/heads/${branch}") == gitOutput(cloneDir, 'rev-parse', branch)

        and: 'one resumed commit consumed the first park before the rerun round; the rerun parked anew'
        def subjects = gitOutput(cloneDir, 'log', '--reverse', '--format=%s', branch).readLines()
        def first = subjects.indexOf('gnomish: task escalated')
        subjects[first + 1] == 'gnomish: task resumed'
        subjects.count('gnomish: task resumed') == 1
        // the rerun round's first commit: its snapshot (design D22 of migrate-verify-to-executor-contract), or its round commit
        subjects[first + 2] ==~ /gnomish: (snapshot|round) build#.*/
        subjects.last() == 'gnomish: task escalated'
        subjects.count('gnomish: task escalated') == 2
    }

    // FR4 of make-run-headless: a DecisionNeeded resumed without --decision is refused — the
    // question is restated with the return path, nothing is written, no round runs.
    def "run() with outcome escalated over a DecisionNeeded and no --decision restates the question and writes nothing"() {
        given:
        def taskId = 'PROJ-14'
        def branch = TaskIdSanitizer.branchName(taskId)
        repository().createTask(context(taskId), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('build'))
        def afterRound = StartStates.at('build')
        persistOneRound(taskId, afterRound)
        def report = new EscalationReport.DecisionNeeded(UntrustedText.agent('continue?'), ConsultOptions.ofGnome([UntrustedText.agent('yes')]))
        repository().apply(taskId, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(afterRound, FinalContextFixture.ANY, report)), TrackerWrite.OWED))
        def tipBefore = gitOutput(cloneDir, 'rev-parse', branch).trim()
        def out = new ByteArrayOutputStream()

        when:
        newResumeRunner(new ByteArrayInputStream(new byte[0]), new PrintStream(out, true, 'UTF-8'))
                .run(new RunOrder(cloneDir, null, pipeline(), false), taskId, null)

        then:
        thrown(DecisionRequiredException)
        def printed = out.toString('UTF-8')
        printed.contains('continue?')
        printed.contains("--resume=${taskId}")

        and: 'the branch tip is untouched and the worktree is kept'
        gitOutput(cloneDir, 'rev-parse', branch).trim() == tipBefore
        Files.isDirectory(expectedWorktree(taskId))
    }

    // Row 23 of add-signal-transitions: a gate reads a --decision, and one whose signal line gives no
    // signal is a usage error naming the line, before any branch write. The one warning is
    // CheckpointApprovalReplySpec's subject.
    @AllowsUnexpectedLogEvents(reason = 'the warning naming the refused line is pinned by CheckpointApprovalReplySpec')
    def "run() with a --decision whose signal is mistyped over a task paused at a gate is a usage error that writes nothing"() {
        given:
        def taskId = 'PROJ-15'
        def branch = TaskIdSanitizer.branchName(taskId)
        repository().createTask(context(taskId), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('build'))
        def gateState = new TaskState(new Position.AwaitingApproval('build'), StageVisit.first(), 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0)
        persistOneRound(taskId, gateState)
        repository().apply(taskId, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Paused(gateState, FinalContextFixture.ANY, 'build')), TrackerWrite.OWED))
        def tipBefore = gitOutput(cloneDir, 'rev-parse', branch).trim()

        when:
        newResumeRunner(new ByteArrayInputStream(new byte[0]), System.out)
                .run(new RunOrder(cloneDir, null, pipeline(), false), taskId, 'Signal: go-back')

        then:
        def e = thrown(UsageException)
        e.message.contains('--decision')
        e.message.contains(taskId)
        e.message.contains("'Signal: go-back'")

        and:
        gitOutput(cloneDir, 'rev-parse', branch).trim() == tipBefore
        Files.isDirectory(expectedWorktree(taskId))
    }
}
