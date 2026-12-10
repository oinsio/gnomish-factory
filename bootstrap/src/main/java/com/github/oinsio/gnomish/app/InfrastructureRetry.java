package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.domain.engine.port.Sleeper;
import com.github.oinsio.gnomish.domain.engine.time.TimeEquipment;
import com.github.oinsio.gnomish.executorcontract.Denial;
import com.github.oinsio.gnomish.executorcontract.ExecutorResult;
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason;
import com.github.oinsio.gnomish.executorcontract.Status;
import com.github.oinsio.gnomish.executorcontract.Usage;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The one place the factory issues an executor request again (design D14 of add-decision-arbiter):
 * a {@code verdict} or {@code decision} request whose result is {@code failed/infrastructure} with
 * the reason {@code environment} — the factory saw its own box fail, and a new box changes the input
 * — is issued again, at most twice, after waits of 2 s and then 10 s on the run's time equipment.
 * Every other result is returned as it is: {@code no-result}, {@code deadline} and {@code refused}
 * would repeat, or repeat a run the agent CLI has already retried (NG6). Each try binds and releases
 * its own box ({@link IssuedRequest}), so the owner holds no box and no lock between tries.
 *
 * <p>A try that throws propagates unchanged and is not retried. An interrupt during a wait leaves the
 * thread's flag set (the sleeper restores it) and returns the last result with no further try.
 *
 * <p>What a retried request reports: the last try's result, its denials preceded by every earlier
 * try's, and — when it failed — its reason headed by the factory's words {@code "after <n> tries: "}
 * (NFR-O2); beside it the earlier tries' usage, unsummed ({@link RetriedResult}). The reason's token is
 * not repeated here: the mapping that reads the result opens the text with {@code "<token>: "}, its
 * one owner, so the operator reads {@code "environment: after 3 tries: …"} (D14 as amended). A request
 * issued once comes back unchanged. Each retry writes one INFO line naming the executor, the role,
 * the reason, the try's number and the wait; task and stage come from the MDC the run already set. It
 * carries no catalog code: a recovered transient is not on the operator plane ({@code logging.md}).
 *
 * <p>Implements FR12, NFR-R2, NFR-O2 of add-decision-arbiter.
 */
final class InfrastructureRetry {

    private static final Logger log = LoggerFactory.getLogger(InfrastructureRetry.class);

    /** The waits before the second and the third try: retries stay few and at one layer. */
    static final List<Duration> WAITS = List.of(Duration.ofSeconds(2), Duration.ofSeconds(10));

    private final Sleeper sleeper;
    private final List<Duration> waits;

    /**
     * @param time the run's time equipment, whose sleeper waits between tries; never null
     */
    InfrastructureRetry(TimeEquipment time) {
        this(time.sleeper(), WAITS);
    }

    private InfrastructureRetry(Sleeper sleeper, List<Duration> waits) {
        this.sleeper = sleeper;
        this.waits = waits;
    }

    /**
     * The owner with no retry: every request issued once — the Local Default of a check round built
     * over one already-bound executor, which has no second box to bind.
     *
     * @return the owner; never null
     */
    static InfrastructureRetry once() {
        return new InfrastructureRetry(wait -> {}, List.of());
    }

    /**
     * Issues {@code request}, and again while the policy above allows.
     *
     * @param request the request; never null
     * @return the last result and the earlier tries' usage; never null
     */
    RetriedResult issue(IssuedRequest request) {
        ExecutorResult result = request.issue();
        List<Usage> earlierUsage = new ArrayList<>();
        List<Denial> earlierDenials = new ArrayList<>();
        while (earlierUsage.size() < waits.size() && retriable(result)) {
            int next = earlierUsage.size() + 2;
            Duration wait = waits.get(earlierUsage.size());
            sleeper.sleep(wait);
            if (Thread.currentThread().isInterrupted()) {
                break;
            }
            log.info(
                    "issuing a {} request again after an infrastructure failure: executor={}, reason={}, try={},"
                            + " wait={}",
                    request.role().wire(),
                    request.executor(),
                    InfrastructureReason.ENVIRONMENT.wire(),
                    next,
                    wait);
            earlierUsage.add(result.usage());
            earlierDenials.addAll(result.denials());
            result = request.issue();
        }
        if (earlierUsage.isEmpty()) {
            return new RetriedResult(result, List.of());
        }
        return new RetriedResult(retried(result, earlierUsage.size() + 1, earlierDenials), earlierUsage);
    }

    private static boolean retriable(ExecutorResult result) {
        return result.infrastructureReason() == InfrastructureReason.ENVIRONMENT;
    }

    private static ExecutorResult retried(ExecutorResult last, int tries, List<Denial> earlierDenials) {
        List<Denial> denials = new ArrayList<>(earlierDenials);
        denials.addAll(last.denials());
        return new ExecutorResult(
                last.status(),
                last.failureClass(),
                last.pendingKey(),
                last.status() == Status.FAILED ? countedReason(last, tries) : last.reason(),
                last.answer(),
                last.usage(),
                denials,
                last.pollAfterMillis(),
                last.pendingState(),
                last.details(),
                last.infrastructureReason(),
                last.providerHold());
    }

    /** The last try's reason headed by the count; factory words only, the token left to the mapping. */
    private static UntrustedText countedReason(ExecutorResult last, int tries) {
        String head = "after " + tries + " tries: ";
        @Nullable UntrustedText reason = last.reason();
        return reason == null ? UntrustedText.factory(head + "the last try gave no reason") : reason.headedBy(head);
    }
}
