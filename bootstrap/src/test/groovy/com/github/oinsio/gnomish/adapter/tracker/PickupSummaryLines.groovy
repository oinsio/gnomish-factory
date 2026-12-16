package com.github.oinsio.gnomish.adapter.tracker

import com.github.oinsio.gnomish.domain.engine.TokenUsage
import com.github.oinsio.gnomish.domain.engine.UsageFold
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.status.AnchorLog
import groovy.transform.Immutable

/**
 * The summary lines a run of real {@code take} pickups wrote, read back from the log the way an
 * operator reads them (design D11 of fix-untruthful-operator-reports, the identity spec of row 2):
 * each {@code task summary:} line of {@link AnchorLog}, parsed into its outcome, stage, and the
 * stage's attempts, the pickup's and the task's rounds and tokens by model. Tokens are the four counts in the order the
 * line prints them: input, output, cache creation, cache read.
 *
 * <p>The figures are read from the rendered line, never from the {@code TaskSummary} the assembler
 * built: the line is the effect the pickup leaves, and the spec must not reach inside the wiring.
 */
final class PickupSummaryLines {

    private static final String LEAD = 'task summary: '

    /** One parsed summary line. */
    @Immutable
    static class Line {
        String outcome
        String stage
        int stageAttempts
        int pickupRounds
        Map<String, List<Long>> pickupTokens
        int taskRounds
        Map<String, List<Long>> taskTokens
    }

    /** The summary lines among {@code messages}, oldest first. */
    static List<Line> of(List<String> messages) {
        messages.findAll {
            it.contains(LEAD)
        }.collect {
            parse(it.substring(it.indexOf(LEAD)))
        }
    }

    /** The tokens by model a snapshot holds, in the line's form. */
    static Map<String, List<Long>> tokensOf(UsageSnapshot snapshot) {
        UsageFold.byModel(snapshot).collectEntries { String model, TokenUsage usage ->
            [
                model,
                [
                    usage.input(),
                    usage.output(),
                    usage.cacheCreation(),
                    usage.cacheRead()
                ]
            ]
        }
    }

    /** The per-model sum of several lines' token maps. */
    static Map<String, List<Long>> sum(List<Map<String, List<Long>>> maps) {
        Map<String, List<Long>> total = [:]
        maps.each { map ->
            map.each { String model, List<Long> counts ->
                def held = total.get(model, [0L, 0L, 0L, 0L])
                total[model] = [held, counts].transpose().collect {
                    it[0] + it[1]
                }
            }
        }
        total
    }

    private static Line parse(String line) {
        def matcher = line =~ /^task summary: outcome=(\w+)(?: \([^)]*\))?, stage=([^,]+), stageAttempts=(\d+), pickup: rounds=(\d+), wall=[^,]+, tokens=(unreported|\{[^}]*\}); task: rounds=(\d+), tokens=(unreported|\{[^}]*\})$/
        assert matcher.matches(): "not a summary line: $line"
        new Line(outcome: matcher.group(1), stage: matcher.group(2), stageAttempts: matcher.group(3) as int,
        pickupRounds: matcher.group(4) as int, pickupTokens: tokens(matcher.group(5)), taskRounds: matcher.group(6) as int,
        taskTokens: tokens(matcher.group(7)))
    }

    private static Map<String, List<Long>> tokens(String rendered) {
        if (rendered == 'unreported') {
            return [:]
        }
        (rendered =~ /([^{}=, ]+)=(\d+)\/(\d+)\/(\d+)\/(\d+)/).collect {
            it
        }.collectEntries { List match ->
            def (_, model, i, o, cc, cr) = match
            [
                model,
                [
                    i as long,
                    o as long,
                    cc as long,
                    cr as long
                ]
            ]
        }
    }
}
