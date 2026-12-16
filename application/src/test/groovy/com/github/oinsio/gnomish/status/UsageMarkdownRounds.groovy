package com.github.oinsio.gnomish.status

import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.CheckResult
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ModelUsage
import com.github.oinsio.gnomish.domain.engine.ParticipantUsage
import com.github.oinsio.gnomish.domain.engine.Participants
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TokenUsage
import com.github.oinsio.gnomish.domain.engine.UsageFold
import com.github.oinsio.gnomish.domain.engine.Verdict
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.pipeline.Severity
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import java.time.Instant

/**
 * The in-memory rounds the Markdown usage renderer's specs are built from (FR20 of
 * define-executor-contract, D8 of fix-untruthful-operator-reports): a stage that needed two rounds,
 * the second judged by two votes, one of them unpriced, then a stage of one round.
 */
final class UsageMarkdownRounds {

    static final Instant START = Instant.parse('2026-10-01T09:00:00Z')

    static AttemptRecord round(String stage, int n, int sequence, List<ParticipantUsage> usage,
            List<CheckResult> checks = []) {
        AttemptRecords.identified(AttemptRecords.TASK_ID, stage, RoundToken.of(String.format('%040x', sequence + 1)), n,
                AttemptRecord.Result.PASSED, START.plusSeconds(sequence * 600), checks, usage, [], Stop.none())
    }

    /** {@code rounds} checked against their own fold: the {@link RecordedUsage.Agreed} the renderer takes. */
    static RecordedUsage.Agreed agreed(List<AttemptRecord> rounds) {
        RecordedUsage.of(rounds, UsageFold.foldAll(rounds)) as RecordedUsage.Agreed
    }

    static ParticipantUsage gnome(long wallSeconds, Map<String, ModelUsage> byModel) {
        Participants.transform(AttemptRecords.EXECUTOR, new ExecutorUsage(Duration.ofSeconds(wallSeconds), [], byModel))
    }

    static Map<String, ModelUsage> priced(String model, TokenUsage tokens, String cost) {
        [(model): new ModelUsage(tokens, cost == null ? null : new BigDecimal(cost))]
    }

    static CheckResult check(long seconds) {
        new CheckResult(new CheckRef(0, UntrustedText.manifest('tests')), new Verdict.Pass(null, []), Duration.ofSeconds(seconds), Severity.BLOCKING, [])
    }

    /** implement: round 0 failed, round 1 passed under two judge votes (one unpriced); review: one round. */
    static List<AttemptRecord> canonicalRounds() {
        roundsOf(new TokenUsage(100, 10, 1000, 5000), new TokenUsage(200, 20, 2000, 6000), new TokenUsage(50, 5, 0, 100),
                new TokenUsage(40, 4, 0, 90))
    }

    /** The canonical rounds with every figure under a thousand, so every cell is exact and the tables can be summed. */
    static List<AttemptRecord> smallRounds() {
        roundsOf(new TokenUsage(100, 10, 10, 50), new TokenUsage(200, 20, 20, 60), new TokenUsage(50, 5, 0, 100),
                new TokenUsage(40, 4, 0, 90))
    }

    static List<AttemptRecord> roundsOf(TokenUsage first, TokenUsage second, TokenUsage vote0, TokenUsage vote1) {
        [
            round('implement', 0, 0, [
                gnome(60, priced('opus', first, '0.40'))
            ], [check(30)]),
            round('implement', 1, 1, [
                gnome(120, priced('opus', second, '0.60')),
                Participants.verdict('claude', 0, priced('haiku', vote0, '0.05')),
                Participants.verdict('claude', 1, priced('haiku', vote1, null))
            ], [check(45), check(15)]),
            round('review', 0, 2, [
                gnome(30, priced('sonnet', new TokenUsage(10, 1, 0, 0), '0.01'))
            ])
        ]
    }
}
