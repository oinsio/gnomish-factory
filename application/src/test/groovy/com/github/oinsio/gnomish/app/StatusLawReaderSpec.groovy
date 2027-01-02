package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.git.TaskRecord
import com.github.oinsio.gnomish.app.port.pipeline.BoundTaskTier
import com.github.oinsio.gnomish.app.port.pipeline.PipelineSource
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.pipeline.ConfigError
import com.github.oinsio.gnomish.domain.pipeline.LoadOutcome
import com.github.oinsio.gnomish.gitobjects.GitObjectsException
import com.github.oinsio.gnomish.status.LawReadings
import com.github.oinsio.gnomish.status.StatusLawReading
import com.github.oinsio.gnomish.status.StatusTransitionsFixture
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification

/**
 * The law reading of {@code gnomish status <task>}, one feature for each answer the pipeline port
 * gives (design D21 of add-signal-transitions). {@link StatusTaskLawSpec} drives the same reader over
 * real repositories.
 *
 * <p>Implements FR16, UX4 of add-signal-transitions (task 4.5).
 */
class StatusLawReaderSpec extends Specification {

    private static final Path CLONE = Path.of('/clone')

    private static final TaskRecord RECORD = new TaskRecord(StatusTransitionsFixture.CONTEXT, 'abc', Instant.EPOCH, null, null, false,
    new BasePin('release/1.18', BaseRefKind.BRANCH, BaseRule.REPOSITORY_DEFAULT_BRANCH), [])

    PipelineSource source = Mock(PipelineSource)
    def reader = new StatusLawReader(source)

    def "FR16: a law that loads is read once, through the binding a manual resume makes, and names its commit"() {
        when:
        def reading = reader.read(CLONE, RECORD)

        then:
        1 * source.bindTaskTier(new LawBinding.AtRef(CLONE, 'refs/heads/release/1.18')) >>
                new BoundTaskTier(new LoadOutcome.Loaded(LawReadings.LAW), LawReadings.COMMIT)
        0 * source._
        reading == LawReadings.AT_COMMIT
    }

    def "D21: a law that does not load says how many problems it has and the first of them: #count"() {
        given:
        source.bindTaskTier(_) >> new BoundTaskTier(new LoadOutcome.Invalid(errors), LawReadings.COMMIT)

        expect:
        reason() == "the pipeline does not load at ${LawReadings.COMMIT.hex()}: ${count}, the first: ${errors.first().render().forLog()}"

        where:
        count | errors
        '1 problem' | [
            new ConfigError('pipeline.yaml', 'stages', 'empty')
        ]
        '2 problems' | [
            new ConfigError('config.yaml', 'autonomy', 'bad\nline'),
            new ConfigError('pipeline.yaml', 'stages', 'empty')
        ]
    }

    def "D21: a law that cannot be read says why: #failure.class.simpleName"() {
        given:
        source.bindTaskTier(_) >> { throw failure }

        expect:
        reason().contains(said)

        where:
        failure | said
        new UsageException("'refs/heads/release/1.18' resolves to no commit") | "'refs/heads/release/1.18' resolves to no commit"
        new GitObjectsException('git cat-file failed') | 'the law could not be read: '
        new GitObjectsException('git cat-file failed') | 'git cat-file failed'
        new NoSuchFileInLaw('.gnomish/config.yaml') | '.gnomish/config.yaml'
    }

    def "D21: a defect of the factory is not reported as an unreadable law"() {
        given:
        def defect = new IllegalStateException('a defect')
        source.bindTaskTier(_) >> { throw defect }

        when:
        reader.read(CLONE, RECORD)

        then:
        def surfaced = thrown(IllegalStateException)
        surfaced.is(defect)
    }

    private String reason() {
        (reader.read(CLONE, RECORD) as StatusLawReading.NotRead).reason().forLog()
    }

    /** An I/O fault whose message is the path alone, as {@code java.nio} reports a missing file. */
    private static class NoSuchFileInLaw extends IOException {
        NoSuchFileInLaw(String path) {
            super(path)
        }
    }
}
