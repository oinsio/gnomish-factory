package com.github.oinsio.gnomish.app

/**
 * Small docker helpers the container-mode E2E specs share: listing and
 * force-removing the Docker objects of one task key (box, guard, judge and
 * verification boxes, volumes, networks), so cleanup never leaks objects into
 * later specs whatever a test's outcome.
 */
class ContainerE2eDocker {

    /** All existing factory object names carrying {@code key} (box/guard/vol/net, role suffixes included). */
    static List<String> taskObjects(String key) {
        def names = []
        [
            [
                'ps',
                '-a',
                '--format',
                '{{.Names}}'
            ],
            [
                'volume',
                'ls',
                '--format',
                '{{.Name}}'
            ],
            [
                'network',
                'ls',
                '--format',
                '{{.Name}}'
            ],
        ].each { args ->
            names.addAll(run(args).readLines().findAll {
                it.contains(key) && it.startsWith('gnomish-')
            })
        }
        names
    }

    /**
     * The name of the round box's object of {@code kind} ({@code box}, {@code guard}, {@code vol},
     * {@code net}) for {@code key}: every name carries a suffix its creation minted (design D12 of
     * harden-verification-integrity), so a spec reads it off the runtime instead of spelling it.
     * The newest when several exist; a name no object carries when none does.
     */
    static String named(String kind, String key) {
        def listing = kind in ['box', 'guard'] ? [
            'ps',
            '-a',
            '--format',
            '{{.Names}}'
        ]
        : [
            kind == 'vol' ? 'volume' : 'network',
            'ls',
            '--format',
            '{{.Name}}'
        ]
        def own = ~('^gnomish-' + kind + '-' + java.util.regex.Pattern.quote(key) + '-[a-z0-9]+$')
        run(listing).readLines().find {
            it ==~ own
        } ?: "gnomish-${kind}-${key}-none".toString()
    }

    /** Force-removes every factory object of {@code key}; idempotent, best-effort. */
    static void removeTaskObjects(String key) {
        run([
            'ps',
            '-a',
            '--format',
            '{{.Names}}'
        ]).readLines()
        .findAll { it.contains(key) && it.startsWith('gnomish-') }
        .each { run(['rm', '-f', it]) }
        run([
            'volume',
            'ls',
            '--format',
            '{{.Name}}'
        ]).readLines()
        .findAll { it.contains(key) && it.startsWith('gnomish-') }
        .each { run(['volume', 'rm', '-f', it]) }
        run([
            'network',
            'ls',
            '--format',
            '{{.Name}}'
        ]).readLines()
        .findAll { it.contains(key) && it.startsWith('gnomish-') }
        .each { run(['network', 'rm', it]) }
    }

    /** Runs {@code docker exec} in a task box as the gnome user; returns merged output. */
    static String execInBox(String containerName, String script) {
        run([
            'exec',
            containerName,
            'sh',
            '-c',
            script
        ])
    }

    /** Force-removes one container by name, leaving its volume and network behind as remnants. */
    static void removeContainer(String containerName) {
        run(['rm', '-f', containerName])
    }

    /** Removes one volume by name, leaving the rest of its environment behind. */
    static void removeVolume(String volumeName) {
        run([
            'volume',
            'rm',
            '-f',
            volumeName
        ])
    }

    /** Runs {@code docker stop} on a container, as the owner stops a round box after its harvest. */
    static void stop(String containerName) {
        run(['stop', containerName])
    }

    /** Runs {@code docker start} on a container. */
    static void start(String containerName) {
        run(['start', containerName])
    }

    /** Whether the named container currently exists (running or stopped). */
    static boolean containerExists(String containerName) {
        run([
            'ps',
            '-a',
            '--format',
            '{{.Names}}'
        ]).readLines().contains(containerName)
    }

    /** Whether the named container is currently running. */
    static boolean containerRunning(String containerName) {
        run([
            'inspect',
            '-f',
            '{{.State.Running}}',
            containerName
        ]).trim() == 'true'
    }

    /** The named container's full id — the identity a guard's denial cursor names as its source. */
    static String containerId(String containerName) {
        run([
            'inspect',
            '-f',
            '{{.Id}}',
            containerName
        ]).trim()
    }

    /** The runtime's own labels of one factory object, the factory's keys only. */
    static Map<String, String> factoryLabelsOf(String name) {
        def field = name.startsWith('gnomish-vol-') || name.startsWith('gnomish-net-') ? '.Labels' : '.Config.Labels'
        def kind = name.startsWith('gnomish-vol-') ? ['volume'] : name.startsWith('gnomish-net-') ? ['network'] : []
        def inspect = ['docker'] + kind + [
            'inspect',
            '-f',
            '{{range $k, $v := ' + field + '}}{{$k}}={{$v}}\n{{end}}',
            name
        ]
        def process = inspect.execute()
        def out = process.text
        assert process.waitFor() == 0: "${inspect} failed"
        out.readLines().findAll {
            it.startsWith('com.github.oinsio.gnomish.')
        }.collectEntries { String line ->
            [(line.substring(0, line.indexOf('='))): line.substring(line.indexOf('=') + 1)]
        }
    }

    private static String run(List<String> args) {
        def process = new ProcessBuilder((['docker'] + args) as String[]).redirectErrorStream(true).start()
        String output = new String(process.inputStream.readAllBytes(), 'UTF-8')
        process.waitFor()
        output
    }
}
