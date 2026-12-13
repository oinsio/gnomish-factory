package com.github.oinsio.gnomish.sandbox.environment

import com.fasterxml.jackson.databind.ObjectMapper
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermission
import java.nio.file.attribute.PosixFilePermissions
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR7, NFR-S2 of add-sandbox-core (design D4): the guard config renderer — the
 * constant mitmproxy addon (default-deny allowlist, TLS forwarded unmodified,
 * denial records on standard error) and the operator allowlist rendered as JSON, with a
 * conservative entry grammar so a config typo cannot smuggle syntax into the
 * rendered file.
 */
class EgressGuardConfigSpec extends Specification {

    @TempDir
    Path tempDir

    def "FR7: render writes the addon script and the allowlist into the config dir"() {
        when:
        EgressGuardConfig.render(tempDir.resolve('cfg'), ['registry.example.com'])

        then: 'both files exist under the (created) config dir'
        def script = tempDir.resolve('cfg').resolve('guard.py')
        def allowlist = tempDir.resolve('cfg').resolve('allowlist.json')
        Files.exists(script)
        Files.exists(allowlist)

        and: 'the script is the non-intercepting default-deny addon'
        def source = Files.readString(script)
        source.contains('ignore_connection = True')
        source == GuardAddon.SCRIPT
        source.contains('def http_connect')
        source.contains('def request')

        and: 'records go to standard error only, and no marker prefix survives (FR1 of fix-egress-denial-channel)'
        source.contains('sys.stderr.write(')
        !source.contains('print(')
        !source.contains('GNOMISH-EGRESS-DENY')

        and: 'the allowlist file carries the rendered entries'
        Files.readString(allowlist) == '["registry.example.com"]'
    }

    def "FR7: render is idempotent and overwrites stale content"() {
        given: 'a previous render with a different allowlist'
        def dir = tempDir.resolve('cfg')
        EgressGuardConfig.render(dir, ['old.example.com'])

        when:
        EgressGuardConfig.render(dir, ['new.example.com'])

        then:
        Files.readString(dir.resolve('allowlist.json')) == '["new.example.com"]'
    }

    def "FR7: allowlist entries render lower-cased, in operator order"() {
        expect:
        EgressGuardConfig.allowlistJson([
            'Registry.Example.COM',
            '*.maven.org',
            '10.0.0.7'
        ]) ==
        '["registry.example.com","*.maven.org","10.0.0.7"]'
    }

    def "FR7: an empty allowlist renders as the empty array — default-deny with nothing allowed"() {
        expect:
        EgressGuardConfig.allowlistJson([]) == '[]'
    }

    // FR17 of migrate-verify-to-executor-contract: the guard renders the sandbox subset only, so a
    //     CIDR block or a class word — which the addon cannot match — is refused like a typo
    def "FR7, FR17: an entry outside the sandbox subset is rejected naming the entry"() {
        when:
        EgressGuardConfig.allowlistJson([entry])

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains("'${entry}'")

        where:
        entry << [
            '',
            '   ',
            'host with space',
            'host"quote',
            'host,comma',
            'a/b',
            'evil*.example.com',
            '10.0.0.0/8',
            'private',
            'loopback'
        ]
    }

    def "FR7: rendered config is readable by the guard container's non-root user whatever the umask"() {
        given: 'a config dir and stale files locked down to owner-only (a restrictive umask would do this)'
        def dir = tempDir.resolve('cfg')
        Files.createDirectories(dir)
        Files.writeString(dir.resolve('guard.py'), 'stale')
        Files.writeString(dir.resolve('allowlist.json'), 'stale')
        Files.writeString(dir.resolve('settings.json'), 'stale')
        [
            dir,
            dir.resolve('guard.py'),
            dir.resolve('allowlist.json'),
            dir.resolve('settings.json')
        ].each {
            Files.setPosixFilePermissions(it, PosixFilePermissions.fromString(it == dir ? 'rwx------' : 'rw-------'))
        }

        when:
        EgressGuardConfig.render(dir, ['registry.example.com'])

        then: 'the dir is traversable and every file readable by others (FR5, FR8: settings.json too)'
        Files.getPosixFilePermissions(dir).containsAll([
            PosixFilePermission.OTHERS_READ,
            PosixFilePermission.OTHERS_EXECUTE
        ])
        Files.getPosixFilePermissions(dir.resolve('guard.py')).contains(PosixFilePermission.OTHERS_READ)
        Files.getPosixFilePermissions(dir.resolve('allowlist.json')).contains(PosixFilePermission.OTHERS_READ)
        Files.getPosixFilePermissions(dir.resolve('settings.json')).contains(PosixFilePermission.OTHERS_READ)
    }

    // FR5, FR8 of fix-egress-denial-channel (design D9): the addon's two parameters are rendered
    //     by Java from the constants the probes use, so no second spelling lives in the Python text
    def "FR5, FR8: render writes settings.json with the probe host and the denial cap the probes use"() {
        when:
        EgressGuardConfig.render(tempDir.resolve('cfg'), ['registry.example.com'])

        then: 'the settings file sits beside the allowlist'
        def settings = tempDir.resolve('cfg').resolve(EgressGuardConfig.SETTINGS_FILE)
        EgressGuardConfig.SETTINGS_FILE == 'settings.json'
        Files.exists(settings)

        and: 'it is one JSON object carrying exactly the two parameters, equal to the probes\' constants'
        def parsed = new ObjectMapper().readValue(Files.readString(settings), Map)
        parsed == [probeHost: EgressSelfCheckProbes.DENIED_PROBE_HOST, denialCap: EgressGuardConfig.DENIAL_CAP]
        parsed.probeHost == 'selfcheck-denied.gnomish.invalid'
        parsed.denialCap == 200
    }

    def "FR5, FR8: the settings are re-rendered over stale content"() {
        given:
        def dir = tempDir.resolve('cfg')
        Files.createDirectories(dir)
        Files.writeString(dir.resolve('settings.json'), '{"probeHost":"stale.example.com","denialCap":1}')

        when:
        EgressGuardConfig.render(dir, [])

        then:
        Files.readString(dir.resolve('settings.json')) == EgressGuardConfig.settingsJson()
    }
}
