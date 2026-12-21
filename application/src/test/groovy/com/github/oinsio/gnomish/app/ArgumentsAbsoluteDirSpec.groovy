package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.project.ProjectName
import java.nio.file.Path
import spock.lang.Specification

/**
 * FR7 of fix-operator-blockers: the {@code dir} component of every subcommand's arguments record
 * refuses a relative path at construction, so a directory that bypassed {@link
 * ArgumentsParsingSupport#projectDir} cannot reach any component (design D5, single-owner row
 * "enforced by"). {@link CliArgumentsContractSpec} pins the parser side; this spec pins the
 * record side, one row per record.
 */
class ArgumentsAbsoluteDirSpec extends Specification {

    private static final Map<String, Closure> RECORDS = [
        run : { Path d ->
            new RunArguments(d, new TaskSource.Inline('t'), null, null, RunArguments.Mode.GIT, null, null, false, null)
        },
        take : { Path d ->
            new TakeArguments(d, [], null, false, false)
        },
        serve : { Path d -> new ServeArguments(d, null, false, false, null) },
        status : { Path d -> new StatusArguments(d, null, false) },
        usage : { Path d ->
            new UsageArguments(d, 'task-1', UsageArguments.Rendering.TEXT)
        },
        admit : { Path d -> new AdmitArguments(d, 'task-1') },
        board : { Path d -> new BoardArguments(d, false, 50) },
        dashboard: { Path d -> new DashboardArguments(d, null, false) },
        project : { Path d ->
            new ProjectArguments(ProjectArguments.Verb.ADD, new ProjectName('widgets'), d)
        },
        doctor : { Path d -> new DoctorArguments(d, false, false) },
    ]

    def "FR7: the #name arguments record refuses a relative directory, naming it"() {
        when:
        RECORDS[name].call(Path.of('widgets'))

        then:
        def e = thrown(IllegalArgumentException)
        e.message == 'project directory must be absolute: widgets'

        where:
        name << RECORDS.keySet()
    }

    def "FR7: the #name arguments record keeps an absolute directory as given"() {
        given:
        Path dir = Path.of('').toAbsolutePath().resolve('widgets')

        expect:
        RECORDS[name].call(dir).dir() == dir

        where:
        name << RECORDS.keySet()
    }

    /**
     * Subcommands whose record has no directory: the conformance kit (FR12 of define-executor-contract)
     * and the box inventory (FR18 of model-task-run-aggregate) work in no project.
     */
    private static final Set<String> PROJECTLESS = ['executor', 'boxes'] as Set

    def "FR7: a record exists here for every subcommand that works in a directory"() {
        expect:
        RECORDS.keySet() + PROJECTLESS == Subcommand.values().collect {
            it.name().toLowerCase()
        } as Set
        !ExecutorVerifyArguments.recordComponents*.name.contains('dir')
        !BoxesArguments.recordComponents*.name.contains('dir')
    }

    def "FR2 of add-doctor-command: --dir names the directory exactly when it is given: #args"() {
        expect:
        ArgumentsParsingSupport.namesDir(new org.springframework.boot.DefaultApplicationArguments(args as String[])) == named

        where:
        args || named
        [
            'doctor',
            '--dir=/src/widgets'
        ] || true
        ['doctor'] || false
        ['doctor', '--online'] || false
    }
}
