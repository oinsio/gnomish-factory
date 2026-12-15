package com.github.oinsio.gnomish.sandbox.environment

import static com.github.oinsio.gnomish.sandbox.environment.GuardAddonHarness.connect
import static com.github.oinsio.gnomish.sandbox.environment.GuardAddonHarness.request

import com.fasterxml.jackson.databind.json.JsonMapper
import com.github.oinsio.gnomish.domain.engine.Finding
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * The declared pair of the addon's emitter ({@link GuardAddon#SCRIPT}, {@code _emit}) and the
 * Java reader ({@link GuardRecordParse}, into {@link GuardRecord}): the addon's own lines, captured
 * from its standard error through the committed hook harness, are read back to the same fields the
 * line carries, for every record type and every denial kind the addon writes (design D3, D12 of
 * fix-egress-denial-channel; FR1, FR2, NFR-S1).
 *
 * <p>The expected values come from the raw JSON line, decoded independently of the reader, so a
 * field the two ends name or shape differently fails here.
 */
class GuardRecordWireIdentitySpec extends Specification {

    static final String PROBE = EgressSelfCheckProbes.DENIED_PROBE_HOST
    static final JsonMapper MAPPER = JsonMapper.builder().build()

    @TempDir
    Path tmp

    /** The addon's settings with a cap of zero, so the first denial is suppressed and overflows. */
    static String zeroCapSettings() {
        MAPPER.writeValueAsString([probeHost: PROBE, denialCap: 0])
    }

    /** One step of the addon's hooks that makes it emit a record of {@code type}, and its settings. */
    static Map emitting(GuardRecord.Type type) {
        switch (type) {
            case GuardRecord.Type.DENY: return [step: connect('denied.example'), settings: EgressGuardConfig.settingsJson()]
            case GuardRecord.Type.SELF_CHECK: return [step: connect(PROBE), settings: EgressGuardConfig.settingsJson()]
            case GuardRecord.Type.OVERFLOW: return [step: connect('denied.example'), settings: zeroCapSettings()]
            default: throw new AssertionError("no step makes the addon emit ${type}: add one to the pair")
        }
    }

    /** The one record line a step wrote, asserted to be exactly one ASCII line, and its raw JSON. */
    static Map oneLine(Map answer) {
        String stderr = answer.stderr
        assert stderr.endsWith('\n') && stderr.count('\n') == 1: "not exactly one line: ${stderr}"
        assert stderr.chars().allMatch { it < 0x80 }: "not ASCII: ${stderr}"
        String line = stderr.substring(0, stderr.length() - 1)
        [line: line, raw: MAPPER.readValue(line, Map)]
    }

    /** The finding the reader is to build from a deny line's raw fields (UX3 of add-sandbox-core). */
    static Finding expectedFinding(Map raw) {
        String destination = raw.port == null ? raw.host : "${raw.host}:${raw.port}"
        String path = raw.path ?: ''
        new Finding(
                "egress denied: ${destination}",
                path.isEmpty() ? destination : destination + path,
                raw.method ? "kind=${raw.kind} method=${raw.method}" : "kind=${raw.kind}")
    }

    // FR2, D3, D12: every record type the reader knows is one the addon's emitter writes, read back alike
    def "FR2: the addon's line of type #type reads back to the record with the line's own fields"() {
        given:
        def emit = emitting(type)

        when:
        def answers = new GuardAddonHarness(tmp).run([emit.step], [], emit.settings)
        def captured = oneLine(answers[0])
        def raw = captured.raw
        def record = GuardRecordParse.parse(captured.line).orElseThrow {
            new AssertionError(captured.line)
        }

        then: 'the envelope is the one the reader requires, and its identity reads back unchanged'
        raw.gnomish == 'egress'
        raw.v == 1
        raw.type == type.wire()
        GuardRecord.Type.fromWire(raw.type as String) == Optional.of(type)
        record.start() == raw.start
        record.seq() == raw.seq as long

        and: "the type's own fields read back to the record's"
        switch (type) {
            case GuardRecord.Type.DENY:
                assert record instanceof GuardRecord.Deny
                assert record.finding() == expectedFinding(raw)
                break
            case GuardRecord.Type.SELF_CHECK:
                assert record instanceof GuardRecord.SelfCheck
                assert record.host() == raw.host
                break
            case GuardRecord.Type.OVERFLOW:
                assert record instanceof GuardRecord.Overflow
                assert record.suppressed() == raw.suppressed as long
                break
        }

        where:
        type << GuardRecord.Type.values()
    }

    // FR2, FR9, D8, D12: every denial kind the addon writes reads back to a finding of its own fields
    def "FR2: a deny line of kind #kind reads back to the finding its fields name"() {
        when:
        def captured = oneLine(new GuardAddonHarness(tmp).run([step])[0])
        def raw = captured.raw
        def record = GuardRecordParse.parse(captured.line).orElseThrow {
            new AssertionError(captured.line)
        }

        then:
        raw.type == GuardRecord.Type.DENY.wire()
        raw.kind == kind
        raw.host == host
        record instanceof GuardRecord.Deny
        (record as GuardRecord.Deny).finding() == expectedFinding(raw)

        where:
        kind | host | step
        'connect' | 'a.example' | connect('a.example', 8443)
        'http' | 'b.example' | request('b.example', 'POST', '/upload/part')
        'error' | '<unreadable>' | connect('c.example') + [raiseOnHost: true]
        'error' | '7' | request('ignored', 'GET', '/x') + [host: 7]
    }

    // NFR-S1, D3, D12: a quote or a line break in the request's text stays inside its field
    // Scenario: sandbox/sandbox-egress / A request's text cannot break a record's line
    def "NFR-S1: a host and a path carrying #what stay one record line and read back as sent"() {
        given:
        def host = "ev${text}il.example"
        def path = "/a${text}b"

        when:
        def answers = new GuardAddonHarness(tmp).run([
            connect(host),
            request(host, 'GET', path)
        ])
        def lines = answers.collect { oneLine(it) }
        def records = lines.collect {
            GuardRecordParse.parse(it.line).orElseThrow {
                new AssertionError(it.line)
            }
        }

        then: 'each record is one line whose fields hold the text, encoded on the wire and decoded back'
        lines*.raw*.host == [host, host]
        lines[1].raw.path == path
        lines.every { !it.line.contains('\n') && !it.line.contains('\r') }

        and: 'the reader reads each line back to the text that was sent'
        records.every { it instanceof GuardRecord.Deny }
        records[0].finding() == new Finding("egress denied: ${host}:443", "${host}:443", 'kind=connect')
        records[1].finding() == new Finding("egress denied: ${host}:80", "${host}:80${path}", 'kind=http method=GET')

        where:
        what | text
        'a quote' | '"'
        'a line break' | '\n'
        'a carriage return' | '\r\n'
        'a quoted new line' | '"\n{"gnomish":"egress"}'
    }
}
