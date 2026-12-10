package com.github.oinsio.gnomish.githubapi

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.core.WireMockConfiguration

/**
 * The one way a spec configures a WireMock server: bound to the loopback address the clients dial,
 * on a port the kernel chooses for that address.
 *
 * <p>WireMock binds the wildcard address by default, with {@code SO_REUSEADDR}. On macOS that bind
 * succeeds on a port another process already listens on at {@code 127.0.0.1} — the Gradle daemon's
 * and the test workers' own connectors are such listeners — and a client dialling {@code localhost}
 * reaches the more specific listener, not WireMock: the request is reset ("HTTP/1.1 header parser
 * received no bytes"), the fast retry of the spec's client meets the same listener, and an unrelated
 * spec goes red under load while Gradle logs "Failed connection handshake". Bound to {@code
 * 127.0.0.1}, the server holds the specific address itself: the kernel never hands it a port another
 * loopback listener holds, and a wildcard listener elsewhere on the same port is the one shadowed.
 * The JDK servers the specs start already bind there ({@code HttpServer.create(new
 * InetSocketAddress('127.0.0.1', 0), 0)}).
 *
 * <p>{@code WireMockLoopbackOwnerSpec} in {@code :bootstrap} keeps every WireMock server of the test
 * trees configured here.
 */
final class LoopbackWireMock {

    /** The address every spec's WireMock server binds, the one {@code localhost} resolves to first. */
    static final String LOOPBACK = '127.0.0.1'

    private LoopbackWireMock() {}

    /**
     * A WireMock configuration bound to {@link #LOOPBACK} on a dynamic port; a spec adds its own
     * extensions, HTTPS port or thread settings to it.
     */
    static WireMockConfiguration options() {
        WireMockConfiguration.options().bindAddress(LOOPBACK).dynamicPort()
    }

    /** A server on {@link #options()}, not yet started. */
    static WireMockServer server() {
        new WireMockServer(options())
    }
}
