package com.github.oinsio.gnomish.sandbox

import com.github.oinsio.gnomish.domain.engine.port.DiskThresholds
import java.time.Duration
import spock.lang.Specification

/**
 * SandboxProperties: immutable typed configuration record for the container
 * adapter and egress guard knobs (design D2, D4, D7; FR3, FR7, FR9, FR10 of
 * add-sandbox-core). Validation is plain Java in the compact constructor,
 * mirroring ServePropertiesSpec — no Spring context needed here. {@code image}
 * is legitimately absent on a host-only install and stays null; every other knob
 * defaults when unset.
 *
 * FR3/FR7/FR9/FR10: the operator-owned sandbox knobs are carried, typed.
 */
class SandboxPropertiesSpec extends Specification {

    // FR3: image is optional — a host-only install sets none and it stays null
    def "image is null when unset and exposed unchanged when set"() {
        expect: 'unset image stays null (host-only install)'
        new SandboxProperties(null, null, null, null, null, false, null, null, null, null, null, null).image() == null

        and: 'a configured image is exposed unchanged'
        new SandboxProperties('ghcr.io/acme/box:1', null, null, null, null, false, null, null, null, null, null, null).image() == 'ghcr.io/acme/box:1'
    }

    // D2: runtime defaults to runc when unset
    def "runtime defaults to runc when unset"() {
        expect: 'the unset runtime resolves to the design D2 default'
        new SandboxProperties(null, null, null, null, null, false, null, null, null, null, null, null).runtime() == 'runc'
    }

    // D2: an explicit runtime overrides the default
    def "runtime of an explicit value is exposed unchanged"() {
        expect: 'the accessor returns exactly the configured runtime'
        new SandboxProperties(null, 'sysbox-runc', null, null, null, false, null, null, null, null, null, null).runtime() == 'sysbox-runc'
    }

    // D4: the guard image defaults to the pinned-major official mitmproxy image when unset
    def "guard image defaults to the pinned official image when unset"() {
        expect: 'the unset guard image resolves to the design D4 default'
        new SandboxProperties(null, null, null, null, null, false, null, null, null, null, null, null).guardImage() == 'mitmproxy/mitmproxy:12'
    }

    // D4: an explicit guard image (e.g. a private mirror) overrides the default
    def "guard image of an explicit value is exposed unchanged"() {
        expect: 'the accessor returns exactly the configured guard image'
        new SandboxProperties(null, null, 'mirror.local/mitmproxy:12', null, null, false, null, null, null, null, null, null).guardImage() ==
                'mirror.local/mitmproxy:12'
    }

    // D2/D4: a blank string knob is a configuration mistake, rejected with its property name
    def "blank #property value is rejected with the property name in the message"() {
        when: 'a properties record is built with a blank value for the knob'
        new SandboxProperties(null, runtime, guardImage, null, null, false, null, null, null, null, null, null)

        then: 'construction fails and the message names the property'
        def failure = thrown(IllegalArgumentException)
        failure.message.contains(property)

        where:
        property | runtime | guardImage
        'factory.sandbox.runtime' | '' | null
        'factory.sandbox.runtime' | '   ' | null
        'factory.sandbox.guard-image' | null | ''
        'factory.sandbox.guard-image' | null | '   '
    }

    // FR10: limits default to the documented set when unset
    def "limits default to the documented set when unset"() {
        expect: 'the unset limits component resolves to ResourceLimits.defaults()'
        new SandboxProperties(null, null, null, null, null, false, null, null, null, null, null, null).limits() == ResourceLimits.defaults()
    }

    // FR10: explicit limits are exposed unchanged
    def "explicit limits are exposed unchanged"() {
        given: 'an explicit limits set'
        def limits = new ResourceLimits('4', '8g', 1024L, '50g')

        expect: 'the accessor returns exactly that set'
        new SandboxProperties(null, null, null, limits, null, false, null, null, null, null, null, null).limits() == limits
    }

    // FR9: the env passthrough list defaults to empty when unset
    def "env passthrough defaults to empty when unset"() {
        expect: 'the unset passthrough list is empty'
        new SandboxProperties(null, null, null, null, null, false, null, null, null, null, null, null).envPassthrough() == []
    }

    // FR9: the list knob is defensively copied and exposed immutable
    def "#knob is defensively copied and exposed immutable"() {
        given: 'a mutable source list'
        def source = ['first']

        when: 'the properties are built and the source grows afterwards'
        def properties = build.call(source)
        source << 'later-noise'

        then: 'the exposed list holds only the original element'
        accessor.call(properties) == ['first']

        when: 'a caller tries to mutate the exposed list'
        accessor.call(properties) << 'intruder'

        then: 'the list rejects the mutation'
        thrown(UnsupportedOperationException)

        where:
        knob | build | accessor
        'envPassthrough' | {
            new SandboxProperties(null, null, null, null, it, false, null, null, null, null, null, null)
        } | {
            it.envPassthrough()
        }
    }

    // FR8 of add-serve-sandbox-lifecycle (design D5): the project-id override is optional — a
    // host relying on the derived origin-URL digest leaves it unset
    def "projectId is null when unset and exposed unchanged when set"() {
        expect: 'unset projectId stays null (ProjectIdentity then derives it)'
        new SandboxProperties(null, null, null, null, null, false, null, null, null, null, null, null).projectId() == null

        and: 'an explicit override is exposed unchanged'
        new SandboxProperties(null, null, null, null, null, false, 'acme-widgets', null, null, null, null, null).projectId() ==
                'acme-widgets'
    }

    // design D5: a blank override is a configuration mistake, rejected with its property name
    def "blank projectId is rejected with the property name in the message"() {
        when:
        new SandboxProperties(null, null, null, null, null, false, projectId, null, null, null, null, null)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('factory.sandbox.project-id')

        where:
        projectId << ['', '   ']
    }

    // add-serve-sandbox-lifecycle UX4: the three sweep-lifecycle thresholds default when unset
    def "sweep-lifecycle thresholds default when unset"() {
        given:
        def props = new SandboxProperties(null, null, null, null, null, false, null, null, null, null, null, null)

        expect:
        props.minimumAge() == Duration.ofMinutes(2)
        props.keptReapAge() == Duration.ofDays(7)
        props.manualRunningStopAge() == Duration.ofHours(24)
    }

    def "sweep-lifecycle thresholds of explicit values are exposed unchanged"() {
        given:
        def props = new SandboxProperties(null, null, null, null, null, false, null,
                Duration.ofMinutes(5), Duration.ofDays(3), Duration.ofHours(12), null, null)

        expect:
        props.minimumAge() == Duration.ofMinutes(5)
        props.keptReapAge() == Duration.ofDays(3)
        props.manualRunningStopAge() == Duration.ofHours(12)
    }

    def "a non-positive sweep-lifecycle threshold is rejected naming the property"() {
        when:
        new SandboxProperties(null, null, null, null, null, false, null, minimumAge, keptReapAge, manualAge, null, null)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains(expectedProperty)

        where:
        minimumAge | keptReapAge | manualAge | expectedProperty
        Duration.ZERO | null | null | 'factory.sandbox.minimum-age'
        Duration.ofMinutes(-1) | null | null | 'factory.sandbox.minimum-age'
        null | Duration.ZERO | null | 'factory.sandbox.kept-reap-age'
        null | Duration.ofDays(-1) | null | 'factory.sandbox.kept-reap-age'
        null | null | Duration.ZERO | 'factory.sandbox.manual-running-stop-age'
        null | null | Duration.ofHours(-1) | 'factory.sandbox.manual-running-stop-age'
    }

    // FR3/FR7/FR9/FR10: the properties type is an immutable record without setters
    def "the properties type is an immutable record without setter methods"() {
        expect: 'it is a Java record'
        SandboxProperties.isRecord()

        and: 'no public method follows the mutable setter convention'
        SandboxProperties.methods.every {
            !(it.name.startsWith('set') && it.parameterCount> 0)
        }
    }

    // FR14, design D17 of harden-verification-integrity: the runtime free-space thresholds are host
    // keys, defaulting to 10 % of bytes and 5 % of inodes free
    def "FR14: the runtime free-space thresholds default to 10 % of bytes and 5 % of inodes"() {
        expect:
        new SandboxProperties(null, null, null, null, null, false, null, null, null, null, null, null).diskThresholds() ==
                new DiskThresholds(10, 5)
        new SandboxProperties(null, null, null, null, null, false, null, null, null, null, 20, 0).diskThresholds() ==
                new DiskThresholds(20, 0)
    }

    def "FR14: a threshold outside 0 to 100 is refused naming the keys: #bytes, #inodes"() {
        when:
        new SandboxProperties(null, null, null, null, null, false, null, null, null, null, bytes, inodes)

        then:
        def refused = thrown(IllegalArgumentException)
        refused.message.contains('factory.sandbox.runtime-free-bytes-percent')
        refused.cause instanceof IllegalArgumentException

        where:
        bytes | inodes
        101 | null
        null | -1
    }
}
