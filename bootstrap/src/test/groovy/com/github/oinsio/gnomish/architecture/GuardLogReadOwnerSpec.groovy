package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Shared
import spock.lang.Specification

/**
 * Design D13 of fix-egress-denial-channel, the {@code GuardRecords} row (task 3.5; FR7): one
 * component reads a box's guard log. {@code GuardCommands.guardLogs} builds the {@code docker logs}
 * argv and is called by the owner alone, the {@code "logs"} argument is spelled by the argv builder
 * alone, and no other file of {@code :sandbox:docker} runs a {@code logs} call whose result it could
 * parse. The cap of denials lives in the addon (the denial-cap row), so the reader's old count limit,
 * {@code MAX_EVENTS}, is spelled nowhere in the module.
 *
 * <p>A text scan of {@code sandbox/docker/src/main}, comments stripped, that asserts it reached every
 * listed file. Each owner rule is one row of the data table.
 *
 * <p>The {@code CheckRound.once} row of the same design (D14, task 7.3; FR14): a check try's denials
 * are read by the check round alone, through the role its binding supplies, so no executor reads its
 * environment's denials itself. A scan of every module's production Java ({@code test-fixtures} is
 * test code), comments stripped: an environment's read, {@code readDenials(} or the method reference
 * {@code ::readDenials}, is spelled only by the round's best-effort reader ({@code RoundDenialRead}),
 * the one {@code TryDenials} implementation over an environment ({@code TryDenials.of}, which the
 * per-request boxes and the held verification box are both read through), and the port's declaration
 * and implementers. The check round itself reads through the role and spells neither form. An arbiter
 * consult that comes to record its box's denials reads them through its bound check's role as the
 * round does, which needs no row; a row is added only if it reads an environment directly.
 *
 * <p>The {@code BoundTry} row of the same design (D20, task 7.6; FR21): a bound environment is
 * released by one operation that reads its denials first, so the release of a bound check, {@code
 * .release().run(}, is spelled in the composition root's production sources by {@code BoundTry} alone
 * — neither the check round nor the arbiter consult releases a try's environment itself, and a third
 * releaser has no way to release that skips the read. A site that passes a release on without running
 * it ({@code CheckDispatch}, which rewraps a binding) spells no {@code run(}.
 *
 * <p>The {@code KeptBoxSettlement} row of the same design (D16, task 8.2; FR16, FR17): a kept box is
 * disposed only after its guard was read and what it held handed back, so {@code KeptBox::dispose}
 * and a {@code .dispose()} call on a {@code KeptBox} — a name declared with that type, or the box
 * {@code KeptBox.rejected} returns — are spelled in {@code sandbox/docker/src/main} by {@code
 * KeptBoxSettlement} and {@code KeptGuardDenials} alone. The sweep removes a key's boxes by name
 * after its own read (D17, {@code SweptGuardRead}), never as a {@code KeptBox}.
 *
 * <p>FR7, FR14, FR16, FR17, FR21 of fix-egress-denial-channel.
 */
class GuardLogReadOwnerSpec extends Specification {

    private static final String MODULE = 'sandbox/docker/src/main/'
    private static final String ENVIRONMENT = MODULE + 'java/com/github/oinsio/gnomish/sandbox/environment/'
    /** The one reader of a guard's records. */
    private static final String OWNER = ENVIRONMENT + 'GuardRecords.java'
    /** The argv builder of the read, called by the owner only. */
    private static final String ARGV = ENVIRONMENT + 'GuardCommands.java'

    @Shared
    List<File> sources = RepoSourceTree.productionSources {
        it.startsWith(MODULE)
    }

    /** Every file of production Java that may read an environment's denials, and why it may. */
    private static final Map<String, String> DENIAL_READERS = [
        ('adapters/agent/src/main/java/com/github/oinsio/gnomish/adapter/agent/RoundDenialRead.java'):
        'the best-effort reader of a round, and of a check try through its role',
        ('application/src/main/java/com/github/oinsio/gnomish/app/port/check/TryDenials.java'):
        'the one TryDenials implementation over an environment: per-request boxes and the held box',
        ('sandbox/core/src/main/java/com/github/oinsio/gnomish/sandbox/TaskExecutionEnvironment.java'):
        'the port\'s declaration',
        (ENVIRONMENT + 'EgressGuard.java'): 'the port\'s implementer: the guard\'s read',
        (ENVIRONMENT + 'SelfCheckedEnvironment.java'): 'the port\'s implementer: delegates to its guard',
        (ENVIRONMENT + 'LeasedEnvironment.java'): 'the port\'s implementer: delegates to the current box',
        ('bootstrap/src/main/java/com/github/oinsio/gnomish/app/conformance/WireObservation.java'):
        'the port\'s implementer: the conformance kit\'s pass-through'
    ]

    /** The owner of every removal of a kept box, and the handle it returns (D16). */
    private static final List<String> KEPT_BOX_DISPOSERS = [
        ENVIRONMENT + 'KeptBoxSettlement.java',
        ENVIRONMENT + 'KeptGuardDenials.java'
    ]

    /** The one owner of a try's end: the read of its denials, then its release. */
    private static final String TRY_END = 'bootstrap/src/main/java/com/github/oinsio/gnomish/app/BoundTry.java'

    @Shared
    List<File> production = RepoSourceTree.productionSources {
        it.endsWith('.java') && !it.startsWith('test-fixtures/')
    }

    def "the scan reached the module, and every listed file with it"() {
        expect:
        sources.size() >= 50
        sources.collect {
            RepoSourceTree.relative(it)
        }.containsAll([OWNER, ARGV] + KEPT_BOX_DISPOSERS)
    }

    /** Whether {@code code} disposes a {@code KeptBox}: the method reference, or the call on a box. */
    private static boolean disposesKeptBox(String code) {
        if (code.contains('KeptBox::dispose') || code =~ /KeptBox\.rejected\([^;]*\)\s*\.dispose\(\)/) {
            return true
        }
        def names = (code =~ /\bKeptBox\s+(\w+)/).collect { it[1] }
        names.any { code =~ /\b${it}\s*\.dispose\(\)/ }
    }

    def "FR16: a kept box is disposed in sandbox/docker/src/main only by the settlement and its handle"() {
        when:
        def disposers = sources.findAll {
            disposesKeptBox(RepoSourceTree.code(it))
        }
        .collect { RepoSourceTree.relative(it) }
        .sort()

        then:
        disposers == KEPT_BOX_DISPOSERS.sort()
    }

    def "FR16: the kept-box disposal scan sees each shape it bans"() {
        expect:
        disposesKeptBox(code) == banned

        where:
        code || banned
        'boxes.forEach(KeptBox::dispose);' || true
        'for (KeptBox box : found) { box.dispose(); }' || true
        'KeptBox.rejected(docker, name).dispose();' || true
        'boxes.stream().map(KeptBox::name).forEach(this::dispose);' || false
        'KeptBox box = find(); helper.dispose();' || false
    }

    def "FR7: '#form' is spelled in sandbox/docker/src/main only by #owners"() {
        when:
        def spellers = sources.findAll {
            RepoSourceTree.code(it).contains(form)
        }
        .collect { RepoSourceTree.relative(it) }
        .sort()

        then:
        spellers == owners.sort()

        where:
        form || owners
        // the argv is built in one place and taken by the owner alone
        'guardLogs(' || [OWNER, ARGV]
        // no second docker logs read of any container: the argument is spelled by the builder alone
        '"logs"' || [ARGV]
        // the reader holds no count limit: the cap lives in the addon (D13, the denial-cap row)
        'MAX_EVENTS' || []
    }

    def "the production scan reached every module, and every listed denial reader with it"() {
        expect:
        production.size() >= RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        production.collect {
            RepoSourceTree.relative(it)
        }.containsAll(DENIAL_READERS.keySet())
    }

    def "FR14: an environment's denials are read in production only by the listed readers"() {
        when:
        def spellers = production.findAll {
            def code = RepoSourceTree.code(it)
            code.contains('readDenials(') || code.contains('::readDenials')
        }
        .collect { RepoSourceTree.relative(it) }
        .sort()

        then:
        spellers == DENIAL_READERS.keySet().sort()
    }

    // Scenario: sandbox/sandbox-egress / No second releaser exists
    def "FR21: the release of a bound environment is run in bootstrap/src/main only by BoundTry, which the scan reached"() {
        given:
        def bootstrap = production.findAll {
            RepoSourceTree.relative(it).startsWith('bootstrap/src/main/')
        }

        when:
        def releasers = bootstrap.findAll {
            RepoSourceTree.code(it).contains('.release().run(')
        }
        .collect { RepoSourceTree.relative(it) }

        then:
        bootstrap.collect { RepoSourceTree.relative(it) }.contains(TRY_END)
        releasers == [TRY_END]
    }
}
