package com.github.oinsio.gnomish.app

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.ServeProperties
import com.github.oinsio.gnomish.adapter.pipeline.TrackerValidatorStub
import com.github.oinsio.gnomish.app.port.git.BaseRefGit
import com.github.oinsio.gnomish.app.port.git.BaseRefreshOutcome
import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException
import com.github.oinsio.gnomish.app.port.git.TaskGit
import com.github.oinsio.gnomish.app.port.run.ProviderHoldLine
import com.github.oinsio.gnomish.app.port.secrets.fake.MapSecretsProvider
import com.github.oinsio.gnomish.app.serve.SandboxLifecyclePass
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Path
import java.time.ZoneOffset
import org.slf4j.LoggerFactory

/**
 * FR14 of fix-torn-pair-read (design D13): what the operator sees when {@code take} or {@code serve}
 * starts in a clone that cannot read its own ref of the default branch. The command prints one line
 * that names that ref with git's words, exits 1, and the log holds one ERROR.
 */
class UnreadableDefaultBranchStartupSpec extends ServeCommandSpecBase {

    /** The refusal as the operator reads it; the fixture's origin names the project's own branch as its default. */
    private String refusal() {
        def branch = currentBranch(projectDir)
        "the clone's own ref of default branch '${branch}' is unreadable:" +
                " could not read refs/remotes/origin/${branch}: git show-ref exited 128" +
                ' without printing a full object id; refusing to record or compare it as a tip: fatal: broken'
    }

    /** The bundle whose default branch is discovered on the real origin and cannot be read afterwards. */
    private static TaskGit unreadable() {
        TaskGit real = TaskGitFixture.real()
        real.withBaseRefs(new UnreadableTip(real.baseRefs()))
    }

    private TrackerWiring wiring() {
        new TrackerWiring([:], MapSecretsProvider.NONE, TrackerValidatorStub.acceptingGithubSource(),
        VirtualTimeEquipment.create())
    }

    private void take() {
        def properties = testProperties(instanceName: INSTANCE_NAME)
        TakeCommands.of(newAssembly(properties, TakeCommands.slotTime()), unreadable(), registeredClone, 'taskId',
                properties, wiring(), SandboxLifecyclePass.NONE, ContainerTakeSupportFixture.hostOnly())
                .run(args('take', 'PROJ-1', "--dir=$projectDir"))
    }

    private void serve() {
        def properties = testProperties(instanceName: INSTANCE_NAME)
        ServeCommands.of(newAssembly(properties), unreadable(), registeredClone, 'taskId', properties,
                new ServeProperties(0, null, null, null, null, null, null, null, null, null),
                wiring(), new CapturingStarter(), SandboxLifecyclePass.NONE, ContainerTakeSupportFixture.hostOnly(),
                LiveConsoleIO.onStderr())
                .run(args('serve', "--dir=$projectDir"))
    }

    def "FR14: #command prints one line about the clone's ref, logs one ERROR and exits 1"() {
        given:
        writeConfig(GITHUB_TRACKER_SECTION)
        def reporting = new RunExceptionReporting(LiveConsoleIO.onStderr(), new ProviderHoldLine(ZoneOffset.UTC),
                ProviderAccounts.gradedAtLoad([:]))
        def logs = LogCaptureSupport.attach('com.github.oinsio.gnomish')
        def originalErr = System.err
        def printed = new ByteArrayOutputStream()
        System.err = new PrintStream(printed, true, 'UTF-8')

        when: 'the command runs inside the reporting the runner wraps it in'
        RuntimeException ended = null
        try {
            reporting.run({
                start.call(this)
            } as RunExceptionReporting.ThrowingAction, LoggerFactory.getLogger(getClass()))
        } catch (RuntimeException e) {
            ended = e
        } finally {
            System.err = originalErr
        }

        then:
        new RunExitCodeMapper().getExitCode(ended) == 1
        printed.toString('UTF-8').readLines() == [
            "${prefix}cannot bind the configuration of ${projectDir} from origin's default branch: ${refusal()}".toString()
        ]

        and: 'one line for the one failure, from the thread the command ran on: a daemon thread of another spec may log too'
        def alerts = (logs.list.toArray() as List).findAll {
            it.level.isGreaterOrEqual(Level.WARN) && it.threadName == Thread.currentThread().name
        }
        alerts.size() == 1
        alerts[0].level == Level.ERROR
        alerts[0].formattedMessage.startsWith(OperatorEvent.STARTUP_DEFAULT_BRANCH_UNBOUND.head())
        alerts[0].formattedMessage.endsWith(refusal())

        cleanup:
        logs.detach()

        where:
        command | prefix | start
        'take' | '' | { it.take() }
        'serve' | 'gnomish serve: startup failed: ' | { it.serve() }
    }

    /** The real base refs, whose refresh fetched and then met a ref of the clone git could not read. */
    private static class UnreadableTip implements BaseRefGit {

        @Delegate(excludes = 'refresh')
        private final BaseRefGit real

        UnreadableTip(BaseRefGit real) {
            this.real = real
        }

        @Override
        BaseRefreshOutcome refresh(Path cloneDir, String ref) {
            throw new BranchTipUnavailableException('refs/remotes/origin/' + ref, 'show-ref', 128, 'fatal: broken')
        }
    }
}
