package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.adapter.git.state.RecordedDenialIdentities;
import com.github.oinsio.gnomish.adapter.git.state.StateJsonDto;
import com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper;
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonDto;
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper;
import com.github.oinsio.gnomish.domain.branch.BranchShape;
import com.github.oinsio.gnomish.domain.engine.DenialIdentity;
import com.github.oinsio.gnomish.logtext.LogText;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The identities of the denials a task already records — its branch tip's two envelopes (FR7 of
 * fix-denial-attribution-durability; FR12 of fix-egress-denial-channel, design D10, D13) and the
 * round records of its own history (FR17, design D20 of model-task-run-aggregate): what the read of
 * a kept guard merges against at resume, and the one owner of that answer. No read position is read: no document carries
 * one (FR10 of fix-egress-denial-channel), and a field an earlier contract wrote is ignored.
 *
 * <p>The tip is read through the branch-shape classifier of the {@code task-branch-contract}
 * capability, not through an ad-hoc file-presence check: identities are offered only for a shape
 * whose tip carries state, so an unsupported envelope version, a corrupt tip, or any other
 * quarantining shape yields none rather than identities parsed out of a document the factory has
 * already refused to trust.
 */
public final class TipRecordedDenials {

    private static final Logger log = LoggerFactory.getLogger(TipRecordedDenials.class);

    private final TipEnvelopeReader envelopes = new TipEnvelopeReader();

    /**
     * The identities of the denials the task already records: those {@code source}'s tip records,
     * and those a round record of any commit of {@code history} carries (design D20 of
     * model-task-run-aggregate). A return empties the round list, so after its commit the tip no
     * longer holds the parked round's records; the history still does.
     *
     * <p>The history is read only for a tip that carries state, and best-effort: a history that
     * cannot be listed, or whose read fails, leaves the identities of the tip, so a duplicate
     * reaches the record, never a silence.
     *
     * @param source the medium to read the tip through
     * @param history the task's own history, read only when the tip carries state
     * @return the identities recorded; never null, possibly empty
     */
    public Set<DenialIdentity> recorded(BranchTipSource source, TaskStateHistory history) {
        return switch (envelopes.read(source)) {
            case TipEnvelopeRead.NoState(BranchShape shape) -> {
                // LogText wrapper on a shape name that is a sealed record's own simple name and so
                // cannot be attacker-influenced: the untrusted-text gate recognizes label() by name
                // and cannot tell this one from CheckRef's, which really is manifest-derived.
                log.debug(
                        "branch tip is {}, which carries no envelopes to read recorded denials from;"
                                + " none is merged against",
                        LogText.forLog(shape.label()));
                yield Set.of();
            }
            case TipEnvelopeRead.Loaded(BranchShape ignored, UntrustedText taskJson, UntrustedText stateJson) -> {
                StateJsonDto state = StateJsonMapper.readDto(stateJson);
                TaskJsonDto task = TaskJsonMapper.readDto(taskJson);
                yield withHistory(RecordedDenialIdentities.of(state, task), history);
            }
        };
    }

    private static Set<DenialIdentity> withHistory(Set<DenialIdentity> tip, TaskStateHistory history) {
        Optional<List<StateJsonDto>> states;
        try {
            states = history.states();
        } catch (RuntimeException unread) {
            log.debug(
                    "the task's history could not be read; only the tip's recorded denials are merged against", unread);
            return tip;
        }
        if (states.isEmpty()) {
            // throwable-not-subject: the history answered that it could not be listed; nothing was thrown.
            log.debug("the task's history could not be listed; only the tip's recorded denials are merged against");
            return tip;
        }
        Set<DenialIdentity> identities = new LinkedHashSet<>(tip);
        states.get().forEach(state -> identities.addAll(RecordedDenialIdentities.of(state, null)));
        return Set.copyOf(identities);
    }
}
