package com.github.oinsio.gnomish.executorcontract

import spock.lang.Specification

/**
 * FR12 of add-decision-arbiter (design D14): the usage of the tries of one request is their sum —
 * per-model tokens and wall time added, tools appended, {@code absent} the identity, otherwise the
 * weaker provenance of the two kept.
 */
class UsagePlusSpec extends Specification {

    private static Usage usage(UsageProvenance provenance, Long wall, Map<String, ModelUsage> models, List<ToolUsage> tools) {
        new Usage(provenance, wall, models, tools)
    }

    def "FR12: absent is the identity on either side"() {
        given:
        def reported = usage(UsageProvenance.REPORTED, 5L, ['m': new ModelUsage(1, 2, 3, 4, 0.5G)], [new ToolUsage('Edit', 1, 2L)])

        expect:
        reported.plus(Usage.absent()).is(reported)
        Usage.absent().plus(reported).is(reported)
        Usage.absent().plus(Usage.absent()) == Usage.absent()
        Usage.knownZero().plus(Usage.absent()) == Usage.knownZero()
    }

    def "FR12: per-model tokens and costs are added, a model on one side kept, tools appended, wall time added"() {
        given:
        def first = usage(UsageProvenance.REPORTED, 100L,
                ['m': new ModelUsage(1, 2, 3, 4, 0.25G), 'only-first': new ModelUsage(9, 9, 9, 9, null)],
                [new ToolUsage('Edit', 1, 10L)])
        def second = usage(UsageProvenance.REPORTED, 50L,
                ['m': new ModelUsage(10, 20, 30, 40, 0.5G), 'only-second': new ModelUsage(7, 7, 7, 7, 1G)],
                [
                    new ToolUsage('Edit', 2, null),
                    new ToolUsage('Bash', 3, 4L)
                ])

        expect:
        first.plus(second) == usage(UsageProvenance.REPORTED, 150L,
                ['m': new ModelUsage(11, 22, 33, 44, 0.75G),
                    'only-first': new ModelUsage(9, 9, 9, 9, null),
                    'only-second': new ModelUsage(7, 7, 7, 7, 1G)],
                [
                    new ToolUsage('Edit', 1, 10L),
                    new ToolUsage('Edit', 2, null),
                    new ToolUsage('Bash', 3, 4L)
                ])
    }

    def "FR12: a wall time of #left and #right sums to #sum"() {
        expect:
        usage(UsageProvenance.REPORTED, left, [:], []).plus(usage(UsageProvenance.REPORTED, right, [:], [])).wallMillis() == sum

        where:
        left | right || sum
        null | null || null
        null | 7L || 7L
        7L | null || 7L
        7L | 8L || 15L
    }

    def "FR12: a model cost of #left and #right sums to #sum"() {
        expect:
        usage(UsageProvenance.REPORTED, null, ['m': new ModelUsage(1, 1, 1, 1, left)], [])
        .plus(usage(UsageProvenance.REPORTED, null, ['m': new ModelUsage(1, 1, 1, 1, right)], [])) ==
        usage(UsageProvenance.REPORTED, null, ['m': new ModelUsage(2, 2, 2, 2, sum)], [])

        where:
        left | right || sum
        null | null || null
        null | 0.5G || 0.5G
        0.5G | null || 0.5G
        0.5G | 0.25G || 0.75G
    }

    def "FR12: #left plus #right keeps the weaker provenance #kept"() {
        expect:
        usage(left, 1L, [:], []).plus(usage(right, 2L, [:], [])) == usage(kept, 3L, [:], [])

        where:
        left | right || kept
        UsageProvenance.REPORTED | UsageProvenance.REPORTED || UsageProvenance.REPORTED
        UsageProvenance.REPORTED | UsageProvenance.ABSENT || UsageProvenance.ABSENT
        UsageProvenance.ABSENT | UsageProvenance.REPORTED || UsageProvenance.ABSENT
        UsageProvenance.ABSENT | UsageProvenance.ABSENT || UsageProvenance.ABSENT
    }
}
