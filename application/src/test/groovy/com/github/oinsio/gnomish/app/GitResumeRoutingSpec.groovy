package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.git.TaskWorktreePath
import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.port.console.fake.ScriptedConsoleIO
import com.github.oinsio.gnomish.app.port.git.*
import com.github.oinsio.gnomish.app.port.git.BranchAdoption
import com.github.oinsio.gnomish.app.port.git.HostGitRounds
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.app.serve.TaskEnvironmentDisposal
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunChange
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.RunState
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskRun
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.Verdict
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryAttemptPersistence
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedExecutor
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.status.StatusTransitionsFixture
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir
/**
 * FR5, FR8, FR10, UX2 of add-git-workflow: {@code gnomish run --git --resume}. The branch's own
 * recorded outcome decides what resuming MEANS, and the five answers are deliberately different:
 * no outcome continues from the recorded position, {@code completed} only reports, {@code
 * escalated} resolves the operator's {@code --decision} through {@code EscalationResume} (FR3,
 * FR4, FR9, NFR-R1 of make-run-headless), {@code paused} continues without a prompt (FR5), and
 * {@code aborted} refuses outright rather than building on state a broken durability guarantee
 * left behind.
 *
 * <p>Driven through ports only (design D13(c) of split-into-modules), over a real
 * {@code RunnerOutcomeLoop}/{@code Engine} on the domain's scripted engine-port fakes and a
 * console whose reader fails the spec: no resume path reads standard input (FR6).
 *
 * <p>Added by task 8.7 of split-into-modules.
 */
class GitResumeRoutingSpec extends Specification implements RunChainFakes {

    /** Every round cell the run preparation handed the store's persistence (design D22). */
    List cellsHanded = []

    @TempDir
    Path tempDir

    Path cloneDir
    RegisteredClone registeredClone
    Path worktree

    TaskLifecycleStore lifecycleStore = Mock(TaskLifecycleStore)
    TaskWorktreeGit worktrees = Mock(TaskWorktreeGit)
    TaskBranchGit branches = Stub(TaskBranchGit)
    TaskStoreGit store = Stub(TaskStoreGit)
    WorktreeSalvager salvager = Mock(WorktreeSalvager)

    ScriptedExecutor executor = new ScriptedExecutor([completedRound()])
    TaskRecord record = freshRecord()

    /** Assignable, since setup() stubs the port once: the abort scenario swaps in a breaking one. */
    InMemoryAttemptPersistence persistence = new InMemoryAttemptPersistence()

    /**
     * What each state.json read at the tip answers, in call order — a closure rather than a value,
     * so the impossible-state scenarios can empty one read without re-stubbing a port setup()
     * already stubbed (FR1 of fix-envelope-medium).
     */
    Closure<Optional<TaskState>> stateRead = {
        Optional.of(StartStates.at('build'))
    }

    /** The tip's classified shape, as the delivered cleanup reads it (FR4 of fix-terminal-receipt-convergence). */
    Closure<BranchShape> shapeRead = {
        new BranchShape.Run(new RunState.InProgress())
    }

    TaskEnvironmentDisposal worktreeDisposal = Mock(TaskEnvironmentDisposal)

    /** The run the last applied write landed, read by the features that assert what it carried. */
    TaskRun landed

    /**
     * The answer of the write over the tip as the spec records it — the task run's own, as the
     * lifecycle write gives it (design D17 of model-task-run-aggregate) — keeping an applied run.
     */
    private RunChange written(String taskId, RunCommand command) {
        def answer = RunRepositoryDouble.answer(record.run(stateRead.call().get()), taskId, command)
        if (answer instanceof RunChange.Applied) {
            landed = (answer as RunChange.Applied).run()
        }
        answer
    }

    def setup() {
        cloneDir = tempDir.resolve('my-project')
        registeredClone = RegisteredCloneFixture.unregistered(tempDir.resolve('home'), cloneDir)
        worktree = TaskWorktreePath.resolve(registeredClone, 'PROJ-1')
        Files.createDirectories(worktree)
        branches.locate(_, _) >> new BranchLocation.Local('refs/heads/gnomish/PROJ-1')
        branches.adopt(_, _, _) >> { Path clone, String taskId, BranchLocation location ->
            new BranchAdoption.AlreadyLocal(taskId)
        }
        branches.classifyShape(_, _) >> { shapeRead.call() }
        worktrees.ensureWorktree(_, _) >> worktree
        worktrees.environmentDisposal(registeredClone) >> worktreeDisposal
        worktrees.salvage(_) >> salvager
        worktrees.interruptedVerification(_, _) >> Optional.empty()
        store.taskRepository(_) >> lifecycleStore
        store.attemptPersistence(_, _, _) >> { args ->
            cellsHanded << args[2]; persistence
        }
        store.readRecordedState(_, _) >> { stateRead.call() }
        store.readRecordedTask(_, _) >> {
            Optional.ofNullable(record).map {
                new RecordedTask(it, stateRead.call())
            }
        }
        branches.readDelivered(_, _) >> { deliveredRead.call() }
    }

    /** What the read behind a delivered tip answers. */
    Closure<DeliveredRecord> deliveredRead = {
        new DeliveredRecord.Read(new DeliveredBranchState(freshRecord().context(), StartStates.at('build')))
    }

    ScriptedConsoleIO console = unreadableConsole()

    /** FR6 of make-run-headless: a console a resume may print to but never read from. */
    private static ScriptedConsoleIO unreadableConsole() {
        new ScriptedConsoleIO() {
                    @Override
                    String readLine() {
                        throw new AssertionError('a headless resume read the console')
                    }
                }
    }

    // FR1, FR3 of wire-host-mid-round-push (design D3): the git-mode host resume attaches the
    // TaskGit bundle's mid-round push decoration before assembling the continuation run.
    def "attaches the task-git mid-round push decoration on resume"() {
        given:
        def attached = []
        HostGitRounds marker = Stub(HostGitRounds)
        def runner = new GitResumeRunner(
                assemblyRunningLoop(executor, unreadableConsole(),
                new Verdict.Pass(null, []), attached),
                new TaskGit(store, branches, worktrees, marker, new ClaimEpochBook()), registeredClone, 'taskId')

        when:
        runner.run(new RunOrder(cloneDir, null, completingPipeline(), false),
                'PROJ-1', null)

        then:
        attached.size() == 1
        attached[0][0].is(marker)

        and: 'the run\'s one round cell reaches both the decoration and the persistence (design D22 of migrate-verify-to-executor-contract)'
        cellsHanded.size() == 1
        attached[0][1].rounds().is(cellsHanded[0])
        attached[0][1].pending() == null
    }

    /** Every law binding the resumed chain assembled with, in order (FR12 of add-base-ref-resolution). */
    List lawBindings = []

    /** Resumes PROJ-1 with the given {@code --decision} ({@code null} for none) over a console that is never read. */
    private String resume(String decision = null, boolean discardWork = false, Verdict verdict = new Verdict.Pass(null, [])) {
        console = unreadableConsole()
        def runner = new GitResumeRunner(assemblyRunningLoop(executor, console, verdict, [], lawBindings),
        new TaskGit(store, branches, worktrees, new ClaimEpochBook()), registeredClone, 'taskId')
        def originalOut = System.out
        def captured = new ByteArrayOutputStream()
        System.out = new PrintStream(captured, true, 'UTF-8')
        try {
            runner.run(
                    new RunOrder(cloneDir, null, completingPipeline(), discardWork),
                    'PROJ-1', decision)
        } finally {
            System.out = originalOut
        }
        captured.toString('UTF-8')
    }

    // FR7, FR12, D13 of add-base-ref-resolution: a manual resume binds the law from the LOCAL tip
    // of the ref its branch is pinned to — the clone's own checkout plays no part, so a task
    // pinned to release/1.18 keeps reading release/1.18's law in a clone sitting on main. The pin
    // records the namespace (D7, revised 2026-09-10), so the law is bound to the ref of that full
    // name and a local tag planted over the branch name cannot win git's lookup here either.
    def "binds the resumed law from the task's pinned base ref, not from the clone's checkout"() {
        given:
        record = recordPinnedTo('release/1.18')

        when:
        resume()

        then:
        lawBindings == [
            new LawBinding.AtRef(cloneDir, 'refs/heads/release/1.18')
        ]
    }

    // FR7 of add-base-ref-resolution: a legacy branch carries no baseRef, so the recorded base
    // commit — itself a revision the clone resolves — names the law, the same fallback the
    // tracker-driven resume takes.
    def "falls back to the recorded base commit when the branch carries no pin"() {
        given:
        record = freshRecord()

        when:
        resume()

        then:
        lawBindings == [
            new LawBinding.AtRevision(cloneDir, 'base-sha')
        ]
    }

    // FR8, UX3 of add-base-ref-resolution: a manual run started without --base pinned the literal
    // HEAD ref, so resuming it still binds the clone's checkout — the offline manual contract.
    def "keeps binding the clone's checkout for a task started by a manual run without --base"() {
        given: 'a manual pin: a ref and a rule, and no kind — the manual tier classifies nothing'
        record = recordManuallyPinnedTo('HEAD')

        when:
        resume()

        then:
        lawBindings == [
            LawBinding.atRevision(cloneDir, GitObjects.HEAD)
        ]
    }

    // FR8, FR10: no recorded outcome means the branch was interrupted mid-round. The leftovers are
    // SALVAGED by default — committed as-is so the next round's gnome sees the half-done work and
    // the QC loop judges it — and the engine continues from the recorded position.
    // Scenario: git/git-task-persistence / Salvage feeds the QC loop
    def "salvages the interrupted round's leftovers and continues from the recorded position"() {
        when:
        resume()

        then:
        1 * salvager.salvage('PROJ-1')
        0 * salvager.discard()

        and: 'the engine really continued, and the run reached its terminal boundary'
        executor.requests.size() == 1
        1 * lifecycleStore.apply('PROJ-1', {
            EndCommands.ends(it, RecordedOutcome.Completed, TrackerWrite.OWED)
        })
    }

    // FR8: --discard-work resets to HEAD instead, so the loop replays the round clean. The two are
    // mutually exclusive: doing both would commit the leftovers and then throw them away.
    // Scenario: git/git-task-persistence / Discard replays only the interrupted round
    def "discards the leftovers instead under --discard-work"() {
        when:
        resume(null, true)

        then:
        1 * salvager.discard()
        0 * salvager.salvage(_)
        executor.requests.size() == 1
    }

    // FR8, UX2: a completed task prints the final status summary and stops — no engine round, no
    // branch write. Re-running a delivered task would be paid work for nothing. FR4 of
    // fix-terminal-receipt-convergence (task 3.4): a tip whose cleanup already landed carries no
    // envelope; the classifier names it Delivered, the summary comes from the history reader take
    // uses, and the worktree the bootstrap materialized over that tip is disposed again.
    def "reports a completed branch whose cleanup already landed without running the engine or writing anything"() {
        given:
        record = null
        shapeRead = {
            new BranchShape.Delivered()
        }

        when:
        resume()

        then: 'the summary reached the operator through the run\'s own console owner'
        console.printed.join('').contains('Task: PROJ-1')
        executor.requests.isEmpty()
        0 * lifecycleStore._
        0 * salvager._

        and: 'only the worktree this resume materialized goes again'
        1 * worktreeDisposal.dispose('PROJ-1')
    }

    // FR16 of add-signal-transitions (design D21): the summary of a task found already complete is
    // read against the definition the order carries, whether its cleanup already landed or is owed.
    def "FR16: the summary of a completed branch shows the counts against the order's own law: #tip"() {
        given:
        def state = StatusTransitionsFixture.revising(StatusTransitionsFixture.revised(1))
        record = envelope ? recordWith(new RecordedOutcome.Completed()) : null
        stateRead = { Optional.of(state) }
        shapeRead = { shape }
        deliveredRead = {
            new DeliveredRecord.Read(new DeliveredBranchState(freshRecord().context(), state))
        }

        when:
        resume()

        then:
        console.printed.join('').contains("  task: 1 of ${completingPipeline().transitionLimits().taskLimit()}\n")
        !console.printed.join('').contains('\nLaw ')

        where:
        tip | envelope | shape
        'delivered' | false | new BranchShape.Delivered()
        'cleanup owed' | true | new BranchShape.Run(new RunState.CompletedUncleaned())
    }

    // FR9 of make-run-headless over the Delivered route (task 3.4): a --decision over a task whose
    // cleanup already landed is refused as over any completed outcome, before anything is printed.
    def "refuses a --decision over a completed branch whose cleanup already landed, writing nothing"() {
        given:
        record = null
        shapeRead = {
            new BranchShape.Delivered()
        }

        when:
        resume('patch it')

        then:
        def e = thrown(UsageException)
        e.message.contains('completed')
        console.printed.isEmpty()
        0 * lifecycleStore._
        0 * worktreeDisposal._
    }

    // UX2 of model-task-run-aggregate (design D3 as amended 2026-12-20): a delivered task whose
    // record cannot be read is refused as `gnomish status <task>` refuses a tip of that shape, and
    // nothing is written.
    def "UX2: refuses a delivered branch whose completed record cannot be read, with the diagnosis, writing nothing"() {
        given:
        record = null
        shapeRead = {
            new BranchShape.Delivered()
        }
        def shape = new BranchShape.UnsupportedVersion('task.json', 1, 2)
        deliveredRead = {
            new DeliveredRecord.Unreadable(shape)
        }

        when:
        resume()

        then:
        def refused = thrown(BranchShapeRefusedException)
        new RunExitCodeMapper().getExitCode(refused) == 7
        console.printed.join('') == new BranchShapeReportRenderer().renderText('PROJ-1', shape) + '\n'
        executor.requests.isEmpty()
        0 * lifecycleStore._
        0 * salvager._
        0 * worktreeDisposal._
    }

    // FR4 of fix-terminal-receipt-convergence: a completed tip that still carries its envelope gets
    // the cleanup commit through the one cleanup owner take uses, then loses its worktree — before
    // the summary is printed, so the report states a settled task.
    def "FR4: a completed branch whose cleanup was lost converges before the report"() {
        given:
        record = recordWith(new RecordedOutcome.Completed())
        shapeRead = {
            new BranchShape.Run(new RunState.CompletedUncleaned())
        }

        when:
        resume()

        then:
        1 * lifecycleStore.finishCleanup('PROJ-1')

        then:
        1 * worktreeDisposal.dispose('PROJ-1')

        and:
        console.printed.join('').contains('PROJ-1')
        executor.requests.isEmpty()
        0 * lifecycleStore.apply(_, { it instanceof RunCommand.End })
    }

    // FR5, FR8, UX2; FR3, NFR-R1 of make-run-headless: outcome `escalated` with --decision appends
    // the decision through the one call that also resets outcome and attempts in the same commit,
    // and the engine resumes from the reset state. Nothing is printed before the engine runs.
    def "records a --decision over an escalated task as the operator's, scoped to the stage, in one write"() {
        given:
        def report = new EscalationReport.DecisionNeeded(UntrustedText.agent('which database?'), ConsultOptions.ofGnome([
            UntrustedText.agent('postgres'),
            UntrustedText.agent('sqlite')
        ]))
        record = recordWith(new RecordedOutcome.Escalated(report), report)

        when:
        resume('use postgres')

        then: 'the answer is recorded as the operator\'s, scoped to the stage it answers, with the reset state'
        1 * lifecycleStore.apply('PROJ-1', {
            it instanceof RunCommand.ReturnWithReply && it.answer().decision().body() == 'use postgres' &&
            it.answer().decision().author() == 'operator' && it.answer().decision().stage() == 'build'
        }) >> { String id, RunCommand command -> written(id, command) }
        landed.state().attemptsUsed() == 0

        and: 'the question was not restated — the flag answered it'
        !console.printed.any {
            it.contains('which database?')
        }

        and: 'and the run continued to its terminal boundary'
        executor.requests.size() == 1
        1 * lifecycleStore.apply('PROJ-1', {
            EndCommands.ends(it, RecordedOutcome.Completed, TrackerWrite.OWED)
        })
    }

    // FR4 of make-run-headless: no --decision over an AttemptsExhausted park resumes on the reset
    // alone — nothing is appended, so the decision history stays truthful. FR7 of
    // make-checkpoint-gate-durable: the reset lands as the one resumed commit before the engine runs.
    def "lands the resumed commit, appending no decision, when an escalated task is resumed without --decision"() {
        given:
        def report = new EscalationReport.AttemptsExhausted(3)
        record = recordWith(new RecordedOutcome.Escalated(report), report)
        stateRead = {
            Optional.of(StartStates.inFirstVisit(new Position.AtStage('build'), 2, [], StartStates.at('build').totals(), ExecutorVersions.none()))
        }

        when:
        resume()

        then: 'one commit: the reset state, before any round'
        1 * lifecycleStore.apply('PROJ-1', new RunCommand.ReturnWithoutReply()) >> { String id, RunCommand command ->
            assert executor.requests.isEmpty()
            written(id, command)
        }
        landed.state().attemptsUsed() == 0 && landed.state().position() == new Position.AtStage('build')
        0 * lifecycleStore.apply(_, {
            it instanceof RunCommand.ReturnWithReply
        })
        0 * lifecycleStore.apply(_, { it instanceof RunCommand.Approve })
        executor.requests.size() == 1
    }

    // FR4 of make-run-headless: a DecisionNeeded resumed without --decision is refused — the
    // question and the return path are restated, no round runs, nothing is written.
    def "restates a DecisionNeeded resumed without --decision and writes nothing"() {
        given:
        def report = new EscalationReport.DecisionNeeded(UntrustedText.agent('which database?'), ConsultOptions.ofGnome([
            UntrustedText.agent('postgres')
        ]))
        record = recordWith(new RecordedOutcome.Escalated(report), report)

        when:
        resume()

        then:
        def refused = thrown(DecisionRequiredException)
        refused.stopRecord().contains("--dir=${cloneDir} --resume=PROJ-1")
        console.printed.any {
            it.contains('which database?') && it.contains('--resume=PROJ-1 [--decision="..."]')
        }

        and: 'the return is asked of the write, which lands nothing for a question still asked'
        1 * lifecycleStore.apply('PROJ-1', new RunCommand.ReturnWithoutReply()) >> { String id, RunCommand command ->
            written(id, command)
        }
        landed == null
        executor.requests.isEmpty()
        0 * lifecycleStore._
        0 * salvager._
    }

    // FR5: `escalated` with no recorded report is a state the writer never produces (it always
    // writes both together), so it can only mean a corrupted branch — refused, not guessed at.
    def "refuses an escalated branch whose escalation report is missing"() {
        given:
        record = recordWith(new RecordedOutcome.Escalated(new EscalationReport.AttemptsExhausted(3)), null)

        when:
        resume()

        then:
        def ex = thrown(InternalErrorException)
        ex.message.contains('no lastEscalation recorded')
    }

    // FR7 of make-checkpoint-gate-durable: a legacy `paused` outcome recorded past its stage holds
    // no gate, so the resume consumes it through the resumed commit — state kept as recorded — and
    // continues; nothing is printed, nothing asked, nothing appended (FR5 of make-run-headless).
    def "consumes a legacy pause recorded past its stage with the resumed commit, then continues"() {
        given:
        record = recordWith(new RecordedOutcome.Paused('build'))

        when:
        resume()

        then:
        !console.printed.any {
            it.contains(TerminalOutcomeRender.checkpointLine('build'))
        }
        1 * lifecycleStore.apply('PROJ-1', new RunCommand.ReturnWithoutReply()) >> { String id, RunCommand command ->
            written(id, command)
        }
        landed.state() == StartStates.at('build')
        0 * lifecycleStore.apply(_, { it instanceof RunCommand.Approve })
        0 * lifecycleStore.apply(_, {
            it instanceof RunCommand.ReturnWithReply
        })
        executor.requests.size() == 1
    }

    // FR4, FR11 of make-checkpoint-gate-durable: a tip at a gate takes the checkpoint arm whatever
    // the outcome says — a lost park (no outcome) or a stale earlier escalation is neither salvaged
    // nor continued as an interrupted run nor routed to a decision. The resume IS the approval: one
    // approval commit — the tip's gate, the state past it in the pinned definition — before the
    // engine runs from the approved state (here the pipeline end of a one-stage pipeline: Completed).
    // Scenario: cli/manual-run / Resume of a checkpoint approves it
    // Scenario: cli/manual-run / Resume of a gate whose park was lost
    def "approves a tip at a gate in one commit and continues when its outcome is #label"() {
        given:
        record = recorded == null ? freshRecord() : recordWith(recorded, report)
        stateRead = {
            Optional.of(StartStates.inFirstVisit(new Position.AwaitingApproval('build'), 0, [], StartStates.at('build').totals(), ExecutorVersions.none()))
        }

        when:
        resume()

        then: 'one approval names the gate read off the tip; the task run decides the state past it'
        1 * lifecycleStore.apply('PROJ-1', {
            it instanceof RunCommand.Approve && it.gate() == new Position.AwaitingApproval('build')
        }) >> { String id, RunCommand command ->
            written(id, command)
        }
        landed.state().position() == new Position.PipelineEnd()
        0 * lifecycleStore.apply(_, {
            !(it instanceof RunCommand.Approve)
        })
        0 * salvager._

        and: 'the engine continued past the gate: no re-park, the pipeline end recorded'
        executor.requests.isEmpty()
        1 * lifecycleStore.apply('PROJ-1', {
            EndCommands.ends(it, RecordedOutcome.Completed, TrackerWrite.OWED)
        })
        0 * lifecycleStore.apply(_, {
            EndCommands.ends(it, RecordedOutcome.Paused)
        })

        where:
        label | recorded | report
        'not recorded (park lost)' | null | null
        'paused (park landed)' | new RecordedOutcome.Paused('build') | null
        'a stale escalation' | new RecordedOutcome.Escalated(new EscalationReport.AttemptsExhausted(3)) | new EscalationReport.AttemptsExhausted(3)
    }

    // Rows 21 and 22 of add-signal-transitions: the operator's --decision is recorded by the one approval write
    // Scenario: cli/manual-run / A decision at a gate is read
    def "a --decision at a gate whose outcome is #label is recorded by the one commit that approves it"() {
        given:
        record = recorded == null ? freshRecord() : recordWith(recorded, report)
        stateRead = {
            Optional.of(StartStates.inFirstVisit(new Position.AwaitingApproval('build'), 0, [], StartStates.at('build').totals(), ExecutorVersions.none()))
        }

        when:
        resume('Looks good.')

        then:
        1 * lifecycleStore.apply('PROJ-1', _ as RunCommand.ReturnWithReply) >> { String id, RunCommand command ->
            written(id, command)
        }
        landed.state().position() == new Position.PipelineEnd()
        with(landed.context().decisions().last()) {
            body() == 'Looks good.'
            author() == 'operator'
        }
        executor.requests.isEmpty()

        where:
        label | recorded | report
        'not recorded (park lost)' | null | null
        'paused (park landed)' | new RecordedOutcome.Paused('build') | null
        'a stale escalation' | new RecordedOutcome.Escalated(new EscalationReport.AttemptsExhausted(3)) | new EscalationReport.AttemptsExhausted(3)
    }

    // FR1, FR10 of make-run-headless (design D8): a resumed run that stops again records the park
    // through the same recorder, keeps the worktree, and leaves by its outcome with the return path.
    def "records the park of a resumed run that escalates again and exits by it"() {
        when:
        resume(null, false, new Verdict.Fail([]))

        then:
        def stop = thrown(RunParkedException)
        !stop.checkpoint()
        stop.stopRecord().contains("--dir=${cloneDir} --resume=PROJ-1")

        and:
        1 * lifecycleStore.apply('PROJ-1', {
            EndCommands.ends(it, RecordedOutcome.Escalated, TrackerWrite.NONE)
        })
        0 * lifecycleStore.confirmTerminalWrite(_)
        0 * lifecycleStore.finishCleanup(_)
        1 * worktrees.cleanUp(cloneDir, worktree, _ as TaskOutcome.Escalated)
    }

    // FR9 of make-run-headless: a --decision answers an escalation; over any other recorded outcome
    // it is a usage error naming the conflict, raised after task.json is read and before any branch
    // write or salvage.
    // Scenario: cli/manual-run / Decision without a question is a usage error
    def "refuses a --decision over a task whose recorded outcome is #label, writing nothing"() {
        given:
        record = recorded == null ? freshRecord() : recordWith(recorded)

        when:
        resume('nobody asked')

        then:
        def ex = thrown(UsageException)
        ex.message.contains('--decision')
        ex.message.contains('PROJ-1')
        ex.message.contains(named)

        and:
        executor.requests.isEmpty()
        0 * lifecycleStore._
        0 * salvager._

        where: 'a gate is no row here: it reads a reply whatever its outcome says (rows 21 to 23 of add-signal-transitions)'
        label | recorded | named
        'paused' | new RecordedOutcome.Paused('build') | "already past the manual checkpoint after stage 'build'"
        'completed' | new RecordedOutcome.Completed() | 'completed'
        'aborted' | new RecordedOutcome.Aborted('build', UntrustedText.branchDocument('persistence failed')) | 'aborted'
        'not recorded' | null | 'interrupted run with no recorded outcome'
    }

    // FR8: outcome `aborted` means a prior visit's durability guarantee broke. There is nothing to
    // resume automatically, and the refusal points at the kept worktree so the operator can look.
    def "refuses to resume an aborted branch, pointing at the kept worktree"() {
        given:
        record = recordWith(new RecordedOutcome.Aborted('build', UntrustedText.branchDocument('persistence failed')))

        when:
        resume()

        then:
        def ex = thrown(UsageException)
        ex.message.contains('its last recorded outcome is Aborted')
        ex.message.contains(worktree.toString())

        and: 'nothing was run or written'
        executor.requests.isEmpty()
        0 * lifecycleStore.apply(_, { it instanceof RunCommand.End })
    }

    // FR1, design D2 of fix-envelope-medium: on the manual-run paths an empty read at HEAD is an
    //     invariant violation, not a route — unless the classifier names the tip Delivered (task 3.4
    //     of fix-terminal-receipt-convergence, above); here it names a live shape. Each site
    //     reports the application's own impossible-state exception, naming the task and the
    //     worktree whose HEAD should have carried the file.
    def "FR1: #site reports an impossible state when the tip carries no envelope"() {
        given:
        absent.call(this)

        when:
        resume()

        then:
        def ex = thrown(InternalErrorException)
        ex.message.contains('PROJ-1')
        ex.message.contains('absent at HEAD')
        ex.message.contains(worktree.toString())

        where:
        site | absent
        'the resume bootstrap' | { GitResumeRoutingSpec it ->
            it.record = null
        }
        'the final-state readback' | { GitResumeRoutingSpec it ->
            it.stateRead = {
                Optional.<TaskState> empty()
            }
        }
        'the terminal-boundary read'| { GitResumeRoutingSpec it ->
            // The continuation reads the state again once the engine reaches PipelineEnd, so only
            // that second read is emptied — the first one must answer, or the run never gets there.
            int reads = 0
            it.stateRead = {
                reads++ == 0 ? Optional.of(StartStates.at('build')) : Optional.<TaskState> empty()
            }
        }
    }

    // FR8: a resumed run that ABORTS is still a terminal boundary — the outcome is recorded and the
    // worktree disposed of before the abort is re-thrown, so a broken durability guarantee does not
    // also lose the record of what happened.
    def "records and disposes on an aborted resumed run before rethrowing"() {
        given: 'persistence that breaks on its first write, which is what aborts the engine'
        persistence = new InMemoryAttemptPersistence(failOnCall: 1)

        when:
        resume()

        then:
        1 * lifecycleStore.apply('PROJ-1', {
            EndCommands.ends(it, RecordedOutcome.Aborted, TrackerWrite.OWED)
        })
        1 * worktrees.cleanUp(cloneDir, worktree, _ as TaskOutcome.Aborted)

        and:
        thrown(AbortedException)
    }
}
