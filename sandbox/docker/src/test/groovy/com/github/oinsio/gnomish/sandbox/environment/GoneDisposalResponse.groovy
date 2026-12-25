package com.github.oinsio.gnomish.sandbox.environment

import org.spockframework.mock.IDefaultResponse
import org.spockframework.mock.IMockInvocation
import org.spockframework.mock.ZeroOrNullResponse

/**
 * The default answer of the sweep specs' mocked {@link KeyDisposal} (design D22 of
 * model-task-run-aggregate): every box of a key the pass disposes is gone, unless a feature answers
 * otherwise. Any other method keeps Spock's ordinary default.
 */
class GoneDisposalResponse implements IDefaultResponse {

    static final GoneDisposalResponse INSTANCE = new GoneDisposalResponse()

    @Override
    Object respond(IMockInvocation invocation) {
        invocation.method.name == 'disposeEach' ? [Disposal.GONE] : ZeroOrNullResponse.INSTANCE.respond(invocation)
    }
}
