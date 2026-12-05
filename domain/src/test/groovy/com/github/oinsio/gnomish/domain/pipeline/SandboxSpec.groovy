package com.github.oinsio.gnomish.domain.pipeline

import spock.lang.Specification

/**
 * Sandbox: the immutable, inert model of a stage's Mechanism sandbox
 * declarations (add-sandbox-core FR12) — the needs; the former `requiresFresh` knob is removed
 * (FR10 of harden-verification-integrity). The needs list is order-preserving and
 * defensively copied; no reconciliation happens here (that is task group 3).
 * A repo-declared binding never reaches this record — it is refused at the
 * adapter's structural tier (FR14), so no "requested binding" field exists.
 * FR12: sandbox declarations are carried as typed, inert data.
 */
class SandboxSpec extends Specification {

    // FR12: a sandbox exposes its needs in declaration order
    def "a sandbox exposes its needs in declaration order"() {
        when: 'a sandbox is modeled with needs'
        def sandbox = new Sandbox(['docker-inside', 'gpu'])

        then: 'the record exposes exactly the needs, in order'
        sandbox.needs() == ['docker-inside', 'gpu']
    }

    // FR12: the empty declaration has no needs
    def "none() is the empty declaration with no needs"() {
        expect:
        Sandbox.none().needs() == []
    }

    // FR12: the model is immutable — defensive copy isolates from the source list
    def "a sandbox is isolated from later mutation of the source needs"() {
        given: 'a mutable source needs list'
        def source = ['docker-inside']

        when: 'the sandbox is created and the source list grows afterwards'
        def sandbox = new Sandbox(source)
        source << 'later-noise'

        then: 'the sandbox still holds only the original needs'
        sandbox.needs() == ['docker-inside']
    }

    // FR12: the exposed needs list itself cannot be mutated
    def "the exposed needs list is immutable"() {
        given: 'a sandbox with one need'
        def sandbox = new Sandbox(['docker-inside'])

        when: 'a caller tries to add into the exposed list'
        sandbox.needs() << 'intruder'

        then: 'the list rejects the mutation'
        thrown(UnsupportedOperationException)
    }

    // FR12: sandboxes are plain values — the Mechanism compares by content
    def "sandboxes with the same fields are equal values"() {
        expect: 'two independently constructed sandboxes with equal fields are equal'
        new Sandbox(['docker-inside']) == new Sandbox(['docker-inside'])
        Sandbox.none() == new Sandbox([])
    }
}
