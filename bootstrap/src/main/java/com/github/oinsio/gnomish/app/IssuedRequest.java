package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.executorcontract.ExecutorResult;
import com.github.oinsio.gnomish.executorcontract.Role;

/**
 * One executor request as the retry owner issues it (design D14 of add-decision-arbiter): each
 * {@link #issue} binds a new environment, sends the request's {@code start} in it and releases the
 * environment in a {@code finally}, so a second call runs in a second box. Only {@link
 * InfrastructureRetry} calls {@link #issue} ({@code ExecutorReissueOwnerSpec}); a consumer builds the
 * request and hands it over.
 *
 * <p>Implements FR12, NFR-O2 of add-decision-arbiter.
 */
interface IssuedRequest {

    /**
     * The registry name of the executor the request reaches, for the retry's operator line.
     *
     * @return the executor's name; never null
     */
    String executor();

    /**
     * The request's role, for the retry's operator line.
     *
     * @return the role; never null
     */
    Role role();

    /**
     * Binds an environment, starts the request in it and releases it, whatever the start answered or
     * threw.
     *
     * @return the executor's result; never null
     */
    ExecutorResult issue();
}
