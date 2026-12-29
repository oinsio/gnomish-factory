package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.domain.branch.EnvelopePaths;
import com.github.oinsio.gnomish.domain.engine.AttemptKey;
import com.github.oinsio.gnomish.domain.engine.RoundToken;
import java.util.Optional;

/**
 * What an admission point admits (design D18 of tighten-spec-contract): the paths a gnome commit of
 * the range may change, and — at a closing harvest — the factory's own in-box closing commit
 * expected at the top of the range, by its subject and the paths it may change. A closing admission
 * lands the top with its register in one ref transaction; a mid-round one moves the branch alone.
 *
 * <p>The top's subject is matched exactly: a range whose top is not the closing commit the factory
 * just asked the box for is refused, so a box that replaced it cannot have its own commit
 * registered, and the factory's commit buried below it carries a {@code gnomish: } subject the
 * gnome range refuses.
 *
 * <p>Implements FR13, NFR-S2 of tighten-spec-contract; FR5 of add-signal-transitions.
 *
 * @param gnome the paths a gnome commit in the range may change
 * @param top the factory's closing commit at the top, or empty mid-round
 */
record AdmissionRule(PathPermit gnome, Optional<FactoryTop> top) {

    /**
     * The factory's own in-box closing commit.
     *
     * @param subject its exact subject line
     * @param permit the paths it may change
     */
    record FactoryTop(String subject, PathPermit permit) {}

    /**
     * The boundary of host round {@code key} ({@link HostRoundBoundary}), at its snapshot and at its
     * close: gnome commits only, the round's own answer file the one permitted path under the state
     * directory, because the host names that file to the agent in the working tree and the round's
     * commits carry it (design D16, D22 of add-signal-transitions).
     */
    static AdmissionRule hostRound(AttemptKey key, RoundToken token) {
        return openRound(key, token);
    }

    /**
     * The range above the register at a closing commit on the tip ({@link JudgedRange}; design D22
     * rule 2, D26 of harden-verification-integrity): gnome commits only, any path under the
     * gnome-writable {@code decisions/} subtree permitted, no factory top — every range this clone
     * admitted mid-round passes it.
     */
    static AdmissionRule gnomeRange() {
        return new AdmissionRule(PathPermit.decisionsSubtree(), Optional.empty());
    }

    /** A mid-round harvest of round {@code key}: gnome commits only, its answer file the one permitted path. */
    static AdmissionRule midRound(AttemptKey key, RoundToken token) {
        return openRound(key, token);
    }

    /** The gnome's part of an open round, one rule on both media: its answer file and nothing else. */
    private static AdmissionRule openRound(AttemptKey key, RoundToken token) {
        return new AdmissionRule(
                PathPermit.only(EnvelopePaths.answerFile(key, token).relative()), Optional.empty());
    }

    /**
     * The snapshot of round {@code key} ({@link EnvironmentRoundSnapshot}): the gnome's commits and
     * the in-box snapshot of its working tree, the round's own request the one permitted path in
     * either (FR23 of add-sandbox-core; FR16 of make-checkpoint-gate-durable), the snapshot's subject
     * the one the round snapshot step chose by the round's close ({@link RoundSnapshot#subject};
     * design D22 of migrate-verify-to-executor-contract).
     */
    static AdmissionRule snapshot(AttemptKey key, RoundToken token, String subject) {
        String decision = EnvelopePaths.answerFile(key, token).relative();
        return closing(PathPermit.only(decision), subject, PathPermit.only(decision));
    }

    /**
     * A pending commit of an open round ({@link InBoxPendingCommit}; design D21 of
     * migrate-verify-to-executor-contract): no gnome commit may sit in its range — its parent is the
     * round's last registered commit, which the writer's parent check asserts — and the factory's
     * top carries {@code subject} and changes {@code state.json} as the one path under the state
     * directory. That it changes no path outside the state directory either is the writer's own
     * tree check, since this rule, like every closing rule, judges the state directory only.
     */
    static AdmissionRule pending(String subject) {
        return closing(PathPermit.none(), subject, PathPermit.only(EnvelopePaths.STATE_JSON_PATH));
    }

    private static AdmissionRule closing(PathPermit gnome, String subject, PathPermit permit) {
        return new AdmissionRule(gnome, Optional.of(new FactoryTop(subject, permit)));
    }

    boolean closing() {
        return top.isPresent();
    }
}
