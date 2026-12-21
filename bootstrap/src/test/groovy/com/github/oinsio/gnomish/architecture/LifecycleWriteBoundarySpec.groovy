package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Specification

/**
 * FR14, G7 of model-task-run-aggregate (design D12, row "{@code TaskRun.handle}, what a lifecycle
 * event changes"; D17, D20, D23): the task run is asked what a lifecycle event changes in exactly
 * two places, and the outcome of a task is composed into a {@code task.json} only from its answer.
 *
 * <ul>
 *   <li>{@code .handle(} on a {@code TaskRun} appears in the production Java of every module in
 *       exactly {@code LifecycleWrite}, the one write both task repositories go through, and {@code
 *       InMemoryLifecycleEvents}, the in-place run's medium in memory (D23). A caller that asked the
 *       run itself would decide beside the write, the preview the first form of D17 had and D20
 *       removed. A file counts when its code calls {@code .handle(} and names the type {@code
 *       TaskRun}: the other {@code handle} methods of the build (a take's outcome dispatch, an abort
 *       fuse) live in files that never name the run.
 *   <li>In {@code adapters/git/src/main} no file but {@code LifecycleWrite}, the mapper {@code
 *       TaskJsonMapper} and the document {@code TaskJsonDto} builds a {@code task.json} with an
 *       outcome. Building one means constructing a {@code TaskOutcomeDto} or a {@code TaskJsonDto},
 *       or calling {@code TaskJsonMapper.toDto}, the one entry of the mapper that maps an outcome,
 *       taken from a task run. {@code TaskJsonDto} is listed because its withers carry the
 *       registered outcome verbatim into the receipt and the denials commit; they compose no
 *       outcome. The two repositories build a document only at the task's birth, through {@code
 *       TaskJsonMapper.birth}, which takes no outcome (task 9.8). Until task 9.6 both {@code
 *       recordOutcome} bodies composed the outcome, the last escalation and the mark themselves,
 *       and until task 9.8 the birth went through a {@code toDto} that took an outcome.
 * </ul>
 *
 * <p>Comments are stripped, so a javadoc may still say where the rule used to be. Each allowed file
 * is asserted reached, so a renamed or moved owner fails the gate rather than shrinking it.
 */
class LifecycleWriteBoundarySpec extends Specification {

    private static final String LIFECYCLE_WRITE =
    'adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git/LifecycleWrite.java'

    /** The two files of design D23 that may ask the task run, and no other. */
    private static final List<String> ASKING = [
        LIFECYCLE_WRITE,
        'adapters/src/main/java/com/github/oinsio/gnomish/adapter/engine/InMemoryLifecycleEvents.java',
    ]

    /** The files of the git adapter that may build a {@code task.json} with an outcome. */
    private static final List<String> COMPOSING = [
        LIFECYCLE_WRITE,
        'adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git/state/TaskJsonDto.java',
        'adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git/state/TaskJsonMapper.java',
    ]

    private static List<File> productionJava(String prefix = '') {
        RepoSourceTree.productionSources { String path ->
            path.startsWith(prefix) && path.endsWith('.java')
        }
    }

    // FR14, D12, D23: no caller decides beside the write
    def "D23: the task run is asked what an event changes in LifecycleWrite and InMemoryLifecycleEvents alone"() {
        given: 'the production Java of every module, comments stripped'
        def sources = productionJava()

        expect: 'the scan reached the tree, and both allowed files'
        sources.size() >= RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        def paths = sources.collect { RepoSourceTree.relative(it) }
        ASKING.every { paths.contains(it) }

        and: 'the files that ask the run are exactly the two'
        sources.findAll {
            asksRun(RepoSourceTree.code(it))
        }.collect {
            RepoSourceTree.relative(it)
        }.sort() == ASKING.sort()
    }

    // FR14, D17: the outcome reaches task.json only through the run's answer
    def "D17: in the git adapter only LifecycleWrite, the mapper and the document build a task.json with an outcome"() {
        given: 'the production Java of the git adapter, comments stripped'
        def sources = productionJava('adapters/git/src/main/')

        expect: 'the scan reached the adapter, and every allowed file'
        sources.size() > 100
        def paths = sources.collect { RepoSourceTree.relative(it) }
        COMPOSING.every { paths.contains(it) }

        and: 'the files that compose an outcome are exactly the three'
        sources.findAll {
            composesOutcome(RepoSourceTree.code(it))
        }.collect {
            RepoSourceTree.relative(it)
        }.sort() ==
        COMPOSING.sort()
    }

    // The detectors are the gate: over a clean tree they find only the allowed files, so these say
    //     they would find a new site, and leave the shapes that are none alone.
    def "the run detector: #shape"() {
        expect:
        asksRun(RepoSourceTree.stripComments(source)) == detected

        where:
        shape | source || detected
        'a call on a run' | 'TaskRun run = read.run(state);\nreturn run.handle(command);' || true
        'a chained call' | 'import x.TaskRun;\nreturn branch.run(state).handle(new RunCommand.ReturnWithoutReply());' || true
        'another handle' | 'return dispatch.handle(outcome);' || false
        'the declaration' | 'public final class TaskRun {\n public RunChange handle(RunCommand command) {' || false
        'a javadoc mention' | '/** asks {@link TaskRun#handle} */\nclass Foo {}' || false
        'a commented call' | 'TaskRun run = null; // run.handle(command)' || false
    }

    def "the outcome detector: #shape"() {
        expect:
        composesOutcome(RepoSourceTree.stripComments(source)) == detected

        where:
        shape | source || detected
        'an outcome DTO' | 'var dto = new TaskOutcomeDto.Escalated("escalated", report);' || true
        'a document' | 'return new TaskJsonDto(1, id, title, body, at, base, decisions, outcome, last, mark, r, k, s, d);' || true
        'a mapping of a run' | 'String json = serialize(taskId, TaskJsonMapper.toDto(read, after), event);' || true
        'a mapping across lines' | 'String json = TaskJsonMapper\n .toDto(read, after);' || true
        'a method reference' | 'BiFunction<TaskRecord, TaskRun, TaskJsonDto> map = TaskJsonMapper::toDto;' || true
        'a birth' | 'TaskJsonDto dto = TaskJsonMapper.birth(\n new TaskRecord(context, base, now, null, null, false, pin, List.of()));' || false
        'a wither' | 'return committed.dto().withTrackerWritePending(null);' || false
        'a reading' | 'TaskRecord read = TaskJsonMapper.fromDto(committed.dto());' || false
        'a commented mapping' | '// TaskJsonMapper.toDto(read, after)' || false
    }

    private static boolean asksRun(String code) {
        code =~ /\.\s*handle\s*\(/ && code =~ /(?<![\w$])TaskRun(?![\w$])/
    }

    private static boolean composesOutcome(String code) {
        code =~ /new\s+TaskOutcomeDto\s*\./ || code =~ /new\s+TaskJsonDto\s*\(/ ||
                code =~ /TaskJsonMapper\s*(\.\s*toDto\s*\(|::\s*toDto(?![\w$]))/
    }
}
