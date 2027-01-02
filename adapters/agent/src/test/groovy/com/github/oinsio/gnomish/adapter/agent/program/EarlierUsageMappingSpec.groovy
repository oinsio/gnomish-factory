package com.github.oinsio.gnomish.adapter.agent.program

import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TokenUsage
import com.github.oinsio.gnomish.domain.engine.UsageProvenance
import com.github.oinsio.gnomish.executorcontract.Executor
import com.github.oinsio.gnomish.executorcontract.ExecutorResult
import com.github.oinsio.gnomish.executorcontract.FailureClass
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import com.github.oinsio.gnomish.executorcontract.ModelUsage
import com.github.oinsio.gnomish.executorcontract.Role
import com.github.oinsio.gnomish.executorcontract.Status
import com.github.oinsio.gnomish.executorcontract.ToolUsage
import com.github.oinsio.gnomish.executorcontract.Usage
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import spock.lang.Specification

/**
 * FR12 of add-decision-arbiter (design D14 as amended 2026-12-07): {@link ProgramResultMapping} and
 * {@link ConsultResultMapping} take the usage of a request's earlier tries beside its last result,
 * and {@link ProgramUsage} maps each try alike and sums them, oldest first, through the usage fold's
 * owner, so the engine sees one request with one usage — the tokens of every try, a cost absent where
 * any try left the model unpriced, {@code ABSENT} where any try reported nothing. A try that never
 * reached its executor is the reported zero its producer wrote, so it costs nothing and leaves the
 * request reported; a try that ran and reported nothing leaves it unreported.
 */
class EarlierUsageMappingSpec extends Specification {

    static final AttemptKey KEY = new AttemptKey('TASK-1', 'verify', 0)
    static final Stop.DecisionNeeded REQUEST = new Stop.DecisionNeeded(
    UntrustedText.agent('Which base?'), ConsultOptions.ofGnome([
        UntrustedText.agent('main'),
        UntrustedText.agent('release/1.x')
    ]))

    static Usage usage(Long wall, Map<String, ModelUsage> models, List<ToolUsage> tools = []) {
        new Usage(com.github.oinsio.gnomish.executorcontract.UsageProvenance.REPORTED, wall, models, tools)
    }

    static ExecutorResult failedWith(Usage usage) {
        new ExecutorResult(Status.FAILED, FailureClass.QUALITY, null, UntrustedText.subprocess('red'), null, usage, [])
    }

    static ExecutorUsage roundUsage(Usage last, List<Usage> earlier) {
        ProgramResultMapping.toEngine('acme', Role.VERDICT, KEY, failedWith(last), [], earlier).usage()
    }

    static ExecutorUsage consultUsage(Usage last, List<Usage> earlier) {
        ConsultResultMapping.toConsult('claude@built-in', REQUEST, failedWith(last), earlier, []).usage()
    }

    // FR12, D14: a round's usage sums every try's, the earlier tries' tools first
    def "FR12: the #mapping counts the tokens, wall time and tools of every try"() {
        given:
        def earlier = [
            usage(100L, ['m': new ModelUsage(1, 2, 3, 4, 0.25G)], [new ToolUsage('Edit', 1, 5L)]),
            usage(200L, ['m': new ModelUsage(10, 20, 30, 40, 0.5G)], [new ToolUsage('Read', 2, 7L)])
        ]
        def last = usage(300L, ['m': new ModelUsage(100, 200, 300, 400, 1G), 'n': new ModelUsage(1, 1, 1, 1, null)],
        [new ToolUsage('Bash', 3, 9L)])

        when:
        def mapped = map(last, earlier)

        then:
        mapped.provenance() == UsageProvenance.REPORTED
        mapped.wallTime() == Duration.ofMillis(600)
        mapped.tools()*.name() == ['Edit', 'Read', 'Bash']
        mapped.byModel()['m'].tokens() == new TokenUsage(111, 222, 333, 444)
        mapped.byModel()['m'].costUsd() == 1.75G
        mapped.byModel()['n'].costUsd() == null

        where:
        mapping | map
        'round mapping' | EarlierUsageMappingSpec.&roundUsage
        'consult mapping' | EarlierUsageMappingSpec.&consultUsage
    }

    // FR12, D14: an earlier try that priced nothing for a model leaves the sum's cost absent
    def "FR12: the #mapping carries no cost for a model an earlier try left unpriced"() {
        when:
        def mapped = map(usage(1L, ['m': new ModelUsage(10, 20, 30, 40, 0.5G)]),
        [
            usage(1L, ['m': new ModelUsage(1, 2, 3, 4, null)])
        ])

        then:
        mapped.byModel()['m'].tokens() == new TokenUsage(11, 22, 33, 44)
        mapped.byModel()['m'].costUsd() == null

        where:
        mapping | map
        'round mapping' | EarlierUsageMappingSpec.&roundUsage
        'consult mapping' | EarlierUsageMappingSpec.&consultUsage
    }

    // FR12, D14: an earlier try that reported nothing beyond its time leaves the request unreported
    def "FR12: the #mapping is ABSENT when an earlier try was"() {
        given:
        def unreported = new Usage(com.github.oinsio.gnomish.executorcontract.UsageProvenance.ABSENT, 50L, [:], [])

        when:
        def mapped = map(usage(1L, ['m': new ModelUsage(1, 1, 1, 1, 0.1G)]), [unreported])

        then:
        mapped.provenance() == UsageProvenance.ABSENT
        mapped.byModel() == [:]
        mapped.wallTime() == Duration.ofMillis(51)

        where:
        mapping | map
        'round mapping' | EarlierUsageMappingSpec.&roundUsage
        'consult mapping' | EarlierUsageMappingSpec.&consultUsage
    }

    // FR12, D14: a request issued once maps exactly as its own usage
    def "FR12: with no earlier try the #mapping is the result's own usage"() {
        given:
        def own = usage(7L, ['m': new ModelUsage(1, 2, 3, 4, 0.25G)], [new ToolUsage('Edit', 1, 5L)])

        expect:
        map(own, []) == new ExecutorUsage(Duration.ofMillis(7), [
            new com.github.oinsio.gnomish.domain.engine.ToolUsage(
                    'Edit', 1, Duration.ofMillis(5))
        ], ['m': new com.github.oinsio.gnomish.domain.engine.ModelUsage(
                    new TokenUsage(1, 2, 3, 4), 0.25G)], UsageProvenance.REPORTED)

        where:
        mapping | map
        'round mapping' | EarlierUsageMappingSpec.&roundUsage
        'consult mapping' | EarlierUsageMappingSpec.&consultUsage
    }

    // Scenario: executor/infrastructure-retry / A try that never reached its executor costs nothing
    def "FR12: a first try refused #producer before its request leaves the #mapping the retry's, reported"() {
        given: 'the first try as its producer reports it'
        def first = producer == 'by a dead guard' ? guardDeadBefore() : boxNotCreated()
        def retry = usage(40L, ['m': new ModelUsage(1, 2, 3, 4, 0.25G)], [new ToolUsage('Edit', 1, 5L)])

        expect:
        first.infrastructureReason() == InfrastructureReason.ENVIRONMENT
        map(retry, [first.usage()]) == map(retry, [])
        map(retry, [first.usage()]).provenance() == UsageProvenance.REPORTED

        where:
        producer | mapping | map
        'by a dead guard' | 'round mapping' | EarlierUsageMappingSpec.&roundUsage
        'by a dead guard' | 'consult mapping' | EarlierUsageMappingSpec.&consultUsage
        'for a box not created' | 'round mapping' | EarlierUsageMappingSpec.&roundUsage
        'for a box not created' | 'consult mapping' | EarlierUsageMappingSpec.&consultUsage
    }

    // Scenario: executor/infrastructure-retry / A try that ran unreported leaves the usage unreported
    def "FR12: a first try that ran unreported before its guard died leaves the #mapping unreported, no model"() {
        given: 'the first try ran, reported no usage, and its guard was found dead after the request'
        def environment = Mock(TaskExecutionEnvironment)
        def ran = new ExecutorResult(Status.COMPLETED, null, null, null, null, Usage.absent(), [])
        def executor = Stub(Executor) {
            start(_) >> ran
        }
        def probes = 0
        environment.probeGuard() >> {
            if (probes++ > 0) {
                throw new IllegalStateException('egress guard gnomish-guard-7 is not running')
            }
        }
        def first = GuardedExecutor.over(ProgramFailures.Subject.PROGRAM, 'judge-bot', environment, executor)
                .start(ProgramFixtures.request())
        def retry = usage(40L, ['m': new ModelUsage(1, 2, 3, 4, 0.25G)])

        when:
        def mapped = map(retry, [first.usage()])

        then:
        first.infrastructureReason() == InfrastructureReason.ENVIRONMENT
        mapped.provenance() == UsageProvenance.ABSENT
        mapped.byModel() == [:]

        where:
        mapping | map
        'round mapping' | EarlierUsageMappingSpec.&roundUsage
        'consult mapping' | EarlierUsageMappingSpec.&consultUsage
    }

    private ExecutorResult guardDeadBefore() {
        def environment = Stub(TaskExecutionEnvironment) {
            probeGuard() >> {
                throw new IllegalStateException('egress guard gnomish-guard-7 is not running')
            }
        }
        GuardedExecutor.over(ProgramFailures.Subject.PROGRAM, 'judge-bot', environment, Stub(Executor))
                .start(ProgramFixtures.request())
    }

    private static ExecutorResult boxNotCreated() {
        ProgramFailures.notIssued(ProgramFailures.Subject.PROGRAM, 'judge-bot', InfrastructureReason.ENVIRONMENT,
                'its fresh box could not be materialized: docker died')
    }
}
