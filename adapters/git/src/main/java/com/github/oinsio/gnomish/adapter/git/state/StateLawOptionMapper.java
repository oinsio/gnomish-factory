package com.github.oinsio.gnomish.adapter.git.state;

import com.github.oinsio.gnomish.domain.engine.ConsultOption;
import com.github.oinsio.gnomish.domain.engine.ConsultOptions;
import com.github.oinsio.gnomish.untrustedtext.UntrustedExit;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The one mapping between a decision request's {@link ConsultOptions} and the two arrays every branch
 * document writes it as, both ways: {@code options}, the gnome's texts as before, and {@code
 * lawOptions}, the options the law added with their signals ({@link StateLawOptionDto}). A list with
 * no option of the law writes no {@code lawOptions}, so such a request keeps its bytes, and a document
 * without the field reads as the gnome's options alone (design D16, NFR-R3 of add-signal-transitions).
 *
 * <p>An {@link UntrustedExit} as {@link StateStopMapper} is: it writes the option texts verbatim into
 * the branch document and re-mints each one as branch text on the way back.
 *
 * <p>Implements FR9, NFR-R1, NFR-R3 of add-signal-transitions.
 */
@UntrustedExit
final class StateLawOptionMapper {

    private StateLawOptionMapper() {}

    /** The gnome's texts, as the {@code options} array carries them. */
    static List<String> gnomeTexts(ConsultOptions options) {
        return options.gnome().stream().map(UntrustedText::raw).toList();
    }

    /** The law's options as the {@code lawOptions} array carries them, or null when there is none. */
    static @Nullable List<StateLawOptionDto> toDtos(ConsultOptions options) {
        if (options.law().isEmpty()) {
            return null;
        }
        return options.law().stream()
                .map(option -> new StateLawOptionDto(
                        option.wording().raw(), option.signal().name()))
                .toList();
    }

    /**
     * The list the two arrays record.
     *
     * @param gnome the {@code options} array; never null
     * @param law the {@code lawOptions} array, or {@code null} when the document has none
     * @param file the name of the file the arrays were read from, named in a refusal
     * @param holder where the request sits in the document, named in a refusal
     * @return the options with their origins; never null
     * @throws MalformedStateFileException if an entry of {@code law} lacks a field or its signal is
     *     not a signal name
     */
    static ConsultOptions fromDtos(
            List<String> gnome, @Nullable List<StateLawOptionDto> law, String file, String holder) {
        var options = new ArrayList<ConsultOption.Law>();
        List<StateLawOptionDto> recorded = law == null ? List.of() : law;
        for (int i = 0; i < recorded.size(); i++) {
            String field = holder + ".lawOptions[" + i + "]";
            StateLawOptionDto dto = recorded.get(i);
            options.add(new ConsultOption.Law(
                    UntrustedText.branchDocument(StateVisitMapper.present(dto.text(), file, field + ".text")),
                    StateVisitMapper.signal(dto.signal(), file, field + ".signal")));
        }
        return new ConsultOptions(
                gnome.stream().map(UntrustedText::branchDocument).toList(), options);
    }
}
