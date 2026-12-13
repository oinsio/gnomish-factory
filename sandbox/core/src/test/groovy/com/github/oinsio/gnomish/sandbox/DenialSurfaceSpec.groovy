package com.github.oinsio.gnomish.sandbox

import spock.lang.Specification

/**
 * The port's denial surface (FR3 of fix-denial-attribution-durability; FR10 of
 * fix-egress-denial-channel): an environment without a denial source reads nothing
 * rather than failing, and the port carries denial findings only — no read position.
 */
class DenialSurfaceSpec extends Specification {

    /** A guardless environment: every denial method is left at the port's default. */
    static class GuardlessEnvironment implements TaskExecutionEnvironment {

        @Override
        void materialize(String branch, String commitPin) {
            throw new UnsupportedOperationException()
        }

        @Override
        ExecHandle exec(ExecCommand command) {
            throw new UnsupportedOperationException()
        }

        @Override
        void putFile(String path, byte[] content) {
            throw new UnsupportedOperationException()
        }

        @Override
        LawDir sealTree(SealedTree tree) {
            throw new UnsupportedOperationException()
        }

        @Override
        Optional<byte[]> readFile(String path, long sizeCap) {
            throw new UnsupportedOperationException()
        }

        @Override
        void harvest() {
            throw new UnsupportedOperationException()
        }

        @Override
        void stop() {
            throw new UnsupportedOperationException()
        }

        @Override
        void dispose() {
            throw new UnsupportedOperationException()
        }

        @Override
        String scratchRoot() {
            throw new UnsupportedOperationException()
        }

        @Override
        CapabilityPassport passport() {
            throw new UnsupportedOperationException()
        }
    }

    // Scenario: sandbox/execution-environment / Guard-less environment reports no denials
    def "FR3: an environment with no denial source reads nothing"() {
        given:
        def environment = new GuardlessEnvironment()

        expect:
        environment.readDenials() == []
    }

    // FR10 of fix-egress-denial-channel (D11): the port reads denial findings only; no operation
    //     returns a read position beside them and none accepts one
    // Scenario: sandbox/execution-environment / The port carries no read position
    def "FR10: the port offers no operation that returns or accepts a denial read position"() {
        given: 'every method the port declares, with the types it returns and takes'
        def methods = TaskExecutionEnvironment.declaredMethods.findAll {
            !it.synthetic
        }
        def mentionsPosition = { String text ->
            text =~ /(?i)cursor|position|restor/
        }

        expect: 'no method is named for a read position'
        methods.every { !mentionsPosition(it.name) }

        and: 'no method returns or accepts a type that names one, generics included'
        methods.every { m ->
            !mentionsPosition(m.genericReturnType.typeName)
            && m.genericParameterTypes.every {
                !mentionsPosition(it.typeName)
            }
        }

        and: 'the denial read hands back the findings alone'
        def read = TaskExecutionEnvironment.getDeclaredMethod('readDenials')
        read.returnType == List
        read.genericReturnType.typeName == 'java.util.List<com.github.oinsio.gnomish.domain.engine.Denial>'
        read.parameterCount == 0
    }
}
