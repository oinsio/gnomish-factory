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
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The identities of the denials a branch tip's two envelopes record (FR7 of
 * fix-denial-attribution-durability; FR12 of fix-egress-denial-channel, design D10, D13): what the
 * read of a kept guard merges against at resume. No read position is read: no document carries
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
     * The identities of the denials {@code source}'s tip records, empty when it records none.
     *
     * @param source the medium to read the tip through
     * @return the identities recorded at the tip; never null, possibly empty
     */
    public Set<DenialIdentity> recorded(BranchTipSource source) {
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
                yield RecordedDenialIdentities.of(state, task);
            }
        };
    }
}
