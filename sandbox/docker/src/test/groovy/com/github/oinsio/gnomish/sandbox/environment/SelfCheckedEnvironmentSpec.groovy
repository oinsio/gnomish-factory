package com.github.oinsio.gnomish.sandbox.environment

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.sandbox.CapabilityPassport
import com.github.oinsio.gnomish.sandbox.DenialCursor
import com.github.oinsio.gnomish.sandbox.DenialRestoration
import com.github.oinsio.gnomish.sandbox.ExecCommand
import com.github.oinsio.gnomish.sandbox.ExecHandle
import com.github.oinsio.gnomish.sandbox.LawDir
import com.github.oinsio.gnomish.sandbox.SealedTree
import com.github.oinsio.gnomish.sandbox.StderrPolicy
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Path
import spock.lang.Specification

/**
 * FR8, FR9 of add-sandbox-core (the integration pass): the decorator makes an
 * unmaterialized-but-unchecked box impossible — materialize always runs the
 * self-check after the delegate — and merges the guard proxy fragment into
 * every exec's factory-set env, caller values winning.
 */
class SelfCheckedEnvironmentSpec extends Specification {

    def delegate = Mock(TaskExecutionEnvironment)
    def live = new LiveBoxes()
    def docker = new RecordingDockerCli()
    def guard = new EgressGuard(docker, BoxNames.minted('k1'), 'mitm:12', [], Path.of('/tmp/guard-k1'), StampFixture.tracked('proj-1'))

    // Scenario: sandbox/sandbox-egress / Fresh judge environment is self-checked too
    def "FR8: materialize delegates and then self-checks — a failing probe propagates and no process ran"() {
        given: 'a self-check that fails at its first probe (guard cannot come up)'
        docker.onRun = { args -> DockerResult.of(1, '', 'no daemon') }
        def selfCheck = new EnvironmentSelfCheck(
                delegate, guard, docker, BoxNames.minted('k1'), 'runc', [], { d -> })
        def environment = new SelfCheckedEnvironment(delegate, selfCheck, guard, live)

        when:
        environment.materialize('gnomish/t', null)

        then: 'the delegate materialized first, then the check refused the environment'
        1 * delegate.materialize('gnomish/t', null)
        thrown(GuardUnavailableException)
        0 * delegate.exec(_)
    }

    // FR3, UX3 of polish-sandbox-forensics: a failed self-check is the failure whose evidence
    // lives inside the box, so the box is stopped and kept — never disposed — and the operator
    // reads its concrete name from the keep notice at the failure site.
    // Scenario: sandbox/sandbox-egress / The failed box is kept for inspection
    def "FR3: a rejected box is stopped and kept, and the rejection propagates untouched"() {
        given: 'the guard is up, but the in-box user is root — the first probe fails closed'
        docker.onRun = runningGuard
        delegate.exec(_) >> probeHandle(0, '0')
        def capture = LogCaptureSupport.attach(ContainerEnvironmentKeeper)

        when:
        checkedEnvironment().materialize('gnomish/t', null)

        then: 'the self-check failure reaches the caller exactly as before, naming its probe'
        def failure = thrown(SelfCheckFailedException)
        failure.message.contains('non-root')

        and: 'the box was stopped — and nothing else: volume and network stay for inspection'
        docker.runs.contains(DockerCommands.stop('gnomish-box-k1-s1'))
        !docker.runs.any {
            it[0] == 'rm' || it[0] == 'volume' && it[1] == 'rm' || it[0] == 'network' && it[1] == 'rm'
        }

        and: 'and the operator-facing keep notice names the kept container'
        def notice = capture.list.find { it.level == Level.INFO }
        notice != null
        notice.formattedMessage.contains('gnomish-box-k1-s1')

        cleanup:
        capture.detach()
    }

    // NFR-R1: forensics never mask the failure they are collecting evidence for.
    // Scenario: sandbox/sandbox-egress / A failed keep-stop does not mask the self-check failure
    def "NFR-R1: a keep-stop the runtime refuses is warned about, and still does not mask the rejection"() {
        given: 'the guard is up, the probe fails, and the stop is refused by the daemon'
        docker.onRun = { List<String> args ->
            args[0] == 'stop' ? DockerResult.of(1, '', 'daemon gone') : runningGuard.call(args)
        }
        delegate.exec(_) >> probeHandle(0, '0')
        def capture = LogCaptureSupport.attach(SelfCheckedEnvironment)

        when:
        checkedEnvironment().materialize('gnomish/t', null)

        then: 'the reported failure is still the self-check failure, naming the failed probe'
        def failure = thrown(SelfCheckFailedException)
        failure.message.contains('non-root')

        and: 'and the un-kept evidence is on the operator plane, naming the box'
        def warning = capture.list.find {
            it.formattedMessage.startsWith(OperatorEvent.SELF_CHECK_BOX_KEEP_FAILED.head())
        }
        warning != null
        warning.level == Level.WARN
        warning.formattedMessage.contains('gnomish-box-k1-s1')

        cleanup:
        capture.detach()
    }

    def "FR3: a passing self-check keeps nothing — the box stays running for the round"() {
        given: 'every probe passes and the isolation metadata matches the passport'
        docker.onRun = runningGuard
        delegate.exec(_) >> { ExecCommand c ->
            c.command() == ['id', '-u'] ? probeHandle(0, '1000')
            : (c.command().contains('--noproxy') ? probeHandle(7, '') : probeHandle(0, '403'))
        }
        delegate.passport() >> CapabilityPassport.container()

        when:
        checkedEnvironment().materialize('gnomish/t', null)

        then:
        noExceptionThrown()
        !docker.runs.any { it[0] == 'stop' }
    }

    def "FR9: exec merges the guard proxy fragment under the caller's factory-set variables and returns the delegate's handle"() {
        given:
        def environment = checkedEnvironment()
        def handle = Mock(ExecHandle)
        ExecCommand seen = null

        when:
        def stderr = StderrPolicy.toFile(Path.of('/tmp/round/stderr'))
        def result = environment.exec(new ExecCommand(['env'], [HTTP_PROXY: 'http://caller:1', OTHER: 'x'], null, stderr))

        then:
        1 * delegate.exec(_) >> { ExecCommand c -> seen = c; handle }
        result.is(handle)
        seen.env()['HTTPS_PROXY'] == guard.proxyUrl()
        seen.env()['OTHER'] == 'x'

        and: 'an explicit caller value wins over the proxy fragment'
        seen.env()['HTTP_PROXY'] == 'http://caller:1'

        and: 'the stderr policy passes on unchanged (FR20 of fix-terminal-receipt-convergence)'
        seen.stderr() == stderr
    }

    def "the remaining operations pass through untouched, carrying the delegate's real values"() {
        given:
        def environment = checkedEnvironment()
        def passport = CapabilityPassport.container()
        def content = 'real-bytes'.bytes

        when:
        environment.putFile('a.txt', 'x'.bytes)
        def seenContent = environment.readFile('a.txt', 10)
        environment.harvest()
        environment.dispose()
        def seenScratch = environment.scratchRoot()
        def seenPassport = environment.passport()

        then:
        1 * delegate.putFile('a.txt', _)
        1 * delegate.readFile('a.txt', 10) >> Optional.of(content)
        1 * delegate.harvest()
        1 * delegate.dispose()
        1 * delegate.scratchRoot() >> '/real/scratch'
        1 * delegate.passport() >> passport
        seenContent.isPresent()
        seenContent.get() == content
        seenScratch == '/real/scratch'
        seenPassport.is(passport)
    }

    // FR1 of fix-denial-report-attachment: the guard is reachable ONLY through the port contract —
    // a consumer holding the port type gets the denials without knowing this adapter exists
    // Scenario: sandbox/execution-environment / Sandboxed environment surfaces its guard denials
    def "FR1: readDenials surfaces the guard's denials through the port type"() {
        given: 'a guard whose log holds one denied destination'
        docker.onRun = { List<String> args ->
            args[0] == 'logs'
            ? DockerResult.of(0, '2026-08-19T10:00:00.000000000Z GNOMISH-EGRESS-DENY '
            + '{"kind":"connect","host":"evil.example.com","port":443}\n', '')
            : DockerResult.of(0, '', '')
        }
        TaskExecutionEnvironment environment = checkedEnvironment()

        expect: 'the denial reads back through the port, with no downcast to the adapter type'
        environment.readDenials().denials()*.finding()*.message() == [
            'egress denied: evil.example.com:443'
        ]
    }

    // FR5 of fix-denial-report-attachment: the cursor delimiting a round's denials reaches the
    // factory — and comes back on resume — through the port, never by naming the guard
    // Scenario: sandbox/execution-environment / A delegating view forwards the denial surface
    def "FR5: the denial cursor is read and restored through the port type"() {
        given: 'a guard container with a known identity and one denial'
        docker.onRun = { List<String> args ->
            if (args == GuardCommands.inspectGuardId(BoxNames.name('k1'))) {
                return DockerResult.of(0, 'sha256:container-1\n', '')
            }
            args[0] == 'logs'
                    ? DockerResult.of(0, '2026-08-19T10:00:00.000000000Z GNOMISH-EGRESS-DENY '
                    + '{"kind":"connect","host":"evil.example.com","port":443}\n', '')
                    : DockerResult.of(0, '', '')
        }
        TaskExecutionEnvironment environment = checkedEnvironment()

        when: 'a round reads its denials'
        environment.readDenials().denials()*.finding()

        then: 'the position to commit is reachable through the contract'
        environment.denialCursor().orElseThrow()
                == new DenialCursor('sha256:container-1', '2026-08-19T10:00:00.000000001Z')

        when: 'a resumed lease — a fresh guard wrapper — is handed the cursor of THIS container'
        def continuingGuard = new EgressGuard(docker, BoxNames.minted('k1'), 'mitm:12', [], Path.of('/tmp/guard-k1'), StampFixture.tracked('proj-1'))
        TaskExecutionEnvironment continuing = new SelfCheckedEnvironment(
                delegate,
                new EnvironmentSelfCheck(delegate, continuingGuard, docker, BoxNames.minted('k1'), 'runc', [], { d -> }),
                continuingGuard,
                live)
        continuing.restoreDenials(DenialRestoration.at(new DenialCursor('sha256:container-1', '2026-08-19T10:00:00.000000001Z')))
        continuing.readDenials().denials()*.finding()

        then: 'the offer reached the guard: the read starts at the committed position'
        docker.runs.last() == [
            'logs',
            '--tail',
            '1000',
            '--timestamps',
            '--since',
            '2026-08-19T10:00:00.000000001Z',
            'gnomish-guard-k1-s1'
        ]

        when: 'a resumed lease is instead handed a cursor from another container'
        def resumedGuard = new EgressGuard(docker, BoxNames.minted('k1'), 'mitm:12', [], Path.of('/tmp/guard-k1'), StampFixture.tracked('proj-1'))
        TaskExecutionEnvironment resumed = new SelfCheckedEnvironment(
                delegate,
                new EnvironmentSelfCheck(delegate, resumedGuard, docker, BoxNames.minted('k1'), 'runc', [], { d -> }),
                resumedGuard,
                live)
        resumed.restoreDenials(DenialRestoration.at(new DenialCursor('sha256:container-elsewhere', '2026-08-19T11:00:00Z')))
        then: 'the offer reached the guard, which dropped it and read the live log from its start'
        resumed.readDenials().denials()*.finding()*.message() == [
            'egress denied: evil.example.com:443'
        ]
    }

    /** The environment under test: the real self-check over the mocked delegate and the guard. */
    private SelfCheckedEnvironment checkedEnvironment() {
        new SelfCheckedEnvironment(
                delegate, new EnvironmentSelfCheck(delegate, guard, docker, BoxNames.minted('k1'), 'runc', [], { d -> }), guard, live)
    }

    /** A daemon that reports the guard running and accepts everything else. */
    def runningGuard = { List<String> args ->
        args == GuardCommands.inspectGuardRunning(BoxNames.name('k1'))
        ? DockerResult.of(0, 'true\n', '')
        : (args == GuardCommands.inspectNetworkInternal(BoxNames.name('k1'))
        ? DockerResult.of(0, 'true\n', '')
        : (args == GuardCommands.inspectRuntime(BoxNames.name('k1'))
        ? DockerResult.of(0, 'runc\n', '')
        : DockerResult.of(0, '', '')))
    }

    private static ExecHandle probeHandle(int code, String out) {
        ScriptedExecHandle.of(code, out)
    }

    // NFR-R1: denial observability never takes a healthy round down
    // Scenario: sandbox/execution-environment / Unreadable denial log degrades to empty
    def "NFR-R1: an unreadable guard log degrades to an empty list, never a failure"() {
        given: 'the guard container is gone'
        docker.onRun = { List<String> args ->
            DockerResult.of(1, '', 'No such container')
        }
        TaskExecutionEnvironment environment = checkedEnvironment()

        expect:
        environment.readDenials().denials()*.finding() == []
    }

    // D14 of tighten-spec-contract (F85): the round's guard probe reaches the guard through the
    //     port type, and a dead guard surfaces instead of being restarted
    def "D14: probeGuard reaches the guard through the port, and a dead guard is not restarted"() {
        given: 'the guard container exists but no longer runs'
        docker.onRun = { List<String> args ->
            args == GuardCommands.inspectGuardRunning(BoxNames.name('k1')) ? DockerResult.of(0, 'false\n', '') : DockerResult.of(0, '', '')
        }
        TaskExecutionEnvironment environment = checkedEnvironment()

        when:
        environment.probeGuard()

        then:
        thrown(GuardUnavailableException)
        !docker.runs.contains(GuardCommands.startGuard(BoxNames.name('k1')))
    }

    // FR1 of harden-verification-integrity: the seal reaches the decorated environment, and its directory comes back
    def "sealTree forwards the tree and returns the decorated environment's law directory"() {
        given:
        def tree = SealedTree.of(['verify/run.sh': 'echo law'.bytes])
        def dir = new LawDir('/gnomish-law')

        when:
        def sealed = checkedEnvironment().sealTree(tree)

        then:
        1 * delegate.sealTree(tree) >> dir
        sealed.is(dir)
    }
}
