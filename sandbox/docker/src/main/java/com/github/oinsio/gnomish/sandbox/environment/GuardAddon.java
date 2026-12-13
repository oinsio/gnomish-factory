package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.httpegress.EgressEntries;

/**
 * The egress guard's mitmproxy addon, Python text that {@link EgressGuardConfig} renders into the
 * guard's read-only config mount as {@value EgressGuardConfig#SCRIPT_FILE} (design D4, FR7 of
 * add-sandbox-core).
 *
 * <p>The addon enforces the default-deny allowlist at the CONNECT/plain-HTTP boundary and forwards
 * TLS bytes unmodified ({@code ignore_connection} on every ClientHello): SNI/CONNECT mode, no TLS
 * opening (NG1 of add-sandbox-core).
 *
 * <p><b>The record stream</b> (design D1, D3 of fix-egress-denial-channel). Every record the addon
 * writes goes through its one emitter, {@code _emit(type, fields)}: one {@code json.dumps} line on
 * the guard's standard error, flushed, under the envelope {@link GuardRecordParse} reads —
 * {@code gnomish} the literal {@code egress}, {@code v} 1, {@code start} the 32 lower-case hex
 * digits {@code secrets.token_hex(16)} minted when the addon loaded, {@code seq} counted from 1
 * within that start, {@code type} the record's type — then the type's own fields. {@code
 * json.dumps} escapes every non-ASCII character and every line break, so a request's text cannot
 * end a record's line. Nothing is written to standard output: that stream is mitmdump's.
 *
 * <p><b>The probe and the cap</b> (design D6, D7, D9). The addon reads its two parameters from
 * {@value EgressGuardConfig#SETTINGS_FILE} at load. The first denial of {@code probeHost} in a
 * start is written as a {@code selfcheck} record, and every later one as an ordinary {@code deny}:
 * every start is followed by the self-check, so that first denial is the factory's. At most {@code
 * denialCap} {@code deny} records are written per start; each further denial is still refused,
 * counted as suppressed, and written as an {@code overflow} record carrying the count only when
 * the count is a power of two, so ten thousand suppressed denials are fourteen records.
 *
 * <p><b>Refusal first, and fail closed</b> (design D8; FR9, NFR-S3). A denied flow's refusal is
 * set before its record is written, and a record that cannot be written is swallowed: the
 * sequence number was taken first, so the reader counts the gap, and the refusal stands. A decision
 * of {@code http_connect} or {@code request} that raises gets the same refusal and a {@code deny}
 * record of kind {@code error}, whose host is {@code <unreadable>} when the request could not
 * tell its own — never an established tunnel to a destination nobody checked.
 *
 * <p>Kept in sync with {@link EgressEntries}: the addon's {@code _allowed} matches the {@code
 * sandbox} subset by hand — an exact host by equality, {@code *.suffix} as a suffix that never
 * matches the apex — and must answer exactly as {@link EgressEntries#namesHost} does for every
 * name. The addon runs in the guard container, in Python, where no Java class can: a classpath
 * barrier, so the pair is declared rather than shared (design D8, D16 of
 * migrate-verify-to-executor-contract). {@code EgressGuardMatcherIdentitySpec} drives both matchers
 * over one table of names.
 *
 * <p>Kept in sync with {@link GuardRecord}: the envelope {@code _emit} writes and each record
 * type's fields ({@code deny} with {@code kind}, {@code host}, {@code port}, and {@code method} and
 * {@code path} for kind {@code http}; {@code selfcheck} with {@code host}; {@code overflow} with
 * {@code suppressed}) are exactly what {@link GuardRecord.Type} and {@link GuardRecordParse} read.
 * The script's header comment names the same pair; {@code GuardRecordWireIdentitySpec} runs this
 * emitter for every type and denial kind and reads each line back to the same fields (design D12
 * of fix-egress-denial-channel).
 *
 * <p>Implements FR7, NFR-O1 of add-sandbox-core; FR17 of migrate-verify-to-executor-contract; FR1,
 * FR2, FR5, FR8, FR9, NFR-S1, NFR-S2, NFR-S3, NFR-R3, NFR-C1 of fix-egress-denial-channel.
 */
final class GuardAddon {

    /**
     * The addon's text. Package-private so {@code EgressGuardMatcherIdentitySpec} runs its matcher;
     * never assembled from data.
     */
    static final String SCRIPT = """
            \"\"\"Gnomish egress guard: default-deny allowlist, SNI/CONNECT mode, no TLS opening.\"\"\"

            # Kept in sync with EgressEntries (module :httpegress): _allowed matches the sandbox
            # subset of the one egress grammar -- an exact host by equality, *.suffix as a suffix
            # that never matches the apex -- exactly as EgressEntries.namesHost does.
            #
            # Kept in sync with GuardRecord (module :sandbox:docker): the envelope _emit writes
            # (gnomish, v, start, seq, type) and each type's fields -- deny: kind (connect, http,
            # error), host, port, and method and path for http; selfcheck: host; overflow:
            # suppressed -- are exactly what GuardRecord.Type and GuardRecordParse read.
            # GuardRecordWireIdentitySpec reads every type and kind back to the same fields.

            import json
            import secrets
            import sys

            from mitmproxy import http

            START = secrets.token_hex(16)
            _seq = 0

            with open("/gnomish-guard/allowlist.json", encoding="utf-8") as f:
                _entries = [e.lower() for e in json.load(f)]
            EXACT = {e for e in _entries if not e.startswith("*.")}
            SUFFIXES = tuple(e[1:] for e in _entries if e.startswith("*."))

            with open("/gnomish-guard/settings.json", encoding="utf-8") as f:
                _settings = json.load(f)
            PROBE_HOST = _settings["probeHost"].lower()
            DENIAL_CAP = int(_settings["denialCap"])
            _probe_typed = False
            _denials = 0
            _suppressed = 0
            # The host of an error record whose request could not tell its own: never a host name.
            UNREADABLE_HOST = "<unreadable>"


            def _allowed(host: str) -> bool:
                h = host.lower()
                return h in EXACT or (SUFFIXES != () and h.endswith(SUFFIXES))


            def _emit(record_type: str, fields: dict) -> None:
                \"\"\"One record: one ASCII-only JSON line on standard error, numbered within this start.\"\"\"
                global _seq
                _seq += 1
                record = {"gnomish": "egress", "v": 1, "start": START, "seq": _seq, "type": record_type}
                record.update(fields)
                sys.stderr.write(json.dumps(record) + "\\n")
                sys.stderr.flush()


            def _record(fields: dict) -> None:
                \"\"\"A denial's record: the probe typed once per start, then the cap.\"\"\"
                global _probe_typed, _denials, _suppressed
                if not _probe_typed and fields["host"].lower() == PROBE_HOST:
                    _probe_typed = True
                    _emit("selfcheck", fields)
                elif _denials < DENIAL_CAP:
                    _denials += 1
                    _emit("deny", fields)
                else:
                    _suppressed += 1
                    if _suppressed & (_suppressed - 1) == 0:
                        _emit("overflow", {"suppressed": _suppressed})


            def _refuse(flow) -> None:
                flow.response = http.Response.make(403, b"gnomish egress guard: destination not allowlisted\\n")


            def _attempt(fields_of) -> None:
                \"\"\"Writes a denial's record if it can: a failure here never undoes the refusal already set.\"\"\"
                try:
                    _record(fields_of())
                except Exception:
                    pass  # the sequence number was taken before the write; the reader counts the gap


            def _deny(flow, kind: str) -> None:
                _refuse(flow)

                def denied():
                    record = {"kind": kind, "host": flow.request.host, "port": flow.request.port}
                    if kind == "http":
                        record["method"] = flow.request.method
                        record["path"] = flow.request.path
                    return record

                _attempt(denied)


            def _read(read, fallback):
                try:
                    return read()
                except Exception:
                    return fallback


            def _fail_closed(flow) -> None:
                \"\"\"A decision that raised: the same refusal, and a deny record of kind error.\"\"\"
                _refuse(flow)
                _attempt(lambda: {
                    "kind": "error",
                    "host": _read(lambda: str(flow.request.host), UNREADABLE_HOST) or UNREADABLE_HOST,
                    "port": _read(lambda: flow.request.port, None),
                })


            def http_connect(flow):
                try:
                    if not _allowed(flow.request.host):
                        _deny(flow, "connect")
                except Exception:
                    _fail_closed(flow)


            def request(flow):
                try:
                    if flow.response is None and not _allowed(flow.request.host):
                        _deny(flow, "http")
                except Exception:
                    _fail_closed(flow)


            def tls_clienthello(data):
                data.ignore_connection = True
            """;

    private GuardAddon() {}
}
