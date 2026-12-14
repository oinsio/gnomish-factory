package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.check.FilesExistCheckRunner
import com.github.oinsio.gnomish.adapter.check.ShellCommandCheckRunner
import com.github.oinsio.gnomish.adapter.check.http.HttpCheckProbe
import com.github.oinsio.gnomish.adapter.check.http.HttpRunContext
import com.github.oinsio.gnomish.app.describe.ProgramBounds
import com.github.oinsio.gnomish.app.port.git.AttemptChangesSource
import com.github.oinsio.gnomish.app.port.git.ProtectedAttemptChanges
import com.github.oinsio.gnomish.app.port.secrets.SecretsProvider
import com.github.oinsio.gnomish.domain.verification.ProtectedPathMatcher
import com.github.oinsio.gnomish.httpegress.HttpCheckExchange
import com.github.oinsio.gnomish.httpegress.OperatorEgress
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist
import com.github.oinsio.gnomish.testfixtures.TestLaws
import java.time.InstantSource

/**
 * The built-ins' registry collaborators for a spec that builds an {@link ExecutorRegistry} by hand:
 * the in-process runners on {@code clock}, the {@code http} judgement guarded by the operator scope
 * the spec supplies, and the secrets port the spec supplies (both empty by default).
 */
final class BuiltInEntriesFixture {

    /** The attempt changes of a run with no range and a law with no protected glob. */
    static final ProtectedAttemptChanges NO_CHANGES = new ProtectedAttemptChanges(AttemptChangesSource.NONE, new ProtectedPathMatcher([]))

    private BuiltInEntriesFixture() {}

    static BuiltInEntries of(InstantSource clock, Map<String, String> secretValues = [:], List<String> inProcess = []) {
        SecretsProvider secrets = secrets(secretValues)
        new BuiltInEntries(new FilesExistCheckRunner(), new ShellCommandCheckRunner(clock).forRun(ChildEnvAllowlist.none(), TestLaws.empty()),
                HttpCheckProbe.guarded(new OperatorEgress(inProcess), secrets, HttpRunContext.none()), secrets, clock, ProgramBounds.DEFAULTS,
                NO_CHANGES)
    }

    /**
     * The same, with the command checks run by {@code shell} — a runner over a check source the spec
     * supplies, the one a built-in's try reads the held box's denials from (D14 of fix-egress-denial-channel).
     */
    static BuiltInEntries over(ShellCommandCheckRunner shell, InstantSource clock) {
        SecretsProvider secrets = secrets([:])
        new BuiltInEntries(new FilesExistCheckRunner(), shell,
                HttpCheckProbe.guarded(new OperatorEgress([]), secrets, HttpRunContext.none()), secrets, clock, ProgramBounds.DEFAULTS,
                NO_CHANGES)
    }

    /** The same, with the {@code http} judgement over a scripted exchange instead of the guarded JDK one. */
    static BuiltInEntries scripted(InstantSource clock, Map<String, String> secretValues, HttpCheckExchange exchange) {
        SecretsProvider secrets = secrets(secretValues)
        new BuiltInEntries(new FilesExistCheckRunner(), new ShellCommandCheckRunner(clock).forRun(ChildEnvAllowlist.none(), TestLaws.empty()),
                new HttpCheckProbe(exchange, secrets), secrets, clock, ProgramBounds.DEFAULTS, NO_CHANGES)
    }

    private static SecretsProvider secrets(Map<String, String> values) {
        { String name -> Optional.ofNullable(values[name]) } as SecretsProvider
    }
}
