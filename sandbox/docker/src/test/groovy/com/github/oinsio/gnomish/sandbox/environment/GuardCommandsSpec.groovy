package com.github.oinsio.gnomish.sandbox.environment

import spock.lang.Specification

/**
 * FR7 of add-sandbox-core (design D4): the guard argv builders — mitmdump in
 * non-intercepting mode on the task's internal network with the factory-rendered
 * config mounted read-only, the bridge leg as the only route out, and the
 * bounded log read behind denial findings. Pure argv assertions, no daemon.
 */
class GuardCommandsSpec extends Specification {

    static final RunOwnership OWNERSHIP = StampFixture.tracked('proj-1')
    static final DeclaredVolumeOverrides NO_OVERRIDES = new DeclaredVolumeOverrides([])
    static final ImageContract CONTRACT = ImageContract.current()

    def "FR7: runGuard runs mitmdump on the task network with the config mounted read-only"() {
        when:
        def argv = GuardCommands.runGuard(
                BoxNames.name('k1'), 'mitmproxy/mitmproxy:12', '/tmp/guard-cfg', StampFixture.guard(BoxNames.name('k1'), OWNERSHIP), NO_OVERRIDES, CONTRACT)

        then: 'the guard container is named, labelled, and joined to the task network'
        argv.containsAll([
            '--name',
            'gnomish-guard-k1-s1'
        ])
        argv.containsAll([
            '--network',
            'gnomish-net-k1-s1'
        ])

        and: 'it carries the stable alias baked image configs dial (task 9.1, D7)'
        argv.containsAll([
            '--network-alias',
            CONTRACT.guardAlias()
        ])
        argv.containsAll([
            '--label',
            'com.github.oinsio.gnomish.factory=true'
        ])
        argv.containsAll([
            '--label',
            'com.github.oinsio.gnomish.task=k1'
        ])
        argv.containsAll([
            '--label',
            'com.github.oinsio.gnomish.mode=tracked'
        ])
        argv.containsAll([
            '--label',
            'com.github.oinsio.gnomish.project=proj-1',
            '--label',
            'com.github.oinsio.gnomish.role=guard',
            '--label',
            'com.github.oinsio.gnomish.instance=' + StampFixture.INSTANCE.value(),
            '--label',
            'com.github.oinsio.gnomish.epoch=7'
        ])

        and: 'the factory-rendered config is mounted read-only (NFR-S2)'
        argv.containsAll([
            '-v',
            '/tmp/guard-cfg:/gnomish-guard:ro'
        ])

        and: 'mitmdump runs the addon script in regular mode on the guard port, lazy upstream'
        argv.indexOf('mitmproxy/mitmproxy:12') <argv.indexOf('mitmdump')
        argv.containsAll(['--mode', 'regular'])
        argv.containsAll([
            '--listen-port',
            CONTRACT.guardPort() as String
        ])
        argv.containsAll([
            '--set',
            'connection_strategy=lazy'
        ])
        argv.containsAll([
            '-s',
            '/gnomish-guard/guard.py'
        ])
    }

    // FR2, FR3 of fix-image-declared-volumes: the default guard image declares its mitmproxy
    // confdir, and a declared path left to the runtime becomes an anonymous volume outliving the
    // guard. The fragments sit after the read-only config mount and before the mitmdump tail.
    def "FR3: the declared-volume overrides sit between the config mount and the mitmdump tail"() {
        when:
        def argv = GuardCommands.runGuard(
                BoxNames.name('k1'),
                'mitmproxy/mitmproxy:12',
                '/tmp/guard-cfg',
                StampFixture.guard(BoxNames.name('k1'), OWNERSHIP),
                new DeclaredVolumeOverrides(['/home/mitmproxy/.mitmproxy']),
                CONTRACT)

        then: 'the fragment follows the read-only config mount'
        def fragment = argv.indexOf(
                'type=tmpfs,destination=/home/mitmproxy/.mitmproxy,tmpfs-size=64m,tmpfs-mode=1777')
        argv[fragment - 1] == '--mount'
        argv.indexOf('/tmp/guard-cfg:/gnomish-guard:ro') <fragment

        and: 'and precedes the image, whose mitmdump tail is unchanged'
        fragment <argv.indexOf('mitmproxy/mitmproxy:12')
        argv[argv.indexOf('mitmproxy/mitmproxy:12')..-1] == [
            'mitmproxy/mitmproxy:12',
            'mitmdump',
            '--mode',
            'regular',
            '--listen-port',
            CONTRACT.guardPort() as String,
            '--set',
            'connection_strategy=lazy',
            '-s',
            '/gnomish-guard/guard.py'
        ]
    }

    def "FR3: a guard image declaring nothing new adds no mount fragment"() {
        expect:
        !GuardCommands.runGuard(BoxNames.name('k1'), 'img', '/tmp/guard-cfg', StampFixture.guard(BoxNames.name('k1'), OWNERSHIP), NO_OVERRIDES, CONTRACT).contains('--mount')
    }

    def "FR6: the guard's alias, port and proxy URL are the image contract's, never a spelling of their own"() {
        given: 'a contract whose values no source spells'
        def contract = new ImageContract(7, 'contract-guard', 3128)

        when:
        def argv = GuardCommands.runGuard(BoxNames.name('k1'), 'img', '/tmp/guard-cfg', StampFixture.guard(BoxNames.name('k1'), OWNERSHIP), NO_OVERRIDES, contract)

        then:
        argv[argv.indexOf('--network-alias') + 1] == 'contract-guard'
        argv[argv.indexOf('--listen-port') + 1] == '3128'
        GuardCommands.proxyUrl(contract) == 'http://contract-guard:3128'
    }

    def "FR7: connectBridge gives the guard its only route out"() {
        expect:
        GuardCommands.connectBridge(BoxNames.name('k1')) == [
            'network',
            'connect',
            'bridge',
            'gnomish-guard-k1-s1'
        ]
    }

    def "NFR-O1/NFR-C1: guardLogs reads a bounded, timestamped tail of the guard container log"() {
        expect: 'the first read of a guard has no cursor — the whole log from container start (D3)'
        GuardCommands.guardLogs(BoxNames.name('k1'), 1000, null) == [
            'logs',
            '--tail',
            '1000',
            '--timestamps',
            'gnomish-guard-k1-s1'
        ]
    }

    // D3 of fix-denial-report-attachment: a cursored read is the per-round delta
    def "guardLogs reads from the daemon-side cursor when one is held"() {
        expect:
        GuardCommands.guardLogs(BoxNames.name('k1'), 1000, '2026-08-19T10:00:00.000000001Z') == [
            'logs',
            '--tail',
            '1000',
            '--timestamps',
            '--since',
            '2026-08-19T10:00:00.000000001Z',
            'gnomish-guard-k1-s1'
        ]
    }

    // FR5 of fix-denial-report-attachment: the identity a durable cursor is matched against
    def "FR5: inspectGuardId asks for the guard container's runtime id"() {
        expect:
        GuardCommands.inspectGuardId(BoxNames.name('k1')) == [
            'inspect',
            '-f',
            '{{.Id}}',
            'gnomish-guard-k1-s1'
        ]
    }

    def "NFR-R1: the guard outage probe and repair commands address the guard by name"() {
        expect:
        GuardCommands.inspectGuardRunning(BoxNames.name('k1')) == [
            'inspect',
            '-f',
            '{{.State.Running}}',
            'gnomish-guard-k1-s1'
        ]
        GuardCommands.startGuard(BoxNames.name('k1')) == [
            'start',
            'gnomish-guard-k1-s1'
        ]
        GuardCommands.removeGuard(BoxNames.name('k1')) == [
            'rm',
            '-f',
            'gnomish-guard-k1-s1'
        ]
    }

    def "FR8: the isolation probes inspect the task network internal flag and the container runtime"() {
        expect:
        GuardCommands.inspectNetworkInternal(BoxNames.name('k1')) == [
            'network',
            'inspect',
            '-f',
            '{{.Internal}}',
            'gnomish-net-k1-s1'
        ]
        GuardCommands.inspectRuntime(BoxNames.name('k1')) == [
            'inspect',
            '-f',
            '{{.HostConfig.Runtime}}',
            'gnomish-box-k1-s1'
        ]
    }
}
