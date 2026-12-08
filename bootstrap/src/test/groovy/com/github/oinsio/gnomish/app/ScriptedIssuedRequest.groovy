package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.executorcontract.Denial
import com.github.oinsio.gnomish.executorcontract.ExecutorResult
import com.github.oinsio.gnomish.executorcontract.FailureClass
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import com.github.oinsio.gnomish.executorcontract.ModelUsage
import com.github.oinsio.gnomish.executorcontract.Role
import com.github.oinsio.gnomish.executorcontract.Status
import com.github.oinsio.gnomish.executorcontract.Usage
import com.github.oinsio.gnomish.executorcontract.UsageProvenance
import com.github.oinsio.gnomish.untrustedtext.UntrustedText

/**
 * The scripted {@link IssuedRequest} of the retry owner's specs: it answers its results in turn, a
 * closure being run instead (and may throw), and counts its tries; beside it the results those specs
 * script. Test fixture; never shipped.
 */
class ScriptedIssuedRequest implements IssuedRequest {

    final List<Object> answers
    int issued = 0

    ScriptedIssuedRequest(List<Object> answers) {
        this.answers = answers
    }

    @Override
    String executor() {
        'acme'
    }

    @Override
    Role role() {
        Role.VERDICT
    }

    @Override
    ExecutorResult issue() {
        def answer = answers[issued++]
        answer instanceof Closure ? (answer as Closure).call() as ExecutorResult : answer as ExecutorResult
    }

    static Usage usage(long input) {
        new Usage(UsageProvenance.REPORTED, null, ['m': new ModelUsage(input, 0, 0, 0, null)], [])
    }

    static ExecutorResult infrastructure(InfrastructureReason reason, String why, long tokens = 1, String denied = 'd') {
        new ExecutorResult(Status.FAILED, FailureClass.INFRASTRUCTURE, null,
                why == null ? null : UntrustedText.container(why), null, usage(tokens),
                [
                    new Denial(UntrustedText.container(denied), null, null)
                ], null, null, null, reason, null)
    }

    static ExecutorResult completed(long tokens = 9) {
        new ExecutorResult(Status.COMPLETED, null, null, null, null, usage(tokens),
                [
                    new Denial(UntrustedText.container('last'), null, null)
                ])
    }
}
