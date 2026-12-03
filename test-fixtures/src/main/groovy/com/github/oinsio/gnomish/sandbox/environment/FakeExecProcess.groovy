package com.github.oinsio.gnomish.sandbox.environment

/**
 * A finished child process with canned merged output — the exec seam's daemon-free stand-in for
 * {@link ScriptedSandboxDocker}. The output is fed through the fake's own pipe ({@code
 * writeStdout}, then the exit's release), so it reads as a Linux pipe does (design D6 of
 * make-pipe-reads-non-parking).
 */
final class FakeExecProcess extends FakeProcess {

    FakeExecProcess(int exitCode, String output) {
        super(exitCode, output)
    }

    @Override
    OutputStream getOutputStream() {
        new ByteArrayOutputStream()
    }
}
