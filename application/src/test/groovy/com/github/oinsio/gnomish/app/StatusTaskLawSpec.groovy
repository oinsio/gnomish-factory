package com.github.oinsio.gnomish.app

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.TaskStart
import com.github.oinsio.gnomish.adapter.pipeline.TrackerValidatorStub
import com.github.oinsio.gnomish.app.port.console.fake.ScriptedConsoleIO
import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.pipeline.PipelineSource
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.status.StatusTransitionsFixture
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import org.springframework.boot.DefaultApplicationArguments
import spock.lang.Specification
import spock.lang.TempDir

/**
 * The law {@code gnomish status <task>} reads its limits from (design D21 of add-signal-transitions),
 * over a bare origin, a clone and the real git and pipeline adapters. The law is the clone's own tip
 * of the branch the task is pinned to: three commits differ on purpose, since the task was created
 * from an older one, the clone's branch moved on, and origin's branch moved further with nobody
 * fetching it. A law that cannot be read leaves every recorded fact in the report.
 *
 * <p>Implements FR16, UX4 of add-signal-transitions (task 4.5).
 */
class StatusTaskLawSpec extends Specification implements BareGitRepoFixture {

    private static final String TASK = 'LAW-1'

    private static final int CREATED_UNDER = 3
    private static final int LOCAL_TIP = 6
    private static final int ORIGIN_TIP = 8

    @TempDir
    Path tempDir

    Path cloneDir
    RegisteredClone registeredClone

    def setup() {
        cloneDir = initWorkingRepo(tempDir, 'clone')
        writeLaw(cloneDir, CREATED_UNDER)
        commitAll(cloneDir, 'the law the task is created under')
        def origin = addOrigin(cloneDir, tempDir)
        registeredClone = RegisteredCloneFixture.registered(tempDir.resolve('home'), cloneDir)
        moveOrigin(origin)
    }

    // Scenario: observability/status-report / The limits name the law they were read at
    def "FR16: the limits are those of the clone's own tip of the pinned branch, whose commit both renders name, with no fetch"() {
        given: 'a task with one transition, and the clone\'s branch moved past the commit it was created from'
        create(StatusTransitionsFixture.revising(StatusTransitionsFixture.revised(1)))
        moveLocal { writeLaw(cloneDir, LOCAL_TIP) }
        def localTip = gitOutput(cloneDir, 'rev-parse', 'refs/heads/' + base())
        def refsBefore = refs()

        when:
        def text = status()
        def document = statusJson()

        then: 'the text'
        text.contains("Law at ${localTip}".toString())
        text.contains('Transitions since the last human act:')
        text.contains("  review/needs-revision: 1 of ${LOCAL_TIP}".toString())
        text.contains("  task: 1 of ${LOCAL_TIP + 10}".toString())

        and: 'the document'
        document.law == [type: 'atCommit', commit: localTip]
        document.transitions.rules*.limit == [
            [type: 'known', value: LOCAL_TIP]
        ]

        and: 'nothing was fetched and nothing was written'
        refs() == refsBefore
    }

    // Scenario: observability/status-report / A parked task shows the pending signal of its gate
    def "FR16: a task parked at a gate shows its pending signal and the stage an approval leads to"() {
        given:
        park()

        expect:
        status().contains('Pending signal: changes-needed (from the stage); an approval leads to implement')

        and:
        statusJson().pendingSignal ==
                [signal: 'changes-needed', source: 'stage', approvalLeadsTo: [type: 'atStage', stage: 'implement']]
    }

    // Scenario: observability/status-report / A first gate with no transition still names the law
    def "FR16: a first gate names the law commit its approval's stage was read at, and shows no transition"() {
        given: 'a parked task that took no transition, and the clone\'s branch moved on'
        park()
        moveLocal { writeLaw(cloneDir, LOCAL_TIP) }
        def localTip = gitOutput(cloneDir, 'rev-parse', 'refs/heads/' + base())

        when:
        def text = status()
        def document = statusJson()

        then: 'the text'
        text.contains("Law at ${localTip}".toString())
        text.contains('Pending signal: changes-needed (from the stage); an approval leads to implement')
        !text.any { it.startsWith('Transitions since') }

        and: 'the document'
        document.law == [type: 'atCommit', commit: localTip]
        document.pendingSignal.approvalLeadsTo == [type: 'atStage', stage: 'implement']
        !document.containsKey('transitions')
    }

    // Scenario: observability/status-report / An unreadable law leaves the counts and hides no fact
    def "FR16: a law pinned to a ref the clone does not hold leaves the counts, says why in one line, and ends as before"() {
        given: 'two transitions, and a pin naming a branch no ref of the clone has'
        create(StatusTransitionsFixture.revising(StatusTransitionsFixture.revised(2)), 'release/1.18')
        def logs = LogCaptureSupport.attach(StatusCommand.package.name)

        when:
        def text = status()
        def document = statusJson()

        then: 'the command ends as for a readable law'
        noExceptionThrown()

        and: 'the counts stay and the limits are unknown'
        text.contains('  review/needs-revision: 2 (limit unknown)')
        text.contains('  task: 2 (limit unknown)')
        text.contains('  lifetime: 2')
        text.contains('Visit: 5 (opened signalled by review/needs-revision, signal from the stage)')
        document.transitions.rules == [
            [stage: 'review', signal: 'needs-revision', count: 2, limit: [type: 'unknown']]
        ]

        and: 'one line says why, naming the ref'
        text.findAll { it.startsWith('Law not read: ') }.size() == 1
        text.find {
            it.startsWith('Law not read: ')
        }.contains("'refs/heads/release/1.18' resolves to no commit")
        document.law.type == 'notRead'
        document.law.reason.contains('refs/heads/release/1.18')

        and: 'that line is the only trace (design D21)'
        logs.list.isEmpty()

        cleanup:
        logs.detach()
    }

    // Scenario: observability/status-report / A gate whose law is unreadable shows the signal alone
    def "FR16: a gate whose law fails to load shows the signal, and the approval's stage as unknown"() {
        given: 'a parked task, and a law whose attempt limit is not a limit for any of its four stages'
        park()
        moveLocal {
            GnomishProjectFixture.writeGnomishFile(cloneDir, 'config.yaml', 'schemaVersion: "1"\nautonomy:\n  attemptLimit: 0\n')
        }

        when:
        def text = status()

        def document = statusJson()

        then:
        text.contains('Pending signal: changes-needed (from the stage); the stage an approval leads to is unknown')
        text.findAll { it.startsWith('Law not read: ') }.size() == 1
        text.find {
            it.startsWith('Law not read: ')
        } =~ /does not load at [0-9a-f]{40}: 4 problems, the first: stages\/plan\/stage\.yaml: /

        and:
        document.pendingSignal == [signal: 'changes-needed', source: 'stage', approvalLeadsTo: [type: 'unknown']]
        document.law.type == 'notRead'
        document.law.reason =~ /does not load at [0-9a-f]{40}: 4 problems/
        !document.containsKey('transitions')
    }

    def "D21: a law commit that carries no pipeline is a law that could not be read"() {
        given:
        create(StatusTransitionsFixture.revising(StatusTransitionsFixture.revised(1)))
        moveLocal { cloneDir.resolve('.gnomish').toFile().deleteDir() }

        expect:
        status().find {
            it.startsWith('Law not read: ')
        }.contains('config.yaml')
    }

    def "D21: the law is read once for a single task and never for the listing"() {
        given:
        create(StatusTransitionsFixture.revising(StatusTransitionsFixture.revised(1)))
        def source = Mock(PipelineSource)

        when:
        runOver(source, '--json')

        then:
        0 * source._

        when:
        runOver(source, TASK)

        then:
        1 * source.bindTaskTier(_) >> { throw new IOException('gone') }
        0 * source._
    }

    /** plan, implement, review (needs-revision to implement) and the gate release (changes-needed to implement). */
    private static void writeLaw(Path repo, int ruleLimit) {
        GnomishProjectFixture.writeGnomishFile(repo, 'config.yaml', """\
schemaVersion: "1"
autonomy:
  attemptLimit: 3
  transitionRuleLimit: ${ruleLimit}
  transitionTaskLimit: ${ruleLimit + 10}
""")
        GnomishProjectFixture.writeGnomishFile(repo, 'pipeline.yaml', 'stages:\n  - plan\n  - implement\n  - review\n  - release\n')
        writeStage(repo, 'plan', 'auto', null)
        writeStage(repo, 'implement', 'auto', null)
        writeStage(repo, 'review', 'auto', 'needs-revision')
        writeStage(repo, 'release', 'manual', 'changes-needed')
    }

    private static void writeStage(Path repo, String name, String advancement, String signal) {
        def rules = signal == null ? '' : "on:\n  ${signal}:\n    goto: implement\n    by: [stage, human]\n"
        GnomishProjectFixture.writeGnomishFile(repo, "stages/${name}/stage.yaml", """\
purpose: ${name} the work
executor:
  type: agent-cli
  model: some-model
instructions: stages/${name}/instructions.md
verify:
  - type: command
    command: echo ok
advancement: ${advancement}
${rules}""")
        GnomishProjectFixture.writeGnomishFile(repo, "stages/${name}/instructions.md", "${name} it\n")
    }

    /** Moves origin's branch to a law of its own, from another clone; the clone under test fetches nothing. */
    private void moveOrigin(Path origin) {
        def other = tempDir.resolve('other-clone')
        seedClone(tempDir, origin.toString(), other)
        writeLaw(other, ORIGIN_TIP)
        commitAll(other, 'the law origin moved to')
        gitOutput(other, 'push', 'origin', "HEAD:refs/heads/${base()}")
    }

    private void moveLocal(Closure change) {
        change.call()
        commitAll(cloneDir, 'the clone moves on')
    }

    private String base() {
        currentBranch(cloneDir)
    }

    private List<String> refs() {
        gitOutput(cloneDir, 'for-each-ref', '--format=%(refname) %(objectname)').readLines()
    }

    private void create(TaskState state, String pinned = base()) {
        repository().createTask(new TaskContext(TASK, UntrustedText.tracker('t'), UntrustedText.tracker('b'), []),
        TaskStart.commit(cloneDir, 'HEAD'),
        new BasePin(pinned, BaseRefKind.BRANCH, BaseRule.REPOSITORY_DEFAULT_BRANCH), state)
    }

    private void park() {
        def gated = StatusTransitionsFixture.gated()
        create(gated)
        repository().apply(TASK, new RunCommand.End(
                        RecordedOutcome.of(new TaskOutcome.Paused(gated, FinalContextFixture.ANY, 'release')), TrackerWrite.OWED))
    }

    private repository() {
        TaskGitFixture.realClaimless().store().taskRepository(registeredClone)
    }

    /** The lines {@code gnomish status <task>} printed. */
    private List<String> status() {
        run().printed.join('').readLines()
    }

    /** The {@code --json} document, parsed. */
    private Map statusJson() {
        new ObjectMapper().readValue(run('--json').printedMachine.first(), Map)
    }

    private ScriptedConsoleIO run(String... flags) {
        runOver(TrackerValidatorStub.plainSource(), TASK, *flags)
    }

    private ScriptedConsoleIO runOver(PipelineSource source, String... args) {
        def console = new ScriptedConsoleIO()
        new StatusCommand(TaskGitFixture.realClaimless(), RegisteredCloneFixture.scope(registeredClone), console, source)
                .run(new DefaultApplicationArguments([
                    'status',
                    '--dir=' + cloneDir,
                    *args
                ] as String[]))
        console
    }
}
