package com.github.oinsio.gnomish.sandbox.environment

import com.fasterxml.jackson.databind.json.JsonMapper
import com.github.oinsio.gnomish.testfixtures.TestChildEnvironment
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.TimeUnit

/**
 * Runs the guard addon's own hooks — {@link GuardAddon#SCRIPT}, unmodified, over the settings
 * {@link EgressGuardConfig#settingsJson} renders — through the committed harness {@code
 * egress-guard/hook-harness.py}, which stands in for mitmproxy and the config mount and captures
 * what the addon writes on its standard error (design D12 of fix-egress-denial-channel).
 *
 * <p>Each step is a map the harness reads: {@code [load: true]} loads the addon again, as a fresh
 * start of the guard; any other step is one flow through one hook ({@link #connect}, {@link
 * #request}). Each answer is the harness's line for its step: the response the addon set, an
 * exception that left the hook, and the addon's standard error during the step.
 */
final class GuardAddonHarness {

    /** The real guard's refusal body, as the addon sets it on every denied flow. */
    static final String REFUSAL_BODY = 'gnomish egress guard: destination not allowlisted\n'

    private static final JsonMapper MAPPER = JsonMapper.builder().build()

    private final Path workDir

    GuardAddonHarness(Path workDir) {
        this.workDir = workDir
    }

    /** A flow through the CONNECT hook to {@code host}. */
    static Map connect(String host, int port = 443) {
        [hook: 'http_connect', host: host, port: port]
    }

    /** A plain-HTTP flow through the request hook. */
    static Map request(String host, String method = 'GET', String path = '/') {
        [hook: 'request', host: host, port: 80, method: method, path: path]
    }

    /** A fresh load of the addon: the guard started again. */
    static Map restart() {
        [load: true]
    }

    /** Runs {@code steps} over one load of the addon (and one more per restart step). */
    List<Map> run(List<Map> steps, List<String> allowlist = [], String settings = EgressGuardConfig.settingsJson()) {
        def input = Files.createTempFile(workDir, 'hooks', '.json')
        Files.writeString(input, MAPPER.writeValueAsString([
            script : GuardAddon.SCRIPT,
            allowlist: EgressGuardConfig.allowlistJson(allowlist),
            settings : settings,
            steps : steps
        ]))
        def out = Files.createTempFile(workDir, 'hooks', '.out')
        def err = Files.createTempFile(workDir, 'hooks', '.err')
        def harness = Paths.get(getClass().getResource('/egress-guard/hook-harness.py').toURI())
        def builder = new ProcessBuilder(['python3', harness.toString()])
        .redirectInput(input.toFile())
        .redirectOutput(out.toFile())
        .redirectError(err.toFile())
        TestChildEnvironment.cleared(builder)
        def process = builder.start()
        assert process.waitFor(120, TimeUnit.SECONDS): 'the hook harness did not finish'
        assert process.exitValue() == 0: Files.readString(err)
        Files.readAllLines(out).collect { MAPPER.readValue(it, Map) }
    }

    /** Every line the addon wrote on its standard error across {@code answers}, in order. */
    static List<String> recordLines(List<Map> answers) {
        answers.collectMany { (it.stderr as String).readLines() }
    }

    /** The addon's lines read back by the Java reader; a line it drops fails the caller's spec. */
    static List<GuardRecord> records(List<Map> answers) {
        recordLines(answers).collect { line ->
            GuardRecordParse.parse(line).orElseThrow {
                new AssertionError("not a record: " + line)
            }
        }
    }
}
