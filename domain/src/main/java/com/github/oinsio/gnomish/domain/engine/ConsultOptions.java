package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.pipeline.SignalSource;
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * The options of one decision request, each with its origin (glossary "Consult option"; design D8,
 * D16 of add-signal-transitions): the gnome's own, in the gnome's order, followed by the law's, in
 * the order the stage declares its rules. The one list the consult offers, the asking round and the
 * decision record, and the park report shows.
 *
 * <p>{@link #offeredAt} is the one builder of the law's options. A stage whose rules offer the
 * arbiter nothing leaves the list as the gnome wrote it. A gnome's option that reads as a rule's
 * option does is dropped, because a choice of that text gives the rule's signal: the text stands in
 * the list once, as the law's. Two texts read the same when their console forms are equal, the form
 * the choice is compared in.
 *
 * <p>{@link #choiceOf} is the one place that says which option a chosen text names, and it looks among
 * the law's options first. So a text the gnome and the law both offer gives the rule's signal, also in
 * a list that had to keep the gnome's repeats.
 *
 * <p>A plain final class rather than a record, so its rules stay in the mutation gate
 * (hcoles/pitest#1285; the precedent is {@link TaskRun}). Compared by the two lists.
 *
 * <p>Implements FR9, NFR-S1 of add-signal-transitions.
 */
public final class ConsultOptions {

    private final List<UntrustedText> gnome;
    private final List<ConsultOption.Law> law;

    /**
     * @param gnome the texts the gnome offered, in its order; copied, possibly empty
     * @param law the options the law added, in the order the stage declares its rules; copied,
     *     possibly empty
     */
    public ConsultOptions(List<UntrustedText> gnome, List<ConsultOption.Law> law) {
        this.gnome = List.copyOf(gnome);
        this.law = List.copyOf(law);
    }

    /**
     * The options of a request as the gnome wrote it, before the law of its stage adds any.
     *
     * @param texts the gnome's own options, in its order; never null
     * @return the list, every option the gnome's; never null
     */
    public static ConsultOptions ofGnome(List<UntrustedText> texts) {
        return new ConsultOptions(texts, List.of());
    }

    /**
     * The list {@code stage}'s arbiter chooses from: these gnome's options, followed by the option of
     * every rule whose sources hold {@link SignalSource#ARBITER} (the class javadoc's rules).
     *
     * @param stage the stage whose round asked; never null
     * @return the offered list; never null
     */
    public ConsultOptions offeredAt(StageDefinition stage) {
        var added = stage.transitionRules().stream()
                .filter(rule -> rule.sources().contains(SignalSource.ARBITER))
                .flatMap(rule -> Stream.ofNullable(rule.option())
                        .map(option -> new ConsultOption.Law(UntrustedText.manifest(option), rule.signal())))
                .toList();
        var taken = added.stream().map(option -> option.wording().forConsole()).toList();
        var kept = gnome.stream()
                .filter(text -> !taken.contains(text.forConsole()))
                .toList();
        // When every option of the gnome repeats one rule's, dropping the repeats would leave one option,
        // and a request holds at least two. The repeats stay, and the choice still names the law's option.
        return new ConsultOptions(kept.size() + added.size() < 2 ? gnome : kept, added);
    }

    /** What a chosen text names in a list of options. */
    public sealed interface Choice {

        /**
         * One option of the list, with its origin and its own text.
         *
         * @param option the option; never null
         */
        record Named(ConsultOption option) implements Choice {}

        /** No option of the list reads as the text. */
        record NotOffered() implements Choice {}

        /** Different options of one origin read as the text, so it names none of them. */
        record Ambiguous() implements Choice {}
    }

    /**
     * Which option {@code chosen} names, both read in the console form: an option of the law, and only
     * when none reads so an option of the gnome. An option listed twice is one option.
     *
     * @param chosen the text of a choice; never null
     * @return the option it names, or why it names none; never null
     */
    public Choice choiceOf(UntrustedText chosen) {
        String text = chosen.forConsole();
        List<ConsultOption.Law> ofLaw = reading(text, law.stream());
        List<? extends ConsultOption> named =
                ofLaw.isEmpty() ? reading(text, gnome.stream().map(ConsultOption.Gnome::new)) : ofLaw;
        return switch (named.size()) {
            case 0 -> new Choice.NotOffered();
            case 1 -> new Choice.Named(named.getFirst());
            default -> new Choice.Ambiguous();
        };
    }

    /** The different options among {@code options} whose console form is {@code text}. */
    private static <T extends ConsultOption> List<T> reading(String text, Stream<T> options) {
        return options.filter(option -> option.wording().forConsole().equals(text))
                .distinct()
                .toList();
    }

    /** The texts the gnome offered, in its order; unmodifiable, possibly empty. */
    public List<UntrustedText> gnome() {
        return gnome;
    }

    /** The options the law added, in the order of the stage's rules; unmodifiable, possibly empty. */
    public List<ConsultOption.Law> law() {
        return law;
    }

    /** Every option with its origin: the gnome's, then the law's; unmodifiable, possibly empty. */
    public List<ConsultOption> all() {
        return Stream.<ConsultOption>concat(gnome.stream().map(ConsultOption.Gnome::new), law.stream())
                .toList();
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof ConsultOptions that && gnome.equals(that.gnome) && law.equals(that.law);
    }

    @Override
    public int hashCode() {
        return Objects.hash(gnome, law);
    }

    @Override
    public String toString() {
        return "ConsultOptions[gnome=" + gnome + ", law=" + law + "]";
    }
}
