package com.github.oinsio.gnomish.adapter.git.state;

import com.github.oinsio.gnomish.domain.engine.Denial;
import com.github.oinsio.gnomish.domain.engine.DenialIdentity;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The append of a {@code task.json}'s interrupted-round denials (FR16 of fix-egress-denial-channel,
 * design D16): each entry is held once by its identity, so a denial whose identity the list already
 * holds — or one the same offer repeats — is not appended again. An entry with no identity is kept,
 * as every reader of the denial shape keeps one ("unknown, keep", {@link StateDenialMapper}): no
 * identity means nothing can show it is already there.
 *
 * <p>The identities are compared through the envelope's own conversion ({@link
 * StateDenialMapper#fromIdentity}), exactly as {@link RecordedDenialIdentities} compares them.
 *
 * <p>Implements FR16 of fix-egress-denial-channel.
 */
public final class InterruptedRoundDenials {

    private InterruptedRoundDenials() {}

    /**
     * {@code document} with {@code offered} appended to its interrupted-round denials, every other
     * field as written.
     *
     * @param document the registered commit's {@code task.json}
     * @param offered the denials to record, in the order the guard held them
     * @return the document to commit, or empty when the offer adds no entry — the denials commit is
     *     then not written
     */
    public static Optional<TaskJsonDto> appended(TaskJsonDto document, List<Denial> offered) {
        Set<DenialIdentity> held = new HashSet<>();
        for (StateDenialDto entry : document.interruptedRoundDenials()) {
            DenialIdentity identity = StateDenialMapper.fromIdentity(entry.identity());
            if (identity != null) {
                held.add(identity);
            }
        }
        List<Denial> added = new ArrayList<>();
        for (Denial denial : offered) {
            DenialIdentity identity = denial.identity();
            if (identity == null || held.add(identity)) {
                added.add(denial);
            }
        }
        if (added.isEmpty()) {
            return Optional.empty();
        }
        List<StateDenialDto> list = new ArrayList<>(document.interruptedRoundDenials());
        list.addAll(StateDenialMapper.toDtos(added));
        return Optional.of(document.withInterruptedRoundDenials(list));
    }
}
