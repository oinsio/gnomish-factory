package com.github.oinsio.gnomish.app

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.check.BoundCheck
import com.github.oinsio.gnomish.app.port.check.TryDenials
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.port.RunEndingRefusal
import com.github.oinsio.gnomish.executorcontract.Executor
import com.github.oinsio.gnomish.executorcontract.ExecutorResult
import com.github.oinsio.gnomish.executorcontract.FailureClass
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import com.github.oinsio.gnomish.executorcontract.Role
import com.github.oinsio.gnomish.executorcontract.Status
import com.github.oinsio.gnomish.executorcontract.UsageProvenance
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import spock.lang.Specification

/**
 * FR23, NFR-R1 of fix-egress-denial-channel (design D21): once its environment is bound, a try lets
 * no throw out but a refusal that ends the run. A throw of the work or of the release becomes the
 * try's infrastructure failure, reason {@code no-result}, the trace as its details, with one GF219
 * ERROR line, and the try's denials are kept; a run-ending refusal and an {@code Error} pass unchanged,
 * read and released, with one GF220 WARN line counting the denials no record will carry.
 */
class BoundTryThrowSpec extends Specification {

    final List<String> steps = []
    final def answer = CheckRoundRetrySpecBase.passing()
    static final Denial REFUSED = new Denial(new Finding('egress denied: pypi.org', 'pypi.org', null), new DenialIdentity('start-1', '1'))
    final def logs = LogCaptureSupport.attach(BoundTry, Level.DEBUG)

    def cleanup() {
        logs.detach()
    }

    BoundCheck bound(List<Denial> read, Closure release = {}) {
        new BoundCheck([
            start: { request -> null },
            poll: { request, key -> null },
            describe: { -> null }
        ] as Executor, null, {
            ->
            steps << 'release'
            release.call()
        }, {
            ->
            steps << 'read'
            read
        } as TryDenials)
    }

    private static void infrastructure(ExecutorResult result, String reason) {
        assert result.status() == Status.FAILED
        assert result.failureClass() == FailureClass.INFRASTRUCTURE
        assert result.infrastructureReason() == InfrastructureReason.NO_RESULT
        assert result.reason().forLog() == reason
    }

    // Scenario: sandbox/sandbox-egress / A check whose request threw keeps its try's denials
    def "FR23: a try whose work threw answers an infrastructure failure with the trace, its denials kept, one GF219 line"() {
        given:
        def tries = new BoundTry('claude', Role.VERDICT)
        def broken = new IllegalArgumentException('the request broke')

        when:
        def result = tries.run(bound([REFUSED])) { BoundCheck b ->
            steps << 'work'
            throw broken
        }

        then:
        infrastructure(result, 'the request threw after its environment was bound')
        result.details().contains('IllegalArgumentException: the request broke')
        result.usage().provenance() == UsageProvenance.ABSENT
        result.denials().isEmpty()
        result.answer() == null
        tries.denials() == [REFUSED]
        steps == ['work', 'read', 'release']

        and: 'one ERROR line with the role, the executor and the throwable'
        logs.list.size() == 1
        logs.list[0].level == Level.ERROR
        logs.list[0].formattedMessage.startsWith(OperatorEvent.BOUND_TRY_THREW.head())
        logs.list[0].formattedMessage.contains('role=verdict executor=claude')
        logs.list[0].throwableProxy.message == 'the request broke'
    }

    // Scenario: sandbox/sandbox-egress / A release that throws keeps the try's denials
    def "FR23: a try whose work answered and whose release threw answers the release's failure, with the work's usage and its denials"() {
        given:
        def tries = new BoundTry('claude', Role.DECISION)
        def reported = new com.github.oinsio.gnomish.executorcontract.Denial(
                com.github.oinsio.gnomish.untrustedtext.UntrustedText.factory('reported by the executor'), null, null)
        def answered = new ExecutorResult(answer.status(), null, null, null, answer.answer(), answer.usage(), [reported])

        when:
        def result = tries.run(bound([REFUSED]) {
            throw new IllegalStateException('the box would not go')
        }) { BoundCheck b -> answered }

        then:
        infrastructure(result, "the release of the request's environment threw")
        result.details().contains('IllegalStateException: the box would not go')
        result.usage() == answered.usage()
        result.denials() == [reported]
        tries.denials() == [REFUSED]
        steps == ['read', 'release']
        logs.list*.level == [Level.ERROR]
        logs.list[0].formattedMessage.startsWith(OperatorEvent.BOUND_TRY_THREW.head())
        logs.list[0].formattedMessage.contains('role=decision executor=claude')
        logs.list[0].throwableProxy.message == 'the box would not go'
    }

    def "FR23: when the work and the release both threw, the work's throw is the answer and the release's is suppressed on it"() {
        given:
        def tries = new BoundTry('claude', Role.VERDICT)

        when:
        def result = tries.run(bound([REFUSED]) {
            throw new IllegalStateException('the box would not go')
        }) { BoundCheck b ->
            throw new IllegalArgumentException('the request broke')
        }

        then:
        infrastructure(result, 'the request threw after its environment was bound')
        result.details().contains('IllegalArgumentException: the request broke')
        result.details().contains('Suppressed: java.lang.IllegalStateException: the box would not go')
        tries.denials() == [REFUSED]
        logs.list.size() == 1
    }

    // Scenario: sandbox/sandbox-egress / A run-ending refusal passes with its denials counted
    def "FR23: a run-ending refusal passes unchanged, read and released, with one GF220 line counting the denials and naming no destination"() {
        given:
        def tries = new BoundTry('claude', Role.VERDICT)
        def refusal = new Refusal()

        when:
        tries.run(bound([REFUSED])) { BoundCheck b -> throw refusal }

        then:
        def thrown = thrown(RunEndingRefusal)
        thrown.is(refusal)
        steps == ['read', 'release']
        tries.denials() == [REFUSED]
        logs.list.size() == 1
        logs.list[0].level == Level.WARN
        logs.list[0].formattedMessage.startsWith(OperatorEvent.BOUND_TRY_DENIALS_UNRECORDED.head())
        logs.list[0].formattedMessage.endsWith('role=verdict executor=claude denials=1')
        !logs.list[0].formattedMessage.contains('pypi.org')
        logs.list[0].throwableProxy == null
    }

    def "FR23: the GF220 line counts only this try's denials, and a passing throw whose try held none writes no line"() {
        given:
        def tries = new BoundTry('claude', Role.DECISION)
        tries.run(bound([REFUSED])) { BoundCheck b -> answer }

        when:
        tries.run(bound(held)) { BoundCheck b -> throw new Refusal() }

        then:
        thrown(RunEndingRefusal)
        logs.list*.formattedMessage == lines

        where:
        held | lines
        [] | []
        [REFUSED, REFUSED] | [
            OperatorEvent.BOUND_TRY_DENIALS_UNRECORDED.head() + 'a try ended in a throw that passes to the run;' +
            ' its egress denials are not recorded: role=decision executor=claude denials=2'
        ]
    }

    def "FR23: an Error of the work passes unchanged, read and released"() {
        given:
        def tries = new BoundTry('claude', Role.VERDICT)
        def fatal = new StackOverflowError('the work overflowed')

        when:
        tries.run(bound([])) { BoundCheck b -> throw fatal }

        then:
        def thrown = thrown(StackOverflowError)
        thrown.is(fatal)
        steps == ['read', 'release']
        logs.list.isEmpty()
    }

    def "FR23: a release that throws under a passing refusal is suppressed on the refusal"() {
        given:
        def tries = new BoundTry('claude', Role.VERDICT)
        def released = new IllegalStateException('the box would not go')

        when:
        tries.run(bound([]) {
            throw released
        }) { BoundCheck b ->
            throw new Refusal()
        }

        then:
        def thrown = thrown(RunEndingRefusal)
        thrown.suppressed.toList() == [released]
    }

    def "NFR-R1: converting a throw keeps the interrupt status the work left set"() {
        given:
        def tries = new BoundTry('claude', Role.VERDICT)

        when:
        def result = tries.run(bound([])) { BoundCheck b ->
            Thread.currentThread().interrupt()
            throw new UncheckedIOException(new InterruptedIOException('interrupted'))
        }
        def interrupted = Thread.interrupted() // reads and clears, so no later feature inherits it

        then:
        infrastructure(result, 'the request threw after its environment was bound')
        interrupted
        steps == ['read', 'release']
    }

    /** A refusal that ends the run, as the engine's catch sites see it. */
    static class Refusal extends RunEndingRefusal {
        Refusal() {
            super('the run ends')
        }
    }
}
