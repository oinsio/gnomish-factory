package com.github.oinsio.gnomish.app.take

import com.github.oinsio.gnomish.app.port.run.ProviderHold
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant

/**
 * One {@link TakeResult.ProviderHeld} for the sink specs of a take (FR14 of
 * add-subscription-limit-gate): a quota hold of executor {@code claude} until a fixed instant, on
 * the {@code opus} family.
 */
final class ProviderHeldSample {

    static final ProviderHold HOLD = new ProviderHold(
    'claude', InfrastructureReason.QUOTA, Instant.parse('2027-01-15T08:00:00Z'), new ModelScope(['opus']))

    static final String REASON = 'Task PROJ-9 claim released: executor claude held (quota)'

    private ProviderHeldSample() {}

    static TakeResult.ProviderHeld held() {
        new TakeResult.ProviderHeld(UntrustedText.factory(REASON), HOLD)
    }
}
