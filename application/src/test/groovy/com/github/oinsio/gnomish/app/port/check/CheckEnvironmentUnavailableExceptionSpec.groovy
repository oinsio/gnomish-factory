package com.github.oinsio.gnomish.app.port.check

import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentUnavailableException.Unavailability
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import spock.lang.Specification

/**
 * FR11 of add-decision-arbiter (design D13): the one split of a check environment that could not be
 * served. Only a box the container runtime could not create is an {@code environment} failure, the
 * one a repeat may cure; a failed self-check, a law that could not be sealed, an unservable
 * workspace and a failure the source did not type are {@code refused}, since a failure in doubt
 * never names {@code environment}.
 */
class CheckEnvironmentUnavailableExceptionSpec extends Specification {

    def "#unavailability is #reason, the type and the message kept"() {
        given:
        def cause = new IllegalStateException('docker died')
        def failure = new CheckEnvironmentUnavailableException(unavailability, 'no box', cause)

        expect:
        CheckEnvironmentUnavailableException.reasonOf(failure) == reason
        failure.unavailability() == unavailability
        failure.message == 'no box'
        failure.cause.is(cause)
        new CheckEnvironmentUnavailableException(unavailability, 'no box').unavailability() == unavailability

        where:
        unavailability | reason
        Unavailability.BOX_NOT_CREATED | InfrastructureReason.ENVIRONMENT
        Unavailability.SELF_CHECK_FAILED | InfrastructureReason.REFUSED
        Unavailability.LAW_NOT_SEALED | InfrastructureReason.REFUSED
        Unavailability.UNSERVABLE | InfrastructureReason.REFUSED
    }

    def "a failure of another type is never an environment failure"() {
        expect:
        CheckEnvironmentUnavailableException.reasonOf(new IllegalStateException('box')) == InfrastructureReason.REFUSED
    }
}
