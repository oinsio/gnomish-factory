package com.github.oinsio.gnomish.adapter.git.state;

import com.github.oinsio.gnomish.domain.engine.DenialIdentity;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * The identities of the denials a branch tip already records — across {@code state.json}'s
 * attempts, {@code task.json}'s {@code cannotExecute} escalation (FR7 of
 * fix-denial-attribution-durability) and {@code task.json}'s interrupted-round denials (FR16 of
 * fix-egress-denial-channel, design D16), so a kept guard whose denials the denials commit already
 * recorded merges to nothing on the next settlement.
 *
 * <p>What the read of a kept guard merges against at resume (design D10, D13 of
 * fix-egress-denial-channel): that guard is read from its beginning, and these identities turn
 * what would be a duplicated report into a clean merge.
 *
 * <p>Entries with no identity — documents written before the field existed, and loss markers —
 * contribute nothing, so they keep the pre-change behaviour of being re-read and re-attached.
 *
 * <p>Implements FR7 of fix-denial-attribution-durability; FR16 of fix-egress-denial-channel.
 */
public final class RecordedDenialIdentities {

    private RecordedDenialIdentities() {}

    /**
     * Every denial identity the two envelopes of one tip record.
     *
     * @param state the tip's {@code state.json}, or {@code null} when it carries none
     * @param task the tip's {@code task.json}, or {@code null} when it carries none
     * @return the recorded identities; never null, possibly empty
     */
    public static Set<DenialIdentity> of(@Nullable StateJsonDto state, @Nullable TaskJsonDto task) {
        Set<DenialIdentity> identities = new LinkedHashSet<>();
        if (state != null) {
            state.attempts().forEach(attempt -> collect(attempt.denials(), identities));
        }
        if (task != null) {
            if (task.lastEscalation() instanceof EscalationReportDto.CannotExecute escalation) {
                collect(escalation.denials(), identities);
            }
            collect(task.interruptedRoundDenials(), identities);
        }
        return Set.copyOf(identities);
    }

    private static void collect(List<StateDenialDto> denials, Set<DenialIdentity> into) {
        for (StateDenialDto denial : denials) {
            // Through the envelope's own mapper (StateDenialMapper), so this set is built from
            // exactly the identity conversion the records themselves are read with.
            DenialIdentity identity = StateDenialMapper.fromIdentity(denial.identity());
            if (identity != null) {
                into.add(identity);
            }
        }
    }
}
