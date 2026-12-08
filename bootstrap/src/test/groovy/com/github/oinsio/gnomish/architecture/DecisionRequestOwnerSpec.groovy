package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Shared
import spock.lang.Specification

/**
 * Design D6 of add-decision-arbiter (FR3; the single-owner row "The engine's NeedsDecision
 * transition"): only a {@code DecisionNeeded} stop built from a valid {@code decision-request} answer
 * reaches the consult. The engine's request type, {@code ExecutionResult.DecisionRequest}, takes any
 * option list, so validity is not carried by the type: it holds because the one producer of a live
 * request is {@code ProgramCompletedAnswer}, from an {@code Answer.DecisionRequest} the contract's
 * read accepted (a question and at least two options), and the one producer of a live stop is the
 * classifier over that request. Everything else that builds a stop or a request rebuilds a recorded
 * one from the branch document ({@code StateStopMapper}).
 *
 * <p>A whole-tree text scan of the production Java, comments stripped, that asserts it reached every
 * listed file; so a second producer — a tolerant parse that turns text into a question — fails the
 * build rather than reaching a consult.
 *
 * <p>FR3 of add-decision-arbiter.
 */
class DecisionRequestOwnerSpec extends Specification {

    private static final String ENGINE = 'domain/src/main/java/com/github/oinsio/gnomish/domain/engine/'
    private static final String RESULT = ENGINE + 'ExecutionResult.java'
    private static final String CLASSIFIER = ENGINE + 'ExecutorOutcomeClassifier.java'
    private static final String COMPLETED_ANSWER =
    'adapters/agent/src/main/java/com/github/oinsio/gnomish/adapter/agent/program/ProgramCompletedAnswer.java'
    private static final String STATE_STOPS = 'adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git/state/StateStopMapper.java'

    @Shared
    List<File> sources = RepoSourceTree.productionSources()

    def "the scan reached the tree, and every listed file with it"() {
        expect:
        sources.size() >= RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        sources.collect {
            RepoSourceTree.relative(it)
        }.containsAll([
            RESULT,
            CLASSIFIER,
            COMPLETED_ANSWER,
            STATE_STOPS
        ])
    }

    def "FR3, D6: '#form' is spelled in production only by #owners"() {
        when:
        def spellers = sources.findAll {
            it.name.endsWith('.java') && RepoSourceTree.code(it).contains(form)
        }
        .collect { RepoSourceTree.relative(it) }
        .sort()

        then:
        spellers == owners.sort()

        where:
        form || owners
        // the engine's request is built by its one factory, and the factory's one caller maps a
        // decision request the contract's read accepted
        'new DecisionRequest(' || [RESULT]
        'new ExecutionResult.DecisionRequest(' || []
        'ExecutionResult.decisionNeeded(' || [COMPLETED_ANSWER]
        // a live stop is the classifier's; the state mapper rebuilds a recorded one
        'new Stop.DecisionNeeded(' || [CLASSIFIER, STATE_STOPS]
    }

    def "FR3, D6: the one caller of the engine's factory maps only a decision request the contract's read accepted"() {
        expect:
        RepoSourceTree.code(sources.find {
            RepoSourceTree.relative(it) == COMPLETED_ANSWER
        }).replaceAll(/\s+/, ' ').contains(
        'if (reading instanceof AnswerReading.Parsed(Answer.DecisionRequest request)) { '
        + 'return ExecutionResult.decisionNeeded(request.question(), request.options(),')
    }
}
