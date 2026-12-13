package com.github.oinsio.gnomish.sandbox.environment

import com.fasterxml.jackson.databind.ObjectMapper

/**
 * Record lines as the guard's addon renders them, for the specs of {@link GuardRecordParse} and
 * {@link GuardRecords}.
 */
final class GuardRecordLines {

    static final String START = '0123456789abcdef0123456789abcdef'

    private static final ObjectMapper MAPPER = new ObjectMapper()

    private static final Map<String, Map> FIELDS = [
        deny : [kind: 'http', host: 'evil.example.com', port: 80, method: 'POST', path: '/exfil'],
        selfcheck: [kind: 'connect', host: 'probe.invalid', port: 443],
        overflow : [suppressed: 4],
    ]

    private GuardRecordLines() {}

    /**
     * A record line: the envelope (sequence number 7), then the type's own fields; an override
     * whose value is null removes that field.
     */
    static String line(String type, Map overrides = [:]) {
        Map record = [gnomish: 'egress', v: 1, start: START, seq: 7, type: type]
        record.putAll(FIELDS.getOrDefault(type, [:]))
        record.putAll(overrides)
        MAPPER.writeValueAsString(record.findAll { it.value != null })
    }

    /** A {@code deny} record line numbered {@code seq} of {@code start}. */
    static String deny(long seq, String start = START) {
        line('deny', [seq: seq, start: start])
    }

    /** The lines as one stream, each ended by a line break, as {@code docker logs} prints them. */
    static String lines(List<String> all) {
        all.join('\n') + '\n'
    }

    static Optional<GuardRecord> parse(String line) {
        GuardRecordParse.parse(line)
    }
}
