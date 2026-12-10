package com.github.oinsio.gnomish.adapter.tracker.github

import com.github.oinsio.gnomish.githubapi.GithubConditionalRequestCache
import com.github.oinsio.gnomish.githubapi.GithubHttpClient
import com.github.oinsio.gnomish.githubapi.GithubTestEndpoints
import com.github.oinsio.gnomish.githubapi.LoopbackWireMock
import com.github.tomakehurst.wiremock.WireMockServer
import io.github.resilience4j.core.IntervalFunction
import io.github.resilience4j.retry.RetryConfig
import java.net.http.HttpResponse
import spock.lang.Specification

/**
 * The WireMock server and the owner under test shared by the GithubIssues specs (FR16 of
 * add-subscription-limit-gate): one repository, {@code acme/widgets}, and a fast retry policy so a
 * 5xx arm costs milliseconds.
 */
abstract class GithubIssuesWireMockSpecification extends Specification {

    WireMockServer wireMock

    def setup() {
        wireMock = LoopbackWireMock.server()
        wireMock.start()
    }

    def cleanup() {
        wireMock.stop()
    }

    /** One owner over one shared cache; a spec that polls twice keeps the instance it got. */
    protected GithubIssues issues() {
        RetryConfig fast = RetryConfig.custom()
                .maxAttempts(2)
                .intervalFunction(IntervalFunction.of(10))
                // Matches everything rather than naming the core's package-private exception type;
                // the only exception it sees here is a real transport failure.
                .retryOnException({ true })
                .retryOnResult({ HttpResponse<?> r -> r.statusCode() >= 500 })
                .build()
        def client = new GithubHttpClient(GithubTestEndpoints.loopback(URI.create(wireMock.baseUrl())), 'tok', fast)
        new GithubIssues(new GithubConditionalRequestCache(client), new GithubRepoRef('acme', 'widgets'))
    }
}
