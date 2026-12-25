package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedExecutor
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.port.AttemptDelivery
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyingStages
import com.github.oinsio.gnomish.pendingkey.PendingKey
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import java.time.Instant

/**
 * FR15 of fix-egress-denial-channel (design D14, D15): the verify chain carries a check's denials
 * from the check's {@code ExecutionResult} onto its {@link CheckResult}, and a check whose requests
 * answered {@code pending} joins the denials its entry recorded — live or resumed by another process
 * — to those of the request that answered it. The verdict, {@link CheckResult#failsStage()}, the
 * round's overall verdict and the retry feedback read none of it. On fake ports and virtual time.
 */
class VerifyCheckDenialsSpec extends PendingPollSpecBase {

    static Denial denial(String host, String id) {
        new Denial(new Finding('egress denied: ' + host, null, null), new DenialIdentity('guard', id))
    }

    static final Denial FIRST = denial('a.example', '1')
    static final Denial SECOND = denial('b.example', '2')
    static final Denial THIRD = denial('c.example', '3')

    static ExecutionResult withDenials(ExecutionResult result, List<Denial> denials) {
        new ExecutionResult(result.status(), result.answer(), result.usage(), result.trace(), denials)
    }

    static ExecutionResult failedQuality() {
        result(new ExecutionResult.Failed(ExecutionResult.FailureClass.QUALITY, UntrustedText.factory('red'),
                [
                    new Finding('test failed', 'A.java:1', null)
                ], null))
    }

    static ExecutionResult failedInfrastructure() {
        result(new ExecutionResult.Failed(ExecutionResult.FailureClass.INFRASTRUCTURE, UntrustedText.factory('down'),
                [], null))
    }

    private VerificationResult chain(List<ExecutionResult> answers, AttemptDelivery delivery = AttemptDelivery.assumedDelivered()) {
        def checks = (0..<answers.size()).collect { check('ci-' + it) }
        orchestrator(checkRounds(new ScriptedExecutor(answers), delivery))
                .verify(VerifyingStages.of(checks), CONTEXT, WORKSPACE, KEY, STATE, TOKEN)
    }

    private static TaskState recordedRound(List<CheckResult> results) {
        def round = AttemptRecords.of(0, AttemptRecord.Result.QUALITY_FAILURE, Instant.EPOCH, results,
                ExecutorUsage.none(), [], Stop.none())
        StartStates.inFirstVisit(new Position.AtStage('build'), 1, [round], UsageSnapshot.EMPTY, ExecutorVersions.none())
    }

    // Scenario: sandbox/sandbox-egress / A check's denial changes no verdict and no feedback
    def "FR15, D15: a check's denials ride its result and change no verdict, no stage outcome and no feedback (#label)"() {
        given: 'the same chain once with the requests refused a destination, once with nothing refused'
        def quiet = chain(answers)
        def refused = chain(answers.withIndex().collect { ExecutionResult r, int i ->
            withDenials(r, [denial('h' + i, "$i")])
        })

        expect: 'each result carries exactly its own request\'s denial'
        refused.results().withIndex().every { CheckResult r, int i ->
            r.denials() == [denial('h' + i, "$i")]
        }
        quiet.results().every { it.denials().isEmpty() }

        and: 'the verdicts, the gating, the chain length and the overall verdict are those of the quiet chain'
        refused.results()*.verdict() == quiet.results()*.verdict()
        refused.results()*.failsStage() == quiet.results()*.failsStage()
        refused.results()*.advisoryNote() == quiet.results()*.advisoryNote()
        RoundRecords.overallVerdict(refused) == RoundRecords.overallVerdict(quiet)

        and: 'a retry\'s feedback holds the same failed checks with the same verdicts'
        def fedRefused = RoundRecords.priorFailures(recordedRound(refused.results()))
        def fedQuiet = RoundRecords.priorFailures(recordedRound(quiet.results()))
        fedRefused*.checkRef() == fedQuiet*.checkRef()
        fedRefused*.verdict() == fedQuiet*.verdict()

        where:
        label | answers
        'a pass' | [passed()]
        'a pass, then a failure' | [passed(), failedQuality()]
        'an infrastructure failure' | [failedInfrastructure()]
    }

    // Scenario: sandbox/sandbox-egress / A pending check's denials join its result
    def "FR15, D14: the denials of the requests that answered pending are recorded on the entry and joined when the check is answered"() {
        given: 'a start and a poll refused a destination and answering pending, then a poll that passes, refused again'
        def ci = check()
        def since = clock.instant()
        def executor = new ScriptedExecutor([
            withDenials(pending('k-1'), [FIRST]),
            withDenials(pending('k-1'), [SECOND]),
            withDenials(passed(), [THIRD])
        ])

        when:
        def result = orchestrator(checkRounds(executor)).verify(VerifyingStages.of([ci]), CONTEXT, WORKSPACE, KEY,
        STATE, TOKEN).results()[0]

        then: 'the check\'s result carries every request\'s denial, in order'
        result.denials() == [FIRST, SECOND, THIRD]
        result.verdict() instanceof Verdict.Pass

        and: 'each pending answer that carried a denial was written to the entry before the next poll'
        persistence.pending*.state*.pendingPolls() == [
            [
                entry(ref(0, ci), 'k-1', since, [FIRST])
            ],
            [
                entry(ref(0, ci), 'k-1', since, [FIRST, SECOND])
            ]
        ]
    }

    // Scenario: sandbox/sandbox-egress / A pending check's denials join its result
    def "FR15, D14: a resume in another process joins the denials the recorded entry carries"() {
        given: 'the round holds the check\'s entry with the denial an earlier process recorded'
        def ci = check()
        def recorded = [
            entry(ref(0, ci), 'k-1', clock.instant(), [FIRST])
        ]
        def executor = new ScriptedExecutor([
            withDenials(passed(), [SECOND])
        ])

        when:
        def result = orchestrator(checkRounds(executor)).verify(VerifyingStages.of([ci]), CONTEXT, WORKSPACE, KEY,
        STATE.withPendingPolls(recorded), TOKEN).results()[0]

        then:
        turns(executor) == [[RECORDED, 'k-1']]
        result.denials() == [FIRST, SECOND]
        persistence.pending.isEmpty()
    }

    def "FR15, D14: a pending check that times out keeps the denials its entry recorded"() {
        given:
        def ci = check('ci', com.github.oinsio.gnomish.domain.pipeline.VerifyCheck.TimeoutClass.QUALITY, INTERVAL,
                Duration.ofSeconds(45))
        def executor = new ScriptedExecutor([
            withDenials(pending('k-1'), [FIRST]),
            pending('k-1'),
            pending('k-1'),
            pending('k-1')
        ])

        when:
        def result = orchestrator(checkRounds(executor)).verify(VerifyingStages.of([ci]), CONTEXT, WORKSPACE, KEY,
        STATE, TOKEN).results()[0]

        then:
        !(result.verdict() instanceof Verdict.Pass)
        result.denials() == [FIRST]
    }

    def "FR15, D14: a poll rotating its key carries the joined denials onto the rotated entry"() {
        given:
        def ci = check()
        def since = clock.instant()
        def executor = new ScriptedExecutor([
            withDenials(pending('k-1'), [FIRST]),
            pending('k-2'),
            passed()
        ])

        when:
        def result = orchestrator(checkRounds(executor)).verify(VerifyingStages.of([ci]), CONTEXT, WORKSPACE, KEY,
        STATE, TOKEN).results()[0]

        then:
        result.denials() == [FIRST]
        persistence.pending*.state*.pendingPolls() == [
            [
                entry(ref(0, ci), 'k-1', since, [FIRST])
            ],
            [
                entry(ref(0, ci), 'k-2', since, [FIRST])
            ]
        ]
    }

    def "FR15: a check whose attempt could not be delivered, or whose adapter threw, carries no denial"() {
        given:
        def undelivered = { ws ->
            new AttemptDelivery.Outcome.Undeliverable(UntrustedText.factory('no push'),
            UntrustedText.factory(''))
        } as AttemptDelivery
        def throwing = new ScriptedExecutor([])
        throwing.toThrow = new IllegalStateException('boom')

        expect:
        chain([
            withDenials(passed(), [FIRST])
        ], undelivered).results()[0].denials().isEmpty()
        orchestrator(checkRounds(throwing)).verify(VerifyingStages.of([check()]), CONTEXT, WORKSPACE, KEY, STATE,
        TOKEN).results()[0].denials().isEmpty()
    }

    def "FR15: the pending record keeps its denials as an unmodifiable copy"() {
        given:
        def denials = [FIRST]
        def record = new PendingPollRecord(PendingSubject.ROUND, 0, TOKEN, new PendingKey('k'), Instant.EPOCH, denials)

        when:
        denials << SECOND

        then:
        record.denials() == [FIRST]

        when:
        record.denials().add(SECOND)

        then:
        thrown(UnsupportedOperationException)
    }
}
