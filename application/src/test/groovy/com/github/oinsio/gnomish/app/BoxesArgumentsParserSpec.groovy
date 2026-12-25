package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.run.BoxScope
import java.time.Duration
import spock.lang.Specification

/**
 * FR18, FR19, UX5 of model-task-run-aggregate (design D21): {@code gnomish boxes} lists with the
 * scope a removal takes, or the whole host; {@code gnomish boxes rm} takes exactly one scope, an
 * age, the inclusion of running boxes and a dry run; anything else is a usage error.
 */
class BoxesArgumentsParserSpec extends Specification implements ApplicationArgumentsFixture {

    private static BoxesArguments parse(String... raw) {
        new BoxesArgumentsParser().parse(args(raw))
    }

    def "FR18: a listing with no scope lists the whole host, and a given task, project or age narrows it"() {
        when:
        def parsed = parse(raw as String[])

        then:
        !parsed.remove()
        !parsed.dryRun()
        !parsed.selection().includeRunning()
        parsed.selection().scope().class == scope
        parsed.selection().olderThan() == olderThan
        parsed.json() == json

        where:
        raw || scope | olderThan | json
        ['boxes'] || BoxScope.WholeHost | null | false
        ['boxes', '--json'] || BoxScope.WholeHost | null | true
        ['boxes', '--older-than=2h'] || BoxScope.WholeHost | Duration.ofHours(2) | false
        ['boxes', '--project=p1'] || BoxScope.WholeProject | null | false
        [
            'boxes',
            '--task=t1',
            '--project=p1'
        ] || BoxScope.OneTask | null | false
    }

    def "FR19: a removal takes its scope, its age, the inclusion of running boxes, the dry run and --json"() {
        when:
        def parsed = parse('boxes', 'rm', '--all', '--older-than=30d', '--include-running', '--dry-run', '--json')

        then:
        parsed.remove()
        parsed.selection().scope() instanceof BoxScope.WholeHost
        parsed.selection().olderThan() == Duration.ofDays(30)
        parsed.selection().includeRunning()
        parsed.dryRun()
        parsed.json()

        when:
        def plain = parse('boxes', 'rm', '--task=t1')

        then:
        (plain.selection().scope() as BoxScope.OneTask).task() == 't1'
        (plain.selection().scope() as BoxScope.OneTask).project() == null
        plain.selection().olderThan() == null
        !plain.selection().includeRunning()
        !plain.dryRun()
        !plain.json()
    }

    def "FR19: an age is a whole number and one of the units s, m, h and d"() {
        expect:
        parse('boxes', 'rm', '--all', "--older-than=${value}".toString()).selection().olderThan() == age

        where:
        value || age
        '45s' || Duration.ofSeconds(45)
        '30m' || Duration.ofMinutes(30)
        '12h' || Duration.ofHours(12)
        '7d' || Duration.ofDays(7)
        '0d' || Duration.ZERO
    }

    def "FR19: a malformed age is a usage error naming the value: #value"() {
        when:
        parse('boxes', 'rm', '--all', "--older-than=${value}".toString())

        then:
        def refused = thrown(UsageException)
        refused.message.contains("got '${value}'")
        refused.message.contains('--older-than')

        where:
        value << [
            '7',
            'd',
            '7w',
            '-7d',
            '7 d',
            'P7D',
            '1.5h'
        ]
    }

    // Scenario: sandbox/sandbox-lifecycle / A scope is exactly one
    def "FR19: a removal with no scope, or two scopes that do not narrow each other, is a usage error: #why"() {
        when:
        parse(raw as String[])

        then:
        def refused = thrown(UsageException)
        refused.message.contains(word)

        where:
        why | raw || word
        'no scope' | ['boxes', 'rm'] || 'a scope is required'
        'no scope but an age' | [
            'boxes',
            'rm',
            '--older-than=7d'
        ] || 'a scope is required'
        '--all and a task' | [
            'boxes',
            'rm',
            '--all',
            '--task=t1'
        ] || '--all cannot'
        '--all and a project' | [
            'boxes',
            'rm',
            '--all',
            '--project=p1'
        ] || '--all cannot'
        'a blank task' | ['boxes', 'rm', '--task= '] || '--task needs'
    }

    def "FR19: an option the form does not take is a usage error naming the form: #raw"() {
        when:
        parse(raw as String[])

        then:
        def refused = thrown(UsageException)
        refused.message.startsWith("unknown option --${option} for 'gnomish ${form}'")

        where:
        raw || option | form
        ['boxes', '--all'] || 'all' | 'boxes'
        ['boxes', '--dry-run'] || 'dry-run' | 'boxes'
        ['boxes', '--include-running'] || 'include-running' | 'boxes'
        [
            'boxes',
            'rm',
            '--all',
            '--force'
        ] || 'force' | 'boxes rm'
        [
            'boxes',
            'rm',
            '--all',
            '--yes'
        ] || 'yes' | 'boxes rm'
    }

    def "FR19: a verb other than rm is a usage error naming the two forms"() {
        when:
        parse(raw as String[])

        then:
        def refused = thrown(UsageException)
        refused.message.contains("'gnomish boxes' and 'gnomish boxes rm'")

        where:
        raw << [
            ['boxes', 'clean'],
            [
                'boxes',
                'rm',
                'extra',
                '--all'
            ]
        ]
    }

    def "FR19: a switch given a value is a usage error"() {
        when:
        parse('boxes', 'rm', '--all=false')

        then:
        thrown(UsageException)
    }
}
