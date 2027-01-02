package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Specification

/**
 * Design D16, D23 of add-signal-transitions, the single-owner row {@code StageSignals.of(stage,
 * SignalSource.STAGE)}: which signals a stage may give is asked in four places only. {@code
 * OfferedSignals} asks for the list a {@code transform} request carries, and {@code SignalAdmission}
 * judges the answer. The two judges of D24 ask which rules need an executor that can give a signal:
 * {@code StageSignalExecutorRule} for the {@code command} built-in at load, and {@code
 * DescribeAgreement} for a program at its describe. Every other reader (the answer schema, the answer instruction, a program) takes
 * the list from the request, so each builder of a stage round's request is asserted to fill it from
 * the one source, never with a list of its own.
 *
 * <p>The scan covers every production source, comments stripped, and asserts it reached each file it
 * names. FR5, NFR-S1 of add-signal-transitions; implementation.md, items 3 and 4.
 */
class StageSignalsOwnerSpec extends Specification {

    private static final String AGENT = 'adapters/agent/src/main/java/com/github/oinsio/gnomish/adapter/agent/'

    /** Any spelling of the class besides an import: a call, or a method reference. */
    static final String LAW_LIST = /(?<![\w.])StageSignals\s*(\.|::)/

    static final List<String> ASKERS = [
        AGENT + 'OfferedSignals.java',
        'application/src/main/java/com/github/oinsio/gnomish/app/describe/DescribeAgreement.java',
        'domain/src/main/java/com/github/oinsio/gnomish/domain/engine/SignalAdmission.java',
        'domain/src/main/java/com/github/oinsio/gnomish/domain/pipeline/StageSignalExecutorRule.java',
    ]

    /** The builders of a stage round's {@code transform} request (TransformInstructionsOwnerSpec keeps the set). */
    static final List<String> BUILDERS = [
        AGENT + 'command/CommandExecutorFactory.java',
        AGENT + 'program/ProgramRequests.java',
        AGENT + 'runner/AgentStageRounds.java',
    ]

    private static Map<String, String> productionCode() {
        def sources = RepoSourceTree.productionSources()
        assert sources.size() >= RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        sources.collectEntries {
            [(RepoSourceTree.relative(it)): RepoSourceTree.code(it)]
        }
    }

    private static List<String> namers(String pattern) {
        productionCode().findAll { path, text ->
            text =~ pattern
        }.keySet().sort()
    }

    def "NFR-S1, D16: the law's list of a stage's signals is asked by the request's source, the admission and the two capability judges only"() {
        expect:
        namers(LAW_LIST) == ASKERS.sort(false)
        namers(/import\s+static\s+[\w.]*StageSignals\s*\./) == []
    }

    def "FR5, D23: exactly the builders of a stage round's transform request take the offered names"() {
        expect:
        namers(/\bOfferedSignals\s*\.\s*of\s*\(/) == BUILDERS.sort(false)
    }

    def "the detector bites a seeded call and leaves a comment and an import alone: #source"() {
        expect:
        (RepoSourceTree.stripComments(source) =~ LAW_LIST).find() == found

        where:
        source | found
        'var may = StageSignals.of(stage, SignalSource.STAGE);' | true
        'StageSignals::of' | true
        '// StageSignals.of(stage, SignalSource.STAGE)' | false
        'import com.github.oinsio.gnomish.domain.pipeline.StageSignals;' | false
        'OfferedSignals.of(stage)' | false
    }
}
