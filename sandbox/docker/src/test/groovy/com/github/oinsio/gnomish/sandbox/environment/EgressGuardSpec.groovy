package com.github.oinsio.gnomish.sandbox.environment

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.spi.ILoggingEvent
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir
/**
 * FR7, NFR-O1, NFR-R1 of add-sandbox-core (design D4): the guard lifecycle —
 * created on the task network with a bridge leg when missing, restarted when
 * stopped, recreated once when broken, {@link GuardUnavailableException} (an
 * infrastructure failure) when nothing brings it up — plus the denial-findings
 * read and the proxy env fragment. Daemon-free against the recording docker
 * fake.
 */
class EgressGuardSpec extends Specification {

    @TempDir
    Path tempDir

    def docker = new RecordingDockerCli()
    static final RunOwnership OWNERSHIP = StampFixture.tracked('proj-1')
    static final SandboxProperties SANDBOX = new SandboxProperties(
    'gnomish/img', null, null, null, null, false, null, null, null, null, null, null)
    /** The guard start of {@link ScriptedSandboxDocker#PROBE_RECORD}. */
    static final String PROBE_START = 'f' * 32

    private EgressGuard guard(List<String> allowlist = ['registry.example.com']) {
        new EgressGuard(docker, BoxNames.minted('k1'), 'mitmproxy/mitmproxy:12', allowlist, tempDir.resolve('guard-cfg'), OWNERSHIP)
    }

    private static DockerResult ok(String stdout = '') {
        DockerResult.of(0, stdout, '')
    }

    /**
     * Wraps a feature's daemon script so the image-declared-volume read the guard now issues
     * before every {@code run} (FR1 of fix-image-declared-volumes) is answered as the runtime
     * answers an image declaring nothing. Features about that read itself set {@code onRun}
     * directly instead, so the refusal path stays assertable.
     */
    private static Closure<DockerResult> daemon(Closure<DockerResult> script) {
        return { List<String> args ->
            args[0] == 'image' ? ok('null') : script.call(args)
        }
    }

    private static DockerResult failed(String stderr = 'boom') {
        DockerResult.of(1, '', stderr)
    }

    /** The run argv this spec's guard really issues, overrides included. */
    private List<String> runGuardArgv(DeclaredVolumeOverrides overrides = new DeclaredVolumeOverrides([])) {
        GuardCommands.runGuard(
                BoxNames.name('k1'),
                'mitmproxy/mitmproxy:12',
                tempDir.resolve('guard-cfg').toAbsolutePath().toString(),
                StampFixture.guard(BoxNames.name('k1'), OWNERSHIP),
                overrides,
                ImageContract.current())
    }

    private static final List<String> GUARD_IMAGE_INSPECT =
    DockerCommands.inspectImageConfig('mitmproxy/mitmproxy:12')

    def "FR7: a missing guard is created on the task network and connected to the bridge"() {
        given: 'no guard container exists, and every create step succeeds'
        docker.onRun = daemon { List<String> args ->
            args == GuardCommands.inspectGuardRunning(BoxNames.name('k1')) && !docker.runs.contains(runGuardArgv())
            ? failed('No such object')
            : ok('true\n')
        }

        when:
        guard().ensureRunning()

        then: 'the guard is run with the rendered config and given its bridge leg'
        docker.runs.contains(runGuardArgv())
        docker.runs.contains(GuardCommands.connectBridge(BoxNames.name('k1')))

        and: 'the first create sufficed — the recreate repair path never ran'
        !docker.runs.contains(GuardCommands.removeGuard(BoxNames.name('k1')))

        and: 'the config was rendered before the container started'
        Files.exists(tempDir.resolve('guard-cfg').resolve('guard.py'))
        Files.exists(tempDir.resolve('guard-cfg').resolve('allowlist.json'))
    }

    // FR1, FR2 of fix-image-declared-volumes: the default guard image declares its mitmproxy
    // confdir, and every guard start used to leave one anonymous volume behind for it. The read
    // happens before the run it feeds, so the guard is never started without its paths occupied.
    def "FR1: the guard image's declared volumes are read before the guard is run"() {
        given:
        docker.onRun = { List<String> args ->
            if (args == GUARD_IMAGE_INSPECT) {
                return ok('{"Volumes":{"/home/mitmproxy/.mitmproxy":{},"/gnomish-guard":{}}}')
            }
            args == GuardCommands.inspectGuardRunning(BoxNames.name('k1')) && !docker.runs.any {
                it[0] == 'run'
            }
            ? failed('No such object')
            : ok('true\n')
        }

        when:
        guard().ensureRunning()

        then: 'the inspect precedes the run'
        docker.runs.indexOf(GUARD_IMAGE_INSPECT) <docker.runs.findIndexOf {
            it[0] == 'run'
        }

        and: 'the guard runs with the confdir overridden, and the config mount left alone'
        docker.runs.contains(runGuardArgv(new DeclaredVolumeOverrides(['/home/mitmproxy/.mitmproxy'])))
    }

    // NFR-O1, design D7: the guard has no INFO creation anchor of its own, so what its declared
    // paths became is stated at DEBUG — where an operator diagnosing a guard that lost its
    // confdir between runs looks.
    def "NFR-O1: the guard states at DEBUG which declared paths it made ephemeral"() {
        given:
        docker.onRun = { List<String> args ->
            if (args == GUARD_IMAGE_INSPECT) {
                return ok('{"Volumes":' + answer + '}')
            }
            args == GuardCommands.inspectGuardRunning(BoxNames.name('k1')) && !docker.runs.any {
                it[0] == 'run'
            }
            ? failed('No such object')
            : ok('true\n')
        }

        when:
        def events = captureDebug(EgressGuard) { guard().ensureRunning() }

        then:
        events.any {
            it.level == Level.DEBUG &&
            it.formattedMessage == "egress guard for k1 declared volumes made ephemeral: ${described}"
        }

        where:
        answer || described
        'null' || 'none'
        '{"/home/mitmproxy/.mitmproxy":{},"/opt/state":{}}' || '[/home/mitmproxy/.mitmproxy, /opt/state]'
    }

    // NFR-R1, design D4: the guard is an infrastructure dependency, so an unreadable image takes
    // it down as one — never a start with an empty override set, which would leak again quietly.
    def "NFR-R1: an unreadable guard image fails the guard and starts no container"() {
        given:
        docker.onRun = { List<String> args ->
            args == GUARD_IMAGE_INSPECT
            ? failed('No such image: mitmproxy/mitmproxy:12')
            : failed('No such object')
        }

        when:
        guard().ensureRunning()

        then: 'the failure names the guard container, ready to paste'
        def failure = thrown(GuardUnavailableException)
        failure.message.contains('gnomish-guard-k1-s1')
        failure.message.contains('No such image: mitmproxy/mitmproxy:12')

        and: 'no guard container was ever started'
        !docker.runs.any { it[0] == 'run' }
    }

    def "FR7: a running guard is left alone"() {
        given:
        docker.onRun = daemon { List<String> args -> ok('true\n') }

        when:
        guard().ensureRunning()

        then: 'only the state probe ran — no run, start, or remove'
        docker.runs == [
            GuardCommands.inspectGuardRunning(BoxNames.name('k1'))
        ]
    }

    def "NFR-R1: a stopped guard is restarted in place"() {
        given: 'the guard container exists but is stopped, and start brings it up'
        def started = false
        docker.onRun = daemon { List<String> args ->
            if (args == GuardCommands.startGuard(BoxNames.name('k1'))) {
                started = true
                return ok()
            }
            args == GuardCommands.inspectGuardRunning(BoxNames.name('k1')) ? ok(started ? 'true\n' : 'false\n') : ok()
        }

        when:
        guard().ensureRunning()

        then:
        docker.runs.contains(GuardCommands.startGuard(BoxNames.name('k1')))

        and: 'no recreate was needed'
        !docker.runs.any { it[0] == 'run' }
    }

    def "NFR-R1: a guard that will not start is recreated once"() {
        given: 'the guard exists, start does nothing, and only the recreated container runs'
        def recreated = false
        docker.onRun = daemon { List<String> args ->
            if (args[0] == 'run') {
                recreated = true
                return ok()
            }
            args == GuardCommands.inspectGuardRunning(BoxNames.name('k1')) ? ok(recreated ? 'true\n' : 'false\n') : ok()
        }

        and:
        def logs = LogCaptureSupport.attach(EgressGuard)

        when:
        guard().ensureRunning()

        then: 'the broken guard was removed and a fresh one created with its bridge leg'
        docker.runs.contains(GuardCommands.removeGuard(BoxNames.name('k1')))
        docker.runs.contains(GuardCommands.connectBridge(BoxNames.name('k1')))

        and: 'FR15 of harden-logging-observability: a silently recreated guard hides a repeating fault'
        def recreatedWarning = logs.list.find {
            it.formattedMessage.startsWith(OperatorEvent.EGRESS_GUARD_RECREATED.head())
        }
        recreatedWarning != null
        recreatedWarning.level == Level.WARN
        recreatedWarning.formattedMessage.contains('k1')

        cleanup:
        logs.detach()
    }

    // FR5 of harden-logging-observability: the repair pass verifies its own result, so a refused
    // sub-step is not itself a failure — but when the verification then fails, this DEBUG line is
    // the only record of which step did not take.
    def "FR5: a repair sub-step the daemon refuses leaves a DEBUG trace"() {
        given: 'the guard exists but start is refused; only the recreated container runs'
        def recreated = false
        docker.onRun = daemon { List<String> args ->
            if (args[0] == 'run') {
                recreated = true
                return ok()
            }
            if (args == GuardCommands.startGuard(BoxNames.name('k1'))) {
                return failed('Error response from daemon: no such container')
            }
            args == GuardCommands.inspectGuardRunning(BoxNames.name('k1')) ? ok(recreated ? 'true\n' : 'false\n') : ok()
        }

        when:
        def logged = captureDebug(EgressGuard) { guard().ensureRunning() }

        then: 'the pass still converges by recreating'
        docker.runs.contains(GuardCommands.removeGuard(BoxNames.name('k1')))

        and: 'and names the step that did not take'
        def traces = logged.findAll {
            it.formattedMessage.contains("repair step 'start'")
        }
        traces.size() == 1
        traces[0].level == Level.DEBUG
        traces[0].formattedMessage.contains('no such container')
    }

    // FR5: the same trace for the other repair sub-step — the removal before a recreate.
    def "FR5: a refused removal before the recreate leaves a DEBUG trace"() {
        given: 'the guard exists, start does nothing, removal is refused, and only the recreate runs'
        def recreated = false
        docker.onRun = daemon { List<String> args ->
            if (args[0] == 'run') {
                recreated = true
                return ok()
            }
            if (args == GuardCommands.removeGuard(BoxNames.name('k1'))) {
                return failed('Error response from daemon: removal already in progress')
            }
            args == GuardCommands.inspectGuardRunning(BoxNames.name('k1')) ? ok(recreated ? 'true\n' : 'false\n') : ok()
        }

        when:
        def logged = captureDebug(EgressGuard) { guard().ensureRunning() }

        then: 'the pass still converges'
        docker.runs.any { it[0] == 'run' }

        and:
        def traces = logged.findAll {
            it.formattedMessage.contains("repair step 'remove'")
        }
        traces.size() == 1
        traces[0].level == Level.DEBUG
        traces[0].formattedMessage.contains('removal already in progress')
    }

    def "NFR-R1: a guard nothing can bring up is an infrastructure failure"() {
        given: 'the guard is never running, whatever is tried'
        docker.onRun = daemon { List<String> args ->
            args == GuardCommands.inspectGuardRunning(BoxNames.name('k1')) ? ok('false\n') : ok()
        }

        when:
        guard().ensureRunning()

        then:
        thrown(GuardUnavailableException)
    }

    def "NFR-R1: a failing docker run of the guard is an infrastructure failure"() {
        given:
        docker.onRun = daemon { List<String> args ->
            args[0] == 'run' ? failed('image not found') : failed('No such object')
        }

        when:
        guard().ensureRunning()

        then:
        def failure = thrown(GuardUnavailableException)
        failure.message.contains('image not found')
    }

    // FR2, UX1, M2 of polish-sandbox-forensics: an operator whose guard will not start pastes the
    // guard container's name into `docker logs` straight from the exception message — asserted at
    // each of the three sites that can throw it, which is what M2 counts.
    // Scenario: sandbox/execution-environment / Guard failure names the guard container
    def "FR2: every guard-unavailable failure names the guard container ready-to-paste"() {
        given:
        docker.onRun = daemon(refuse)

        when:
        guard().ensureRunning()

        then:
        def failure = thrown(GuardUnavailableException)
        failure.message.contains('gnomish-guard-k1-s1')

        and: 'NFR-S1: only object names and the runtime answer — no config path, no allowlist entry'
        !failure.message.contains(tempDir.toString())
        !failure.message.contains('registry.example.com')

        where: 'each of the three throw sites'
        site | refuse
        'never comes up' | { List<String> args ->
            args == GuardCommands.inspectGuardRunning(BoxNames.name('k1')) ? DockerResult.of(0, 'false\n', '') : DockerResult.of(0, '', '')
        }
        'run refused' | { List<String> args ->
            args[0] == 'run' ? DockerResult.of(1, '', 'image not found') : DockerResult.of(1, '', 'No such object')
        }
        'bridge refused' | { List<String> args ->
            args == GuardCommands.connectBridge(BoxNames.name('k1'))
            ? DockerResult.of(1, '', 'network not found')
            : (args == GuardCommands.inspectGuardRunning(BoxNames.name('k1')) ? DockerResult.of(1, '', 'No such object') : DockerResult.of(0, '', ''))
        }
    }

    def "FR7: an already-connected bridge leg is not an error"() {
        given: 'run succeeds and the bridge connect reports the endpoint already exists'
        docker.onRun = daemon { List<String> args ->
            if (args == GuardCommands.connectBridge(BoxNames.name('k1'))) {
                return failed('endpoint with name gnomish-guard-k1 already exists in network bridge')
            }
            if (args == GuardCommands.inspectGuardRunning(BoxNames.name('k1'))) {
                def probes = docker.runs.count {
                    it == GuardCommands.inspectGuardRunning(BoxNames.name('k1'))
                }
                return probes> 1 ? ok('true\n') : failed('No such object')
            }
            ok()
        }

        when:
        guard().ensureRunning()

        then:
        noExceptionThrown()
    }

    // Scenario: sandbox/sandbox-egress / The read stays bounded by the tail cap
    def "NFR-O1: denial findings are read through the bounded guard record read"() {
        given:
        docker.onRun = daemon { List<String> args ->
            args == GuardCommands.guardLogs(BoxNames.name('k1'), GuardRecords.TAIL_LINES)
            ? records([deny(1, 'evil.example.com')])
            : ok()
        }

        when:
        def findings = guard().readDenials()*.finding()

        then:
        findings*.message() == [
            'egress denied: evil.example.com:443'
        ]
    }

    // Scenario: sandbox/sandbox-egress / A new box's source is read from its beginning
    def "FR11: the first read of a new box's guard starts from its first record"() {
        given: 'a guard whose log holds its first two records'
        docker.onRun = daemon { List<String> args ->
            records([
                deny(1, 'first.example.com'),
                deny(2, 'second.example.com')
            ])
        }

        when:
        def read = guard().readDenials()

        then: 'both are read, with no loss marker, and nothing narrowed the read to a position'
        read*.finding()*.message() == [
            'egress denied: first.example.com:443',
            'egress denied: second.example.com:443'
        ]
        read*.identity() == [
            new DenialIdentity(GuardRecordLines.START, '1'),
            new DenialIdentity(GuardRecordLines.START, '2')
        ]
        docker.runs.findAll { it.first() == 'logs' } == [
            GuardCommands.guardLogs(BoxNames.name('k1'), GuardRecords.TAIL_LINES)
        ]
    }

    // Scenario: sandbox/sandbox-egress / Repeated reads of a live guard return each record once
    def "FR11: two reads of a live guard around a new denial return it exactly once"() {
        given: 'a guard log that grows by one denial between the reads'
        def log = [deny(1, 'first.example.com')]
        docker.onRun = daemon { List<String> args -> records(log) }
        def g = guard()

        when: 'the round closes and reads, then a failure drain reads again after a new denial'
        def first = g.readDenials()*.finding()
        log << deny(2, 'second.example.com')
        def second = g.readDenials()*.finding()

        and: 'and a third read finds nothing new'
        def third = g.readDenials()

        then: 'each read carries only what was written after the one before'
        first*.message() == [
            'egress denied: first.example.com:443'
        ]
        second*.message() == [
            'egress denied: second.example.com:443'
        ]
        third == []
    }

    // Scenario: sandbox/sandbox-egress / The probe's denial is no finding
    def "FR5: the self-check's own probe record is no finding"() {
        given: 'a guard that refused only the self-check probe'
        docker.onRun = daemon { List<String> args ->
            records([
                GuardRecordLines.line('selfcheck', [seq: 1])
            ])
        }

        expect:
        guard().readDenials() == []
    }

    // Scenario: sandbox/sandbox-egress / A quiet task shows nothing
    def "FR4: a quiet task emits neither a denial nor a loss marker"() {
        given: 'a guard that refused nothing but the probe'
        docker.onRun = daemon { List<String> args ->
            records([
                GuardRecordLines.line('selfcheck', [seq: 1])
            ])
        }
        def g = guard()

        when:
        def reads = null
        def warnings = capture {
            reads = [
                g.readDenials(),
                g.readDenials()
            ]
        }

        then:
        reads == [[], []]
        warnings.findAll { it.level == Level.WARN }.isEmpty()
    }

    // FR4: a gap's marker travels on the denial channel, which no verdict, outcome or feedback
    //     reads (`DenialIsolationSpec` pins that channel's isolation in the domain)
    // Scenario: sandbox/sandbox-egress / A loss marker gates nothing
    def "FR4: a gap in the numbering arrives as a loss marker among the denials, not as a failure"() {
        given: 'a guard whose second record was never read'
        docker.onRun = daemon { List<String> args ->
            records([
                deny(1, 'first.example.com'),
                deny(3, 'third.example.com')
            ])
        }

        when:
        def read = guard().readDenials()

        then: 'the two denials and one marker are findings beside each other, and nothing threw'
        noExceptionThrown()
        read.size() == 3
        def marker = read.find { it.identity() == null }
        marker != null
        read*.finding()*.message().containsAll([
            'egress denied: first.example.com:443',
            'egress denied: third.example.com:443'
        ])
    }

    def "NFR-O1: an unreadable guard log yields no findings, never a failure"() {
        given: 'the guard container is gone'
        docker.onRun = daemon { List<String> args ->
            failed('No such container')
        }

        expect:
        guard().readDenials()*.finding() == []
    }

    /** Captures what the denial read logs — the reads live in {@link GuardDenialReads}, not the guard. */
    private static List<ILoggingEvent> capture(Closure emit) {
        def logs = LogCaptureSupport.attach(GuardDenialReads)
        try {
            emit()
            return List.copyOf(logs.list)
        } finally {
            logs.detach()
        }
    }

    /** Captures a logger's DEBUG-and-above events through the shared helper (`.claude/rules/logging.md`). */
    private static List<ILoggingEvent> captureDebug(Class<?> owner, Closure emit) {
        def logs = LogCaptureSupport.attach(owner, Level.DEBUG)
        try {
            emit()
            return List.copyOf(logs.list)
        } finally {
            logs.detach()
        }
    }

    // NFR-R1: a transient docker outage must not silently swallow the denials it could not read
    def "NFR-R1: a failed read neither advances the last-read numbers nor fails"() {
        given: 'a first read that succeeds, then one the daemon refuses, then a third'
        def log = [deny(1, 'first.example.com')]
        def refuse = false
        docker.onRun = daemon { List<String> args ->
            refuse ? failed('daemon gone') : records(log)
        }
        def g = guard()

        when:
        g.readDenials()
        refuse = true
        def duringOutage = null
        def events = capture {
            duringOutage = g.readDenials()
        }

        then: 'the outage is silence to the caller, but not to the log'
        duringOutage == []

        and: 'FR15 of harden-logging-observability: an empty denial list that means "could not read" says so'
        def refusedRead = events.find {
            it.formattedMessage.startsWith(OperatorEvent.GUARD_DENIAL_LOG_READ_FAILED.head())
        }
        refusedRead != null
        refusedRead.level == Level.WARN
        refusedRead.formattedMessage.contains('k1')
        refusedRead.formattedMessage.contains('daemon gone')

        when: 'the daemon recovers and a denial arrived while it was down'
        refuse = false
        log << deny(2, 'second.example.com')
        def afterOutage = g.readDenials()

        then: 'the numbers never moved during the outage, so nothing was lost or repeated'
        afterOutage*.finding()*.message() == [
            'egress denied: second.example.com:443'
        ]
    }

    // NFR-R1: the daemon can be unreachable at round close — DockerCli throws rather than
    // returning a non-ok result there, and a thrown read would discard an already-finished round
    def "NFR-R1: a daemon outage during the read is silence, not a throw"() {
        given: 'a first read that succeeds, then a daemon that is unreachable'
        def log = [deny(1, 'first.example.com')]
        def down = false
        docker.onRun = daemon { List<String> args ->
            if (down) {
                throw new DockerUnavailableException('docker daemon is unreachable', null as Throwable)
            }
            records(log)
        }
        def g = guard()

        when:
        g.readDenials()
        down = true
        def duringOutage = null
        def events = capture {
            duringOutage = g.readDenials()
        }

        then: 'the outage yields no findings and no exception'
        noExceptionThrown()
        duringOutage == []

        and: 'FR15 of harden-logging-observability: the unreadable log is a coded WARN carrying the fault'
        def unreadable = events.find {
            it.formattedMessage.startsWith(OperatorEvent.GUARD_DENIAL_LOG_UNREADABLE.head())
        }
        unreadable != null
        unreadable.level == Level.WARN
        unreadable.formattedMessage.contains('k1')
        unreadable.throwableProxy != null

        when: 'the daemon comes back and a denial arrived while it was down'
        down = false
        log << deny(2, 'second.example.com')
        def afterOutage = g.readDenials()

        then: 'the numbers never moved during the outage, so nothing was lost'
        afterOutage*.finding()*.message() == [
            'egress denied: second.example.com:443'
        ]
    }

    // D10 of fix-egress-denial-channel: the position lives in memory only, so none is committed
    def "D10: no read position is offered beside a read"() {
        given:
        docker.onRun = daemon { List<String> args ->
            records([deny(1, 'first.example.com')])
        }
        def g = guard()

        when:
        def read = g.readDenials()

        then: 'the read is the denials alone, and the guard offers no position to commit'
        read*.identity() == [
            new DenialIdentity(GuardRecordLines.START, '1')
        ]
        !g.respondsTo('denialCursor')
        !g.respondsTo('restoreDenials')
    }

    // FR13 of fix-egress-denial-channel (design D10): a retry's box is new, and so is its guard, so
    //     nothing the tip records is offered to it and its read finds no loss the earlier box left
    // Scenario: sandbox/sandbox-egress / A retried attempt reports no loss when nothing was lost
    def "FR13: the next attempt's box reports no loss after the earlier attempt recorded a denial"() {
        given: 'a seam whose tip records whatever the first attempt\'s round read'
        def scripted = new ScriptedSandboxDocker()
        Set<DenialIdentity> tip = [] as Set
        int tipReads = 0
        def seam = scripted.environments('k1', tempDir.resolve('clone'), SANDBOX, tempDir,
                StampFixture.tracked('proj-1'), {
                    ->
                    tipReads++
                    tip
                })

        and: 'the first attempt\'s guard refused one request after its probe'
        scripted.guardRecords = ScriptedSandboxDocker.PROBE_RECORD + GuardRecordLines.lines([
            GuardRecordLines.deny(2, PROBE_START)
        ])
        def first = seam.roundEnvironment(RoundToken.of('c0ffee'))
        first.materialize('task/x', null)
        def firstRead = first.readDenials()
        tip.addAll(firstRead*.identity())

        when: 'its checks failed, and the next attempt runs in a box of its own, whose guard refused nothing'
        scripted.guardRecords = ScriptedSandboxDocker.PROBE_RECORD
        def next = seam.roundEnvironment(RoundToken.of('c0ffee'))
        next.materialize('task/x', null)
        def nextRead = next.readDenials()

        then: 'the first attempt recorded its denial'
        firstRead*.finding()*.message() == [
            'egress denied: evil.example.com:80'
        ]

        and: 'the next attempt\'s read carries no loss marker and no denial'
        nextRead == []

        and: 'building a round box never consulted the tip'
        tipReads == 0
    }

    /** A connect denial record numbered {@code seq} of the fixture's guard start. */
    private static String deny(long seq, String host) {
        GuardRecordLines.line('deny', [seq: seq, kind: 'connect', host: host, port: 443, method: null, path: null])
    }

    /** {@code docker logs} answering the record lines on the standard-error half (design D1). */
    private static DockerResult records(List<String> lines) {
        DockerResult.of(0, 'mitmdump chatter on stdout\n', GuardRecordLines.lines(lines))
    }

    def "FR9: the proxy env fragment names the guard by its stable network alias in both spellings"() {
        expect: 'the alias, not the per-task container name — the address baked image configs dial (9.1, D7)'
        def contract = ImageContract.current()
        def url = "http://${contract.guardAlias()}:${contract.guardPort()}" as String
        guard().proxyUrl() == url
        guard().proxyEnvironment() == [
            HTTP_PROXY : url,
            HTTPS_PROXY: url,
            http_proxy : url,
            https_proxy: url,
        ]
    }
}
