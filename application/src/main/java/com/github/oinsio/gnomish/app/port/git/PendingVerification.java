package com.github.oinsio.gnomish.app.port.git;

import com.github.oinsio.gnomish.app.port.agent.AnswerFileRead;
import com.github.oinsio.gnomish.app.port.agent.AnswerFileReading;
import com.github.oinsio.gnomish.app.port.agent.RoundClose;
import com.github.oinsio.gnomish.domain.engine.Denial;
import com.github.oinsio.gnomish.domain.engine.RoundToken;
import java.util.List;

/**
 * A round whose attempt was committed but whose verdict never was: the factory died between the
 * snapshot commit and the state commit, i.e. <em>during verification</em> (FR21, design D15 of
 * add-sandbox-core). The resuming instance re-runs verification against exactly {@code
 * attemptCommit} and leaves the attempt counter unchanged — no attempt is burned for a verdict that
 * was never recorded.
 *
 * <p>Was {@code adapter.git.SnapshotTipCheck.InterruptedVerification}; relocated to the
 * port package by task 4.4 of split-into-modules (D12(a)) because it is a plain value type appearing in
 * application-owned signatures — the same treatment task 4.3 gave {@code DivergenceOutcome}.
 * Detecting one is still an adapter's job: it is read off the task branch tip as a bare-object
 * query.
 *
 * <p>A round that wrote an answer file carries it in the snapshot's tree, at the path its round
 * token names; the detector reads it from there — a read of the durable medium, never of a working
 * copy — through the one {@link AnswerFileRead} the live round reads its file through, so the
 * resuming executor gives exactly the outcome the live round would have given — the question
 * re-raised, or the refusal of a file the live round would have refused — without re-running the
 * round (FR15, NFR-R4 of make-checkpoint-gate-durable, design D10; FR21, NFR-R5 of
 * extract-agent-round-runner, design D15: recovery parses through the live path's read).
 *
 * <p>The round's token travels on the value, typed, as the snapshot subject recorded it: the
 * run's assembly {@linkplain CurrentRound#restore restores} the round from it, so the pickup's
 * state commit is judged against the identity the round opened under and never against a re-read
 * tip (FR13, FR15 of make-checkpoint-gate-durable, design D10 as amended 2026-10-07).
 *
 * <p>Two commits, as the round's {@link ClosedRound} holds them (design D21 of
 * migrate-verify-to-executor-contract): the snapshot the checks judge, and the round's last
 * registered commit — the snapshot itself, or the last pending commit landed on it, which carries the
 * round's pending entries. The restored round's close sits on {@code registered}. Beside them, the
 * round's registered chain the resume's one walk passed ({@code PendingChain}, design D14 as amended
 * 2026-11-13): {@code registered} first, {@code attemptCommit} last — so the run's round cell holds
 * the chain from the record and nothing walks it again (crash-consistency item 14).
 *
 * <p>The bottom of the chain names its kind (design D11 of extract-agent-round-runner, "Resume"): a
 * snapshot is an interrupted verification ({@link RoundClose#VERIFIABLE}), a pending-round snapshot
 * below at least one pending round commit a pending round ({@link RoundClose#PENDING}), which the run's
 * assembly restores into the round cell as such and the engine continues with a {@code poll} — never
 * re-verified, never answered {@code Completed}. A pending-round snapshot alone is no value of this
 * type: its round is re-driven.
 *
 * <p>The denials a kept guard of the interrupted round held and no record reports travel on the value
 * too (design D16 of fix-egress-denial-channel): they are that round's own — the round closed, and
 * its guard's read died with the process — so the resumed verification's result carries them into
 * the attempt record its closing commit writes. Only the container resume's release of the kept boxes
 * ({@code NoSalvageOverVerification.overKeptBoxes}) attaches them ({@link #withDenials}); the
 * recogniser reads none off the branch, so every other construction takes the shorter constructor,
 * which supplies the empty list.
 *
 * <p>Implements FR21 of add-sandbox-core; FR3, FR20 of migrate-verify-to-executor-contract; FR11,
 * FR21, NFR-R3 of extract-agent-round-runner; FR16 of fix-egress-denial-channel.
 *
 * @param attemptCommit the sha of the snapshot (attempt) commit to verify; never null
 * @param stage the stage the interrupted round belonged to; never null
 * @param round the interrupted round's number within that stage
 * @param token the identity the interrupted round opened under, from its snapshot subject; never
 *     null
 * @param close the kind the chain's bottom names: {@link RoundClose#VERIFIABLE} for a snapshot,
 *     {@link RoundClose#PENDING} for a pending-round snapshot; never {@link RoundClose#UNVERIFIABLE}
 * @param answer the reading of the answer file the snapshot's tree holds under the round's token:
 *     absent when the round wrote none; never null
 * @param registered the round's last registered commit: {@code attemptCommit} when the register
 *     names the snapshot, else the registered pending commit above it; never null
 * @param chain the round's registered commits as the walk passed them, {@code registered} first and
 *     {@code attemptCommit} last; copied; never empty
 * @param denials what the interrupted round's kept guards held and no record reports, handed over
 *     by the release of its kept boxes; copied; never null, empty when nothing was handed over
 */
public record PendingVerification(
        String attemptCommit,
        String stage,
        int round,
        RoundToken token,
        RoundClose close,
        AnswerFileReading answer,
        String registered,
        List<String> chain,
        List<Denial> denials) {

    /**
     * Copies the chain and the denials, and refuses one that does not run from {@code registered} to the snapshot, an
     * unverifiable kind, and a pending round with no pending commit above its pending-round snapshot.
     */
    public PendingVerification {
        chain = List.copyOf(chain);
        denials = List.copyOf(denials);
        requireSpans(chain, registered, attemptCommit);
        requireKind(close, chain);
    }

    /**
     * The value as the recogniser reads it off the branch: no denials handed over (a Local Default,
     * design D16 of fix-egress-denial-channel).
     */
    public PendingVerification(
            String attemptCommit,
            String stage,
            int round,
            RoundToken token,
            RoundClose close,
            AnswerFileReading answer,
            String registered,
            List<String> chain) {
        this(attemptCommit, stage, round, token, close, answer, registered, chain, List.of());
    }

    /**
     * This verification carrying {@code handedOver} as its round's denials (design D16 of
     * fix-egress-denial-channel): what the release of the round's kept boxes returned.
     *
     * @param handedOver the denials the release returned; never null
     * @return the same verification with those denials; never null
     */
    public PendingVerification withDenials(List<Denial> handedOver) {
        return new PendingVerification(
                attemptCommit, stage, round, token, close, answer, registered, chain, handedOver);
    }

    private static void requireKind(RoundClose close, List<String> chain) {
        if (close == RoundClose.UNVERIFIABLE) {
            throw new IllegalArgumentException("an unverified snapshot is resumed by no one");
        }
        if (close == RoundClose.PENDING && chain.size() < 2) {
            throw new IllegalArgumentException(
                    "a pending round stands on a pending round commit; a pending-round snapshot alone is re-driven");
        }
    }

    private static void requireSpans(List<String> chain, String registered, String attemptCommit) {
        if (chain.isEmpty()
                || !chain.getFirst().equals(registered)
                || !chain.getLast().equals(attemptCommit)) {
            throw new IllegalArgumentException(
                    "PendingVerification.chain must run from the registered commit down to the snapshot: " + chain);
        }
    }
}
