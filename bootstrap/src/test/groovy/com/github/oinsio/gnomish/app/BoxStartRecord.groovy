package com.github.oinsio.gnomish.app

/**
 * What the daemon itself recorded about a container's starts, for the specs asserting that a stopped
 * box is never started again (ADR 0021, decision 2): its last start, and the start events the daemon
 * logged for its name between two moments of its own clock — which outlive the container's removal.
 */
final class BoxStartRecord {

    private BoxStartRecord() {}

    /** The daemon's clock now, to the nanosecond, as {@code docker events} reads a bound. */
    static String now() {
        docker([
            'info',
            '--format',
            '{{.SystemTime}}'
        ]).trim()
    }

    /** When the named container last started: unchanged for as long as nothing starts it again. */
    static String startedAt(String container) {
        docker([
            'inspect',
            '-f',
            '{{.State.StartedAt}}',
            container
        ]).trim()
    }

    /** How often the daemon started the named container since {@code since} ({@link #now}), removed or not. */
    static int startsSince(String container, String since) {
        def args = [
            'events',
            '--since',
            since,
            '--until',
            now(),
            '--filter',
            'event=start'
        ]
        args += [
            '--filter',
            'container=' + container,
            '--format',
            '{{.Actor.ID}}'
        ]
        docker(args).readLines().findAll { !it.isBlank() }.size()
    }

    private static String docker(List<String> args) {
        def process = new ProcessBuilder((['docker'] + args) as String[]).start()
        String output = new String(process.inputStream.readAllBytes(), 'UTF-8')
        String error = new String(process.errorStream.readAllBytes(), 'UTF-8')
        assert process.waitFor() == 0: "docker ${args} failed: ${error}"
        output
    }
}
