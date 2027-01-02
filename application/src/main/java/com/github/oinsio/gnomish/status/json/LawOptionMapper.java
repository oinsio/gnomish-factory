package com.github.oinsio.gnomish.status.json;

import com.github.oinsio.gnomish.domain.engine.ConsultOptions;
import com.github.oinsio.gnomish.untrustedtext.UntrustedExit;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The two arrays the status document writes a decision request's options as: the gnome's texts, and
 * the options the law added with their signals. A list with no option of the law writes no second
 * array, so such a request keeps its bytes (design D16, NFR-R3 of add-signal-transitions). One owner
 * for the round's stop and the last escalation.
 *
 * <p>Implements FR9, UX3 of add-signal-transitions.
 */
@UntrustedExit
final class LawOptionMapper {

    private LawOptionMapper() {}

    static List<String> gnomeTexts(ConsultOptions options) {
        return options.gnome().stream().map(UntrustedText::raw).toList();
    }

    static @Nullable List<LawOptionDto> toDtos(ConsultOptions options) {
        if (options.law().isEmpty()) {
            return null;
        }
        return options.law().stream()
                .map(option ->
                        new LawOptionDto(option.wording().raw(), option.signal().name()))
                .toList();
    }
}
