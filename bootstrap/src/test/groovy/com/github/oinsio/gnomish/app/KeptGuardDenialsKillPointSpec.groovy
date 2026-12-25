package com.github.oinsio.gnomish.app

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.adapter.git.RegisteredBranchFixture
import com.github.oinsio.gnomish.adapter.git.RoundSubject
import com.github.oinsio.gnomish.adapter.git.ServiceCommitMessages
import com.github.oinsio.gnomish.adapter.git.SnapshotTipCheck
import com.github.oinsio.gnomish.adapter.git.TaskStart
import com.github.oinsio.gnomish.app.ContainerResumePreparation
import com.github.oinsio.gnomish.app.ContainerRunSupport
import com.github.oinsio.gnomish.app.ContainerTipReader
import com.github.oinsio.gnomish.app.KeptGuardDenialsStep
import com.github.oinsio.gnomish.app.RunKills
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.serve.SandboxLifecyclePass
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.gitobjects.CommitIdentity
import com.github.oinsio.gnomish.gitobjects.CommitMetadata
import com.github.oinsio.gnomish.gitobjects.FixtureCommits
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.gitobjects.ObjectId
import com.github.oinsio.gnomish.gitobjects.TreeEdit
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import com.github.oinsio.gnomish.sandbox.environment.ScriptedSandboxDocker
import com.github.oinsio.gnomish.sandbox.environment.StampFixture
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * NFR-R4 of fix-egress-denial-channel (design D16, the step and kill-window table;
 * {@code crash-consistency.md}, item 10): the settlement of a kept box whose guard holds a denial
 * no record reports, killed after each of its durable steps — 1. stop the box, 2. read its guard,
 * 3. the salvage commit, 4. the denials commit — over a tip at its register and over a tip a
 * mid-round harvest moved above it. The kill is a {@link RunKills.SimulatedKill} thrown by the
 * scripted docker CLI at the command that follows the step, so everything durable before it stays
 * as a {@code SIGKILL} there would leave it. Each row asserts the frozen shape, runs the resume's
 * preparation of a round killed mid-way ({@link ContainerResumePreparation#prepare}) in a fresh
 * per-run support, as another process would, asserts the list at the register and the box's
 * removal after the commit, and asserts a second pass changes nothing. Two rows more: the one
 * window an interrupted verification leaves (the box released, the verification's closing commit
 * not written), and a register naming a pending-round snapshot with no pending commit above it.
 */
class KeptGuardDenialsKillPointSpec extends Specification implements BareGitRepoFixture, RegisteredBranchFixture {

    static final String KEY = 't-1'
    static final String TASK = 'T-1'
    static final String BRANCH = 'refs/heads/gnomish/T-1'
    static final String KEPT_BOX = 'gnomish-box-t-1-old1'
    static final String KEPT_GUARD = 'gnomish-guard-t-1-old1'

    /** The guard start of the scripted probe record, which {@link #DENY_RECORD} continues. */
    static final String GUARD_START = 'f' * 32

    /** The addon's {@code deny} record that follows the probe's: same guard start, sequence number 2. */
    static final String DENY_RECORD = '{"gnomish":"egress","v":1,"start":"' + GUARD_START +
    '","seq":2,"type":"deny","kind":"connect","host":"paste.example.com","port":443}\n'

    static final String DENIED = 'egress denied: paste.example.com:443'

    @TempDir
    Path tempDir

    def docker = new ScriptedSandboxDocker()
    def sandbox = new SandboxProperties('gnomish/img', null, null, null, [], false, null, null, null, null, null, null)
    Path cloneDir
    Path origin
    GitObjects gitObjects

    /** The docker command the next pass dies at, or null for a pass no kill interrupts. */
    Closure<Boolean> killAt = null

    /** The task branch's tip when the kept box's container was removed, or null while it was not. */
    String tipAtRemoval

    /** The kept box's stops and guard reads the daemon answered: the steps a kill came after. */
    int stops
    int guardReads

    def setup() {
        cloneDir = initWorkingRepo(tempDir, 'clone')
        Files.writeString(cloneDir.resolve('a.txt'), 'seed\n')
        commitAll(cloneDir)
        origin = initBareRepo(tempDir, 'origin.git')
        addRemote(cloneDir, 'origin', origin.toString())
        gitObjects = GitObjects.open(cloneDir.resolve('.git'), Files.createDirectories(tempDir.resolve('index')))
        def answer = docker.onRun
        docker.onRun = { List<String> args ->
            if (killAt != null && killAt(args)) {
                killAt = null
                throw new RunKills.SimulatedKill(args.join(' '))
            }
            if (args == ['rm', '-f', KEPT_BOX]) {
                tipAtRemoval = rev(BRANCH)
            }
            if (args[0] == 'stop' && args.contains(KEPT_BOX)) {
                stops++
            }
            if (GUARD_READ(args)) {
                guardReads++
            }
            answer.call(args)
        }
    }

    /** A per-run support over the clone and the scripted daemon: what each process builds afresh. */
    private ContainerRunSupport support() {
        def runner = new GitProcessRunner()
        def environments = docker.environments(
                KEY, cloneDir, sandbox, tempDir.resolve('guard'), StampFixture.manual('test-project'),
                ContainerTipReader.recordedDenials(runner, cloneDir, TASK))
        new ContainerRunSupport(runner, cloneDir, TASK, environments, SandboxLifecyclePass.NONE, ClaimEpochSource.NONE)
    }

    private void createTask() {
        support().taskRepository().createTask(
                new TaskContext(TASK, UntrustedText.tracker('title'), UntrustedText.tracker('body'), List.<Decision> of()),
                TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('build'))
    }

    /** The resume of a round killed mid-way, as a process that holds nothing of the first builds it. */
    private Object resume() {
        ContainerResumePreparation.prepare(support(), false, new Position.AtStage('build'), TASK)
    }

    /** A gnome commit on {@code parent}, adding {@code path}, written to {@code ref} (and nothing else of the task's). */
    private String gnomeCommit(String ref, Optional<ObjectId> expected, String parent, String path) {
        def identity = new CommitIdentity('gnome', 'gnome@localhost')
        def at = Instant.parse('2026-01-01T00:00:00Z')
        gitObjects.commit(FixtureCommits.request(ref, expected, ObjectId.of(parent),
                [
                    new TreeEdit.PutFile(path, (path + '\n').getBytes('UTF-8'))
                ],
                new CommitMetadata(identity, at, identity, at, 'gnome: ' + path)))
        rev(ref)
    }

    /**
     * The posture the kill found: the round killed mid-way with its kept box holding a denial no
     * record reports, and work of its own past the tip; over a tip above its register a mid-round
     * harvest had moved the branch alone first.
     */
    private Map posture(boolean aboveRegister, boolean boxWork = true) {
        createTask()
        def registered = registeredId(cloneDir, TASK)
        String harvested = null
        if (aboveRegister) {
            harvested = gnomeCommit(BRANCH, Optional.of(ObjectId.of(rev(BRANCH))), rev(BRANCH), 'harvested.txt')
            assert registeredId(cloneDir, TASK) == registered
        }
        if (boxWork) {
            def boxHead = gnomeCommit('refs/gnomish-fixture/box-head', Optional.empty(), rev(BRANCH), 'box.txt')
            docker.harvestedHead = { String branch -> boxHead }
        }
        docker.objects.plant(KEY, KEPT_BOX, KEPT_GUARD, 'gnomish-vol-t-1-old1', 'gnomish-net-t-1-old1')
        docker.guardRecords = ScriptedSandboxDocker.PROBE_RECORD + DENY_RECORD
        [registered: registered, harvested: harvested, tip: rev(BRANCH)]
    }

    private String rev(String name) {
        gitOutput(cloneDir, 'rev-parse', name).trim()
    }

    private String subjectAt(String commit) {
        gitOutput(cloneDir, 'log', '-1', '--format=%s', commit).trim()
    }

    private boolean isAncestor(String commit, String of) {
        new GitProcessRunner().run(cloneDir, 'merge-base', '--is-ancestor', commit, of).exitCode() == 0
    }

    private boolean keptBoxPresent() {
        docker.objects.of(KEY).containsAll([KEPT_BOX, KEPT_GUARD])
    }

    private List interruptedRoundDenials() {
        support().readRecordedTask().record().interruptedRoundDenials()
    }

    /** Everything a pass could change: both refs, the record's list, the daemon's objects. */
    private Map footprint() {
        [tip: rev(BRANCH), register: registeredId(cloneDir, TASK), list: interruptedRoundDenials(),
            objects: docker.objects.of(KEY) as Set]
    }

    /** The first pass, dying at the command {@code at}. */
    private void killedAt(Closure<Boolean> at) {
        killAt = at
        try {
            resume()
            assert false: 'the pass was meant to die'
        } catch (RunKills.SimulatedKill ignored) {
            // the process died here
        }
        assert killAt == null: 'the kill fired'
    }

    static final Closure<Boolean> GUARD_READ = { List<String> args ->
        args[0] == 'logs'
    }
    static final Closure<Boolean> HELPER_CREATED = { List<String> args ->
        args[0] == 'run'
    }
    static final Closure<Boolean> HELPER_REMOVED = { List<String> args ->
        args[0] == 'rm' && args.any {
            it.contains('t-1')
        } && !args.contains(KEPT_BOX) && !args.contains(KEPT_GUARD)
    }
    static final Closure<Boolean> BOX_REMOVED = { List<String> args ->
        args == ['rm', '-f', KEPT_BOX]
    }

    // NFR-R4, FR16 (design D16): kills before the denials commit — after the stop, after the read,
    //     after the salvage commit — leave the box kept, guard included, and the next resume
    //     records the denial once, on the branch before the box goes, in both postures.
    // Scenario: sandbox/sandbox-egress / An interrupted round's denial reaches the task record
    // Scenario: sandbox/sandbox-egress / A kill between the read and the commit loses nothing
    def "killed after step #step (#window), #postureName: the box stays kept and the next resume records the denial once"() {
        given:
        def before = posture(aboveRegister, boxWork)

        when: 'the first resume dies after the step'
        killedAt(killPoint)
        def frozen = rev(BRANCH)

        then: 'the kill came after the step: the box stopped, its guard read from step 2 on'
        stops == 1
        guardReads == (step == 1 ? 0 : 1)

        and: 'the shape the table names: the box kept, guard included, nothing recorded'
        keptBoxPresent()
        tipAtRemoval == null
        interruptedRoundDenials().isEmpty()
        if (salvaged) {
            assert subjectAt(rev(BRANCH)) == ServiceCommitMessages.salvage()
            assert registeredId(cloneDir, TASK) == rev(BRANCH)
            assert rev(BRANCH + '^') == before.tip
        } else {
            assert rev(BRANCH) == before.tip
            assert registeredId(cloneDir, TASK) == before.registered
        }

        when: 'another process resumes the task'
        def pending = resume()

        then: 'the denials commit is the tip and the register'
        pending == null
        def tip = rev(BRANCH)
        subjectAt(tip) == ServiceCommitMessages.subject(TaskLifecycleEvent.INTERRUPTED_DENIALS)
        registeredId(cloneDir, TASK) == tip
        !aboveRegister || isAncestor(before.harvested, tip)
        if (boxWork) {
            assert subjectAt(tip + '^') == ServiceCommitMessages.salvage()
            assert !salvaged || rev(tip + '^') == frozen
            assert gitOutput(cloneDir, 'show', tip + ':box.txt').trim() == 'box.txt'
        } else {
            assertCarriedOverGnomeTip(tip, before)
        }

        and: 'the list holds the denial once, with its identity'
        interruptedRoundDenials()*.finding()*.message() == [DENIED]
        interruptedRoundDenials()*.identity() == [
            new DenialIdentity(GUARD_START, '2')
        ]

        and: 'the box went after the commit landed, and the commit reached origin'
        tipAtRemoval == tip
        !keptBoxPresent()
        gitOutput(origin, 'rev-parse', BRANCH).trim() == tip

        when: 'a second pass'
        def settled = footprint()
        def reads = docker.runs.count { GUARD_READ(it) }
        resume()

        then: 'changes nothing and reads no guard'
        footprint() == settled
        docker.runs.count { GUARD_READ(it) } == reads

        where:
        step | window | killPoint | salvaged | aboveRegister | boxWork
        1 | 'stop, before the read' | GUARD_READ | false | false | true
        1 | 'stop, before the read' | GUARD_READ | false | true | true
        1 | 'stop, before the read' | GUARD_READ | false | true | false
        2 | 'read, before salvage' | HELPER_CREATED | false | false | true
        2 | 'read, before salvage' | HELPER_CREATED | false | true | true
        2 | 'read, before salvage' | HELPER_CREATED | false | true | false
        3 | 'salvage commit' | HELPER_REMOVED | true | false | true
        3 | 'salvage commit' | HELPER_REMOVED | true | true | true
        3 | 'salvage, nothing to write' | HELPER_REMOVED | false | true | false

        postureName = postureOf(aboveRegister, boxWork)
    }

    // NFR-R4, FR16 (design D16, step 4): the denials commit landed and the process died before the
    //     box went. The next resume's merge by identity keeps nothing, so no denial is recorded
    //     again, no commit is written, and the box goes, guard included.
    // Scenario: sandbox/sandbox-egress / A guard already recorded adds nothing
    def "killed after step 4 (the denials commit), #postureName: the next resume adds nothing and removes the box"() {
        given:
        def before = posture(aboveRegister, boxWork)

        when: 'the first resume dies at the box\'s removal'
        killedAt(BOX_REMOVED)

        then: 'the shape the table names: the denials recorded at the register, the box still kept'
        def recorded = rev(BRANCH)
        subjectAt(recorded) == ServiceCommitMessages.subject(TaskLifecycleEvent.INTERRUPTED_DENIALS)
        registeredId(cloneDir, TASK) == recorded
        isAncestor(before.tip, recorded)
        boxWork || assertCarriedOverGnomeTip(recorded, before)
        tipAtRemoval == null
        interruptedRoundDenials()*.finding()*.message() == [DENIED]
        keptBoxPresent()

        when: 'another process resumes the task'
        def pending = null
        def lines = LogCaptureSupport.capture(KeptGuardDenialsStep, Level.WARN) {
            pending = resume()
        }

        then: 'the merge by identity kept nothing: no line, no denial recorded again, no commit, and the box goes'
        pending == null
        lines.isEmpty()
        rev(BRANCH) == recorded
        registeredId(cloneDir, TASK) == recorded
        interruptedRoundDenials()*.identity() == [
            new DenialIdentity(GUARD_START, '2')
        ]
        !keptBoxPresent()
        docker.objects.of(KEY).isEmpty()

        when: 'a second pass'
        def settled = footprint()
        resume()

        then:
        footprint() == settled

        where:
        aboveRegister | boxWork
        false | true
        true | true
        true | false

        postureName = postureOf(aboveRegister, boxWork)
    }

    // NFR-R4, FR16 (design D16, "The resumed verification"): over an interrupted verification
    //     steps 3 and 4 do not run and the box goes right after the read; a kill between the
    //     release and the verification's closing commit leaves the coded line of the first pass as
    //     the only trace, and the next resume re-verifies with an empty list.
    def "killed after the release over an interrupted verification: the first pass's line is the only trace, the next resume hands over nothing"() {
        given: 'the round snapshotted, its verification killed, its box kept with a denial no record reports'
        createTask()
        def snapshot = registeredCommit(RoundSubject.snapshot('build', 0, RoundToken.of(rev(BRANCH))))
        docker.objects.plant(KEY, KEPT_BOX, KEPT_GUARD, 'gnomish-vol-t-1-old1', 'gnomish-net-t-1-old1')
        docker.guardRecords = ScriptedSandboxDocker.PROBE_RECORD + DENY_RECORD

        when: 'the first resume releases the box and dies before the verification closes'
        def first = null
        def lines = LogCaptureSupport.capture(KeptGuardDenialsStep, Level.WARN) {
            first = resume()
        }

        then: 'the line was written, the denial handed over, the box gone, nothing landed on the snapshot'
        lines.size() == 1
        (lines[0].formattedMessage as String).startsWith(OperatorEvent.KEPT_GUARD_DENIALS_UNRECORDED.head())
        (lines[0].formattedMessage as String).contains(DENIED)
        first.denials()*.finding()*.message() == [DENIED]
        rev(BRANCH) == snapshot
        registeredId(cloneDir, TASK) == snapshot
        docker.objects.of(KEY).isEmpty()

        when: 'another process resumes the task'
        def next = null
        def again = LogCaptureSupport.capture(KeptGuardDenialsStep, Level.WARN) {
            next = resume()
        }

        then: 'it re-verifies the same snapshot with an empty list and writes nothing'
        next.attemptCommit() == snapshot
        next.denials().isEmpty()
        again.isEmpty()
        rev(BRANCH) == snapshot
        interruptedRoundDenials().isEmpty()

        when: 'a second pass'
        def settled = footprint()
        resume()

        then:
        footprint() == settled
    }

    // NFR-R4, FR16 (design D16): a register naming a pending-round snapshot with no pending commit
    //     above it (window K1) is no interrupted verification: the kept guard's denial takes a
    //     denials commit on it, the round's start is re-driven from the unchanged state.json, and
    //     the recogniser's K1 line is not repeated by the next pickup, whose register names the
    //     denials commit.
    def "a register naming a pending-round snapshot: the denials commit lands on it, state.json unchanged, and the K1 line is not repeated"() {
        given:
        createTask()
        def snapshot = registeredCommit(RoundSubject.pendingSnapshot('build', 0, RoundToken.of(rev(BRANCH))))
        docker.objects.plant(KEY, KEPT_BOX, KEPT_GUARD, 'gnomish-vol-t-1-old1', 'gnomish-net-t-1-old1')
        docker.guardRecords = ScriptedSandboxDocker.PROBE_RECORD + DENY_RECORD

        when:
        def first = null
        def k1Before = LogCaptureSupport.capture(SnapshotTipCheck, Level.INFO) {
            first = resume()
        }

        then: 'the K1 line, the denials commit on the snapshot, state.json as the snapshot wrote it'
        first == null
        k1Before.count { (it.formattedMessage as String).contains('(K1)') } >= 1
        def tip = rev(BRANCH)
        subjectAt(tip) == ServiceCommitMessages.subject(TaskLifecycleEvent.INTERRUPTED_DENIALS)
        rev(tip + '^') == snapshot
        registeredId(cloneDir, TASK) == tip
        gitOutput(cloneDir, 'show', tip + ':.gnomish-task/state.json') ==
                gitOutput(cloneDir, 'show', snapshot + ':.gnomish-task/state.json')
        interruptedRoundDenials()*.finding()*.message() == [DENIED]
        docker.objects.of(KEY).isEmpty()

        when: 'the next pickup, a second pass'
        def settled = footprint()
        def k1After = LogCaptureSupport.capture(SnapshotTipCheck, Level.INFO) {
            resume()
        }

        then:
        footprint() == settled
        k1After.every { !(it.formattedMessage as String).contains('(K1)') }
    }

    private static String postureOf(boolean aboveRegister, boolean boxWork) {
        !aboveRegister ? 'tip at its register'
                : boxWork ? 'tip above its register, carried by the salvage'
                : 'tip above its register, carried by the denials commit'
    }

    /**
     * The denials commit itself carried the register over a gnome tip above it (design D16: on the
     * reading's tip, like the receipt): its only parent is the gnome tip, it changed
     * {@code task.json} alone, and the register went from the commit it named before the pickup
     * straight to it, beside the branch.
     */
    private boolean assertCarriedOverGnomeTip(String denials, Map before) {
        assert before.harvested != before.registered
        assert gitOutput(cloneDir, 'rev-list', '--parents', '-n', '1', denials).trim().split(' ') as List ==
        [denials, before.harvested]
        assert gitOutput(cloneDir, 'diff', '--name-only', before.harvested, denials).trim() == '.gnomish-task/task.json'
        assert gitOutput(cloneDir, 'show', denials + ':harvested.txt').trim() == 'harvested.txt'
        assert registeredId(cloneDir, TASK) == denials
        assert rev(BRANCH) == denials
        true
    }

    /** A factory commit on the task branch with {@code subject} over the tip's tree, registered. */
    private String registeredCommit(String subject) {
        def commit = gitOutput(cloneDir, 'commit-tree', rev(BRANCH) + '^{tree}', '-p', rev(BRANCH), '-m', subject).trim()
        gitOutput(cloneDir, 'update-ref', BRANCH, commit)
        registerTip(cloneDir, TASK)
        commit
    }
}
