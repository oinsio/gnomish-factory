package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Specification

/**
 * FR5, design D3 of fix-untruthful-operator-reports (as amended 2026-12-15): the logging context
 * is written for the log's readers and read by nobody else. A value a component needs reaches it
 * as a value; a read of the MDC fails nothing when the key is absent — it finds no entry, and a
 * decision made on it is wrong with a green build. Task 3.6 keyed the bare {@code take}'s summary
 * by {@code MDC.get} of the task id {@code BareTakeClaimWalk} had put there; the claimed ref now
 * travels back beside the result ({@code BareTakeResult}), and this gate keeps the read from coming
 * back there or anywhere else.
 *
 * <p>The scan covers every module's {@code src/main}, comments stripped, and asserts it reached the
 * whole production tree and the two files of the bare take's claim and summary. Copying the context
 * whole onto another thread ({@code getCopyOfContextMap}, {@code MdcAwareThread}) is not a read of
 * a value and is not matched.
 */
class MdcReadBoundarySpec extends Specification {

    /** The files of the bare take's claim and summary, where the rejected read lived. */
    private static final List<String> MUST_REACH = [
        'application/src/main/java/com/github/oinsio/gnomish/app/TakeDispatcher.java',
        'application/src/main/java/com/github/oinsio/gnomish/app/BareTakeClaimWalk.java',
    ]

    // FR5, D3 as amended: no production source reads a value out of the logging context
    def "FR5: no production source calls MDC.get("() {
        given: 'every production source of the build, comments stripped'
        def sources = RepoSourceTree.productionSources()
        def reading = sources.findAll {
            readsMdc(RepoSourceTree.code(it))
        }
        .collect { RepoSourceTree.relative(it) }
        .sort()

        expect: 'the scan reached the whole production tree and the files of the bare take'
        sources.size() >= RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        def scanned = sources.collect { RepoSourceTree.relative(it) } as Set
        MUST_REACH.findAll { !scanned.contains(it) }.isEmpty()

        and: 'no file reads the MDC'
        reading == []
    }

    // The detector is the gate: over a clean tree it never fires, so a seeded read must be found and
    //     a comment naming the old way, or a copy of the whole context, must not be.
    def "the detector finds a seeded MDC read and leaves the rest alone: #shape"() {
        expect:
        readsMdc(source) == detected

        where:
        shape | source || detected
        'the rejected read' | 'summarize(Objects.requireNonNullElse(MDC.get(wiring.taskIdMdcKey()), ""), result, startedNanos);' || true
        'a read into a local' | 'String id = MDC.get("taskId");' || true
        'a write' | 'MDC.put(taskIdMdcKey, candidate.ref().id());' || false
        'a copy of the whole context' | 'Map<String, String> context = MDC.getCopyOfContextMap();' || false
        'a javadoc mention' | ' * used to read {@code MDC.get(key)} here' || false
        'a trailing comment' | 'emit(bare.summary(summaries, wall)); // not MDC.get(key)' || false
    }

    private static boolean readsMdc(String source) {
        source.readLines().any {
            RepoSourceTree.codeOnly(it).contains('MDC.get(')
        }
    }
}
