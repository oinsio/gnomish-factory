package com.github.oinsio.gnomish.adapter.check

import com.github.oinsio.gnomish.adapter.pipeline.ExternalCheckSeamValidator
import com.github.oinsio.gnomish.domain.pipeline.BuiltInExecutors
import com.github.oinsio.gnomish.domain.pipeline.Severity
import com.github.oinsio.gnomish.domain.pipeline.Threshold
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyingStages
import com.github.oinsio.gnomish.executorcontract.SettingsJudgement
import com.github.oinsio.gnomish.executorcontract.SettingsSchema
import java.time.Duration
import spock.lang.Specification

/**
 * FR3 of harden-verification-integrity (design D2 as amended 2026-12-04, item 4): the {@code
 * diff-scope} built-in's one setting, {@code max-changed-lines}, is a positive integer and absent
 * means no cap; the describe's schema states it, and the same schema grades a check's settings at
 * load through the loader's check seam, so a cap that is no positive integer is a located error.
 */
class DiffScopeSettingsSpec extends Specification {

    static VerifyCheck.Executor check(Map<String, Object> settings) {
        new VerifyCheck.Executor(VerifyCheck.Token.EXECUTOR, BuiltInExecutors.DIFF_SCOPE, '', settings, Duration.ZERO,
                Duration.ZERO, VerifyCheck.TimeoutClass.QUALITY, [], Threshold.ERROR, [], Severity.DEFAULT)
    }

    def "FR3: the schema accepts #settings: #accepted, and the run reads the cap #cap"() {
        expect:
        DiffScopeSettings.accepted(settings) == accepted
        (SettingsSchema.judge(DiffScopeSettings.schema(), settings) instanceof SettingsJudgement.Accepted) == accepted
        accepted ? DiffScopeSettings.cap(settings) == cap : true

        where:
        settings | accepted | cap
        [:] | true | OptionalLong.empty()
        ['max-changed-lines': 1] | true | OptionalLong.of(1)
        ['max-changed-lines': 5000L] | true | OptionalLong.of(5000)
        ['max-changed-lines': 0] | false | null
        ['max-changed-lines': -3] | false | null
        ['max-changed-lines': '10'] | false | null
        ['max-changed-lines': 1.5] | false | null
        [other: 1] | false | null
    }

    def "FR3: a non-positive cap is a located load error naming the key and the schema rule"() {
        when: 'the loader grades the check through the seam the composition root keys the built-in under'
        def errors = ExternalCheckSeamValidator.validate([
            VerifyingStages.of([
                check(['max-changed-lines': 0])
            ])
        ],
        [(BuiltInExecutors.DIFF_SCOPE): new DiffScopeSettings()])

        then:
        errors.size() == 1
        errors[0].file() == 'stages/build/stage.yaml'
        errors[0].where() == 'verify[0].settings.max-changed-lines'
        errors[0].message().startsWith("executor 'diff-scope' settings break its schema's rule 'minimum': ")
    }

    def "FR3: an unknown key is located at that key"() {
        when:
        def errors = new DiffScopeSettings().validate('stages/build/stage.yaml', 'verify[2].settings', [cap: 3])

        then:
        errors*.where() == ['verify[2].settings.cap']
        errors[0].message().contains("'additionalProperties'")
    }

    def "FR3: settings the schema accepts are no load error"() {
        expect:
        new DiffScopeSettings().validate('f', 'verify[0].settings', settings).isEmpty()

        where:
        settings << [
            [:],
            ['max-changed-lines': 300]
        ]
    }
}
