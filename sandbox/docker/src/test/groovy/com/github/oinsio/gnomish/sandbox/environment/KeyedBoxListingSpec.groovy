package com.github.oinsio.gnomish.sandbox.environment

import spock.lang.Specification

/**
 * FR9 of harden-verification-integrity, task 2.1: the bridge by which the reattach, the key-scoped
 * keep and the key-scoped disposal find an existing box by its labels, now that no name can be
 * computed from a key. Task 2.3 deletes it with the reattach.
 */
class KeyedBoxListingSpec extends Specification {

    def docker = new RecordingDockerCli()
    def listing = new KeyedBoxListing(docker)

    static final List<String> LIST = DockerLifecycleCommands.listTaskObjects(ObjectKind.CONTAINER, 'k1-j')

    def "FR9: the listing selects one environment key's objects by the factory and task labels"() {
        expect:
        DockerLifecycleCommands.listTaskObjects(kind, 'k1') == head + [
            '--filter',
            'label=com.github.oinsio.gnomish.factory',
            '--filter',
            'label=com.github.oinsio.gnomish.task=k1',
            '--format',
            format,
        ]

        where:
        kind || head | format
        ObjectKind.CONTAINER || ['ps', '-a'] | '{{.Names}}'
        ObjectKind.VOLUME || ['volume', 'ls'] | '{{.Name}}'
        ObjectKind.NETWORK || ['network', 'ls'] | '{{.Name}}'
    }

    def "FR9: a surviving task container is found under the name its creation minted, with its state"() {
        given:
        docker.onRun = { List<String> args ->
            args == LIST ? DockerResult.of(0, 'gnomish-guard-k1-j-k0\n gnomish-box-k1-j-k0 \n', '')
            : DockerResult.of(0, 'false 2026-08-07T10:00:00Z false\n', '')
        }

        when:
        def found = listing.surviving('k1', ObjectRole.JUDGE)

        then:
        found.get().name() == new BoxName('k1', ObjectRole.JUDGE, 'k0')
        found.get().state().stdout().forLog().startsWith('false')
        docker.runs == [
            LIST,
            DockerCommands.inspectContainerState('gnomish-box-k1-j-k0')
        ]
    }

    def "FR9: a listed name that is not a box of this key and role is passed over"() {
        given:
        docker.onRun = { List<String> args ->
            args == LIST ? DockerResult.of(0, listed, '') : DockerResult.of(0, 'true', '')
        }

        expect:
        listing.surviving('k1', ObjectRole.JUDGE).isEmpty()
        docker.runs == [LIST]

        where:
        listed << [
            'gnomish-box-k1-j\n',
            'gnomish-box-k1-j-\n',
            'gnomish-box-k1-j-Bad\n',
            'gnomish-box-k2-j-k0\n',
            'gnomish-guard-k1-j-k0\n',
            'gnomish-box\n',
            ''
        ]
    }

    def "FR9: a listed container that no longer answers the inspect is no survivor"() {
        given:
        docker.onRun = { List<String> args ->
            args == LIST ? DockerResult.of(0, 'gnomish-box-k1-j-k0\n', '') : DockerResult.of(1, '', 'No such object')
        }

        expect:
        listing.surviving('k1', ObjectRole.JUDGE).isEmpty()
    }

    def "FR9: a refused listing lists nothing, and only factory-named objects are listed"() {
        given:
        docker.onRun = { List<String> args -> DockerResult.of(exit, out, '') }

        expect:
        listing.names(ObjectKind.CONTAINER, 'k1-j') == names

        where:
        exit | out || names
        1 | 'gnomish-box-k1-j-k0\n' || []
        0 | 'gnomish-box-a\ngnomish-guard-b\ngnomish-vol-c\ngnomish-net-d\nmine\n' || [
            'gnomish-box-a',
            'gnomish-guard-b',
            'gnomish-vol-c',
            'gnomish-net-d'
        ]
    }

    def "FR9: a runtime outage at the listing reaches the caller"() {
        given:
        docker.onRun = { List<String> args ->
            throw new DockerUnavailableException('down', null as Throwable)
        } as Closure<DockerResult>

        when:
        listing.surviving('k1', ObjectRole.JUDGE)

        then:
        thrown(DockerUnavailableException)
    }
}
