package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.domain.engine.ConsultOption
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.ConsultOutcome
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.RecordedConsult
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Shared
import spock.lang.Specification

/**
 * The single-owner row "The consult's option list" of add-signal-transitions (design D8, D16; FR9,
 * NFR-S1): the options the law adds are read from the stage's rules in one place, {@code
 * ConsultOptions.offeredAt}, asked by one caller, {@code DecisionTransition}, before the consult.
 * Every other reader takes the typed list that call made, live or as the branch recorded it, so an
 * option of the law cannot appear in a park report, a prompt or a decision by a second route.
 *
 * <p>Which option a chosen text names is the list's own answer too, {@code ConsultOptions.choiceOf}: the
 * consult result mapping is its one caller, and no other code compares an option's text (design D8 as
 * amended during task 7.2).
 *
 * <p>A whole-tree text scan of the production Java, comments stripped, that asserts it reached every
 * listed file. The type keeps the rest: every carrier of a request takes a {@code ConsultOptions} and
 * no list of texts, which the last feature reads off the records themselves.
 */
class ConsultOptionOwnerSpec extends Specification {

    private static final String ENGINE = 'domain/src/main/java/com/github/oinsio/gnomish/domain/engine/'
    private static final String LIST = ENGINE + 'ConsultOptions.java'
    private static final String STATE = 'adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git/state/'
    private static final String LAW_WIRE = STATE + 'StateLawOptionMapper.java'
    private static final String CONSULT_WIRE = STATE + 'StateConsultMapper.java'
    private static final String STATUS = 'application/src/main/java/com/github/oinsio/gnomish/status/json/'
    private static final String AGENT = 'adapters/agent/src/main/java/com/github/oinsio/gnomish/adapter/agent/'
    private static final String LOADER = 'adapters/src/main/java/com/github/oinsio/gnomish/adapter/pipeline/'

    @Shared
    Map<String, String> code = RepoSourceTree.productionSources().findAll {
        it.name.endsWith('.java')
    }.collectEntries {
        [(RepoSourceTree.relative(it)): RepoSourceTree.code(it)]
    }

    private List<String> spellers(String pattern) {
        code.findAll { path, text ->
            text =~ pattern
        }.keySet().sort()
    }

    def "FR9, NFR-S1: #what is spelled in production only by its owners"() {
        expect: 'every listed file was reached and spells it, and no other file does'
        spellers(form) == owners.sort(false)

        where:
        what | form || owners
        // the loader maps the manifest's text into the rule and judges its presence, and the load rule refuses
        // a text two rules share; the list reads the rule
        'the read of a rule\'s option' | /\brule\w*\s*\.\s*option\s*\(\s*\)|TransitionRule\s*::\s*option\b/ || [
            LIST,
            'domain/src/main/java/com/github/oinsio/gnomish/domain/pipeline/ArbiterOptionRule.java',
            LOADER + 'StageDefinitionMapper.java',
            LOADER + 'StructuralValidation.java'
        ]
        // the wire readers rebuild what a round, a park or a decision recorded
        'the building of an option of the law' | /new\s+(ConsultOption\s*\.\s*)?Law\s*\(/ || [LIST, LAW_WIRE, CONSULT_WIRE]
        'the building of the list' | /new\s+ConsultOptions\s*\(/ || [LIST, LAW_WIRE]
        'a list of the gnome\'s options alone' | /ConsultOptions\s*(\.|::)\s*ofGnome\b/ || [
            ENGINE + 'ExecutorOutcomeClassifier.java'
        ]
        'the offer of the law\'s options at a stage' | /\.\s*offeredAt\s*\(/ || [
            ENGINE + 'DecisionTransition.java',
            ENGINE + 'Stop.java'
        ]
        'the question which option a chosen text names' | /\bchoiceOf\s*\(\s*select\b|::\s*choiceOf\b/ || [
            AGENT + 'program/ConsultResultMapping.java'
        ]
        // the writer puts an answer on the wire; the conformance kit judges the answer of a candidate executor
        // against the texts of the wire request it sent itself, which come from no gnome and no law
        'the read of an arbiter\'s chosen text' | /\bselect\s*\.\s*chosen\s*\(\s*\)/ || [
            AGENT + 'program/ConsultResultMapping.java',
            'bootstrap/src/main/java/com/github/oinsio/gnomish/app/conformance/CaseJudgement.java',
            'executor-contract/src/main/java/com/github/oinsio/gnomish/executorcontract/AnswerWriter.java'
        ]
        'a comparison of a text in its console form' | COMPARED || [LIST]
    }

    // D16: each consumer of the row reads the typed list the request carries
    def "FR9, D16: #consumer takes the typed list"() {
        expect:
        code[consumer] != null
        code[consumer] =~ read

        where:
        consumer | read
        ENGINE + 'DecisionTransition.java' | /asked\s*\.\s*offeredAt\(stage\)/
        ENGINE + 'DecisionBuilder.java' | /asked\s*\.\s*options\(\)/
        ENGINE + 'DecisionCapReached.java' | /request\s*\.\s*options\(\)/
        ENGINE + 'StopEscalation.java' | /Stop\.DecisionNeeded\(var question, var options, var consult\)/
        ENGINE + 'RecordedRuleCheck.java' | /DecisionBuilder\s*\.\s*chosenSignal\(asked\)/
        'application/src/main/java/com/github/oinsio/gnomish/app/DecisionNeededRender.java' | /asked\s*\.\s*options\(\)\s*\.\s*law\(\)/
        AGENT + 'program/ConsultResultMapping.java' | /request\s*\.\s*options\(\)\s*\.\s*choiceOf\(/
        AGENT + 'DecisionPromptBuilder.java' | /request\s*\.\s*options\(\)\s*\.\s*law\(\)/
        'adapters/src/main/java/com/github/oinsio/gnomish/adapter/briefing/BriefingSections.java' | /asked\s*\.\s*options\(\)\s*\.\s*all\(\)/
        'bootstrap/src/main/java/com/github/oinsio/gnomish/app/ConsultRound.java' | /request\s*\.\s*options\(\)\s*\.\s*all\(\)/
        STATE + 'StateStopMapper.java' | /StateLawOptionMapper\s*\.\s*toDtos\(decision\.options\(\)\)/
        STATE + 'TaskEscalationMapper.java' | /StateLawOptionMapper\s*\.\s*toDtos\(decisionNeeded\.options\(\)\)/
        STATE + 'TaskDecisionMapper.java' | /StateLawOptionMapper\s*\.\s*toDtos\(answers\.options\(\)\)/
        STATUS + 'AttemptMapper.java' | /LawOptionMapper\s*\.\s*toDtos\(decisionNeeded\.options\(\)\)/
        STATUS + 'EscalationMapper.java' | /LawOptionMapper\s*\.\s*toDtos\(decisionNeeded\.options\(\)\)/
    }

    // implementation.md, item 3: no carrier accepts a list of texts, so no origin can be lost on the way
    def "D16: #carrier.name carries its #component as #type.simpleName, in every constructor"() {
        expect:
        carrier.recordComponents.find { it.name == component }.type == type
        carrier.declaredConstructors.every { constructor ->
            type in constructor.parameterTypes
        }

        where:
        carrier | component | type
        Stop.DecisionNeeded | 'options' | ConsultOptions
        EscalationReport.DecisionNeeded | 'options' | ConsultOptions
        ConsultOutcome.Decided | 'chosen' | ConsultOption
        RecordedConsult.Decided | 'chosen' | ConsultOption
    }

    /** One text compared with another in the console form, either way round, or an option's text compared raw. */
    static final String COMPARED =
    /forConsole\s*\(\s*\)\s*\)?\s*\.\s*(equals|contentEquals|contains|matches|startsWith)\s*\(/ +
    /|\b(equals|contains)\s*\(\s*[\w.()]*forConsole\s*\(\s*\)/ +
    /|\bwording\s*\(\s*\)\s*(\.\s*raw\s*\(\s*\)\s*)?\.\s*equals\s*\(/

    def "the detector bites a seeded comparison of an option's text: #source"() {
        expect:
        (source =~ COMPARED).find() == found

        where:
        source | found
        'option.wording().forConsole().equals(chosen)' | true
        'chosen.equals(option.wording().forConsole())' | true
        'taken.contains(text.forConsole())' | true
        'option.wording().equals(select.chosen())' | true
        'option.wording().raw().equals(chosen)' | true
        'out.append(option.wording().forConsole())' | false
        'plane.field(option.wording())' | false
    }

    def "the detector bites a seeded read of a rule's option: #source"() {
        expect:
        (source =~ /\brule\w*\s*\.\s*option\s*\(\s*\)|TransitionRule\s*::\s*option\b/).find() == found

        where:
        source | found
        'stage.transitionRules().stream().map(rule -> rule.option())' | true
        'stage.transitionRules().stream().map(TransitionRule::option)' | true
        'select.option()' | false
    }
}
