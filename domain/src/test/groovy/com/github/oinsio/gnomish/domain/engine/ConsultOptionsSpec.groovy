package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.PipelineValidator
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule
import com.github.oinsio.gnomish.untrustedtext.Provenance
import com.github.oinsio.gnomish.untrustedtext.UntrustedText

/**
 * The options of a decision request, each with its origin (FR9, NFR-S1 of add-signal-transitions;
 * design D8, D16): the gnome's own followed by the option of every rule the stage lets an arbiter
 * follow, each option the law's exactly once.
 */
class ConsultOptionsSpec extends DecisionTransitionSpecBase {

    static final ConsultOptions ASKED = ConsultOptions.ofGnome([
        UntrustedText.agent('keep it'),
        UntrustedText.agent('remove it')
    ])

    static StageDefinition ruled(TransitionRule... rules) {
        def plain = stage('implement')
        new StageDefinition(plain.name(), plain.purpose(), plain.inputs(), plain.outputs(), plain.executor(), plain.instructionsRef(),
                plain.verify(), plain.limits(), plain.advancement(), plain.allowsProtected(), plain.decisions(), rules.toList(), Optional.empty())
    }

    static TransitionRule rule(String signal, String option, SignalSource... sources) {
        new TransitionRule(new Signal(signal), 'plan', sources as Set, OptionalInt.empty(), Optional.ofNullable(option))
    }

    static ConsultOption.Law law(String text, String signal) {
        new ConsultOption.Law(UntrustedText.manifest(text), new Signal(signal))
    }

    def "FR9: the list is the gnome's options, then the option of every rule an arbiter may follow, in the rules' order"() {
        when:
        def offered = ASKED.offeredAt(ruled(
                        rule('plan-invalid', 'return the plan', SignalSource.ARBITER, SignalSource.HUMAN),
                        rule('needs-human', null, SignalSource.HUMAN),
                        rule('split-task', 'split the task', SignalSource.ARBITER)))

        then:
        offered.gnome() == ASKED.gnome()
        offered.law() == [
            law('return the plan', 'plan-invalid'),
            law('split the task', 'split-task')
        ]
        offered.all() == [
            new ConsultOption.Gnome(UntrustedText.agent('keep it')),
            new ConsultOption.Gnome(UntrustedText.agent('remove it')),
            law('return the plan', 'plan-invalid'),
            law('split the task', 'split-task')
        ]
    }

    def "NFR-S1: the gnome's text stays the gnome's and the law's is the manifest's"() {
        expect:
        ASKED.offeredAt(ruled(rule('plan-invalid', 'return the plan', SignalSource.ARBITER))).all()*.wording()*.provenance() == [
            Provenance.AGENT,
            Provenance.AGENT,
            Provenance.MANIFEST
        ]
    }

    def "FR9: a stage whose rules offer the arbiter nothing leaves the gnome's options alone: #what"() {
        expect:
        ASKED.offeredAt(stage) == ASKED

        where:
        what | stage
        'no rule' | ruled()
        'an option on a rule the arbiter may not follow' | ruled(rule('plan-invalid', 'return the plan', SignalSource.HUMAN))
        'a rule of the stage and a human' | ruled(rule('plan-invalid', null, SignalSource.STAGE, SignalSource.HUMAN))
    }

    // An option an executor never offered does not become an offer because a rule that lists the arbiter lost its text.
    def "a rule that lists the arbiter and carries no option offers nothing"() {
        expect:
        ASKED.offeredAt(ruled(rule('plan-invalid', null, SignalSource.ARBITER))) == ASKED
    }

    def "FR9: a gnome's option that reads as the law's stands in the list once, as the law's"() {
        given: 'the same text on the console, one of the two with a control character'
        def asked = ConsultOptions.ofGnome([
            UntrustedText.agent('keep it'),
            UntrustedText.agent('return the\u0007 plan')
        ])

        expect:
        asked.offeredAt(ruled(rule('plan-invalid', UntrustedText.agent('return the\u0007 plan').forConsole(), SignalSource.ARBITER))).all()*.getClass() == [
            ConsultOption.Gnome,
            ConsultOption.Law
        ]
    }

    // D8 as amended during task 7.2: a request needs two options, so the repeats stay when nothing else would
    def "FR9: a gnome whose every option repeats one rule's option keeps its repeats, and the choice still names the law's"() {
        given:
        def repeated = UntrustedText.agent('return the plan')
        def stage = ruled(rule('plan-invalid', 'return the plan', SignalSource.ARBITER))
        def offered = ConsultOptions.ofGnome([repeated, repeated]).offeredAt(stage)

        expect:
        offered.gnome() == [repeated, repeated]
        offered.law() == [
            law('return the plan', 'plan-invalid')
        ]
        offered.choiceOf(UntrustedText.subprocess('return the plan')) == named(law('return the plan', 'plan-invalid'))
        offered.offeredAt(stage) == offered

        and: 'with an option of its own beside the repeat, the repeat is dropped'
        ConsultOptions.ofGnome([
            repeated,
            UntrustedText.agent('keep it')
        ]).offeredAt(stage).gnome() == [
            UntrustedText.agent('keep it')
        ]
    }

    static ConsultOptions.Choice named(ConsultOption option) {
        new ConsultOptions.Choice.Named(option)
    }

    // D8, D16: the one place that says which option a chosen text names, the law's options first
    def "FR9, NFR-S1: a choice of '#chosen' among the gnome's #gnome and the law's #laws is #choice"() {
        expect:
        new ConsultOptions(gnome.collect {
            UntrustedText.agent(it)
        }, laws).choiceOf(UntrustedText.subprocess(chosen)) == choice

        where:
        chosen | gnome | laws || choice
        'a' | ['a', 'b'] | [] || named(new ConsultOption.Gnome(UntrustedText.agent('a')))
        'a' | ['a', 'a', 'b'] | [] || named(new ConsultOption.Gnome(UntrustedText.agent('a')))
        'b' | ['a'] | [law('b', 'replan')] || named(law('b', 'replan'))
        'a' | ['a', 'b'] | [law('a', 'replan')] || named(law('a', 'replan'))
        'a' | ['a'] | [law('b', 'replan')] || named(new ConsultOption.Gnome(UntrustedText.agent('a')))
        'c' | ['a'] | [law('b', 'replan')] || new ConsultOptions.Choice.NotOffered()
        'replan' | ['a'] | [law('b', 'replan')] || new ConsultOptions.Choice.NotOffered()
        'A' | ['a'] | [] || new ConsultOptions.Choice.NotOffered()
        'a' | [] | [] || new ConsultOptions.Choice.NotOffered()
        'a' | ['b'] | [
            law('a', 'replan'),
            law('a', 'split')
        ] || new ConsultOptions.Choice.Ambiguous()
        'a' | ['b'] | [
            law('a', 'replan'),
            law('a', 'replan')
        ] || named(law('a', 'replan'))
    }

    def "FR9: a choice is compared in the console form, and the option keeps its own text"() {
        given:
        def bell = UntrustedText.agent('ring\u0007')
        def options = ConsultOptions.ofGnome([
            bell,
            UntrustedText.agent('quiet')
        ])

        expect:
        (options.choiceOf(UntrustedText.subprocess(bell.forConsole())) as ConsultOptions.Choice.Named).option().wording().is(bell)

        and: 'two different texts with one console form are two options'
        ConsultOptions.ofGnome([
            bell,
            UntrustedText.agent(bell.forConsole())
        ]).choiceOf(bell) == new ConsultOptions.Choice.Ambiguous()
    }

    // D8: the load rule and the choice compare two texts alike, so a law that loads names one signal per text
    def "FR1, FR9: two rules offering '#first' and '#second' are refused at load exactly when a choice of the second is ambiguous"() {
        given:
        def stage = ruled(rule('replan', first, SignalSource.ARBITER), rule('split-task', second, SignalSource.ARBITER))
        def refusals = PipelineValidator.validate(new PipelineDefinition('1', stage.limits(), [stage]))*.where()

        expect:
        refusals.contains('on.split-task.option') == ambiguous
        (ASKED.offeredAt(stage).choiceOf(UntrustedText.subprocess(second)) instanceof ConsultOptions.Choice.Ambiguous) == ambiguous

        where:
        first | second || ambiguous
        'again' | 'again' || true
        'again\u0007' | UntrustedText.manifest('again\u0007').forConsole() || true
        'again' | 'Again' || false
        'again' | 'again ' || false
    }

    def "a list offered again at the same stage is the same list"() {
        given:
        def stage = ruled(rule('plan-invalid', 'return the plan', SignalSource.ARBITER))
        def once = ASKED.offeredAt(stage)

        expect:
        once.offeredAt(stage) == once
    }

    def "a list is compared by the gnome's options and the law's"() {
        given:
        def option = law('return the plan', 'plan-invalid')
        def list = new ConsultOptions(ASKED.gnome(), [option])

        expect:
        list == new ConsultOptions(ASKED.gnome(), [option])
        list.hashCode() == new ConsultOptions(ASKED.gnome(), [option]).hashCode()
        list != ASKED
        list != new ConsultOptions([], [option])
        !list.equals('a string')
        [
            ASKED,
            new ConsultOptions([], [option]),
            list
        ]*.hashCode().toSet().size() == 3
        list.toString() == "ConsultOptions[gnome=${ASKED.gnome()}, law=[${option}]]".toString()
    }

    def "a list is not changed through the lists it was built from or hands out"() {
        given:
        def source = [UntrustedText.agent('a')]
        def list = ConsultOptions.ofGnome(source)

        when:
        source << UntrustedText.agent('b')

        then:
        list.gnome().size() == 1

        when:
        list.gnome().add(UntrustedText.agent('b'))

        then:
        thrown(UnsupportedOperationException)
    }
}
