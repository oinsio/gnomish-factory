package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.BuiltInExecutors
import com.github.oinsio.gnomish.domain.pipeline.ExecutorDeclaration
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import spock.lang.Specification

/**
 * {@link ProviderAccounts}: the account each executor runs under, the operator's setting or the
 * default, graded at startup against the startup law (FR12 of add-subscription-limit-gate, design
 * D5). An unknown executor name and a value outside the condition token grammar are located
 * configuration errors, all of them listed in key order.
 */
class ProviderAccountsSpec extends Specification {

    private static final String KNOWN = ([
        'acme',
        'lint'
    ] + BuiltInExecutors.NAMES).toSorted().toString()

    private static final String GRAMMAR = 'the value is not an account name: a letter or digit, then up to 127' +
    ' letters, digits or . _ @ + - (' + ConditionKey.tokenGrammar() + ')'

    private static PipelineDefinition law(List<String> declared = ['acme', 'lint']) {
        new PipelineDefinition('1', new AutonomyLimits(2), [], null, declared.collect {
            new ExecutorDeclaration(it, ExecutorDeclaration.Type.PROGRAM, ['/opt/' + it], [:], [], [])
        })
    }

    private static List<String> refusal(Map<String, String> configured) {
        try {
            ProviderAccounts.graded(configured, law())
        } catch (PipelineLoadFailedException e) {
            return e.renderedErrors()
        }
        throw new AssertionError('the accounts were accepted')
    }

    // FR12: no setting names the executor, so it runs under the default account
    def "FR12: an executor the setting does not name runs under the default account"() {
        expect:
        ProviderAccounts.graded([:], law()).keyOf('claude') == new ConditionKey('claude', 'default')
        ProviderAccounts.graded([acme: 'team-a'], law()).keyOf('lint') == new ConditionKey('lint', 'default')
        ProviderAccounts.DEFAULT_ACCOUNT == 'default'
    }

    // FR12: the operator's account for the executor is the key's account
    def "FR12: an executor the setting names runs under that account: #executor"() {
        expect:
        ProviderAccounts.graded([(executor): 'team+b_2.x-y@corp'], law()).keyOf(executor) ==
        new ConditionKey(executor, 'team+b_2.x-y@corp')

        where:
        executor << ['claude', 'acme']
    }

    // FR12: a built-in and every executor the law declares are known names
    def "FR12: a setting naming #executor grades"() {
        expect:
        ProviderAccounts.graded([(executor): 'work'], law()).keyOf(executor).account() == 'work'

        where:
        executor << BuiltInExecutors.NAMES + ['acme', 'lint']
    }

    // FR12: a name no built-in has and the law does not declare is a located configuration error
    def "FR12: a setting naming an unknown executor is a located configuration error naming the known ones"() {
        expect:
        refusal([codex: 'work']) == [
            "operator configuration: factory.provider-accounts.codex: no executor named 'codex' runs in this" +
            " factory; the executors it knows: ${KNOWN}".toString()
        ]
    }

    // FR12: the law the factory started on decides — a declaration another law makes is unknown here
    def "FR12: an executor only another law declares is unknown"() {
        when:
        ProviderAccounts.graded([acme: 'work'], law(['lint']))

        then:
        def e = thrown(PipelineLoadFailedException)
        e.renderedErrors().size() == 1
        e.renderedErrors()[0].startsWith("operator configuration: factory.provider-accounts.acme: no executor named 'acme'")
    }

    // FR12, NFR-S1: an account every adapter can write and read back, or a refusal at startup; the
    //     value is not quoted, since an operator may have pasted a secret into it
    def "FR12: an account '#account' outside the condition token grammar is refused, its value unquoted"() {
        when:
        def errors = refusal([claude: account])

        then:
        errors == [
            'operator configuration: factory.provider-accounts.claude: ' + GRAMMAR
        ]

        where:
        account << [
            '',
            ' ',
            '@team',
            'team a',
            'sk-ant-oat01/secret',
            'a' * 129
        ]
    }

    // FR12: every problem in one pass, in key order, both problems of one key listed
    def "FR12: every located problem is listed, in key order"() {
        expect:
        refusal([zeta: 'ok', acme: '#1', codex: '@x']) == [
            'operator configuration: factory.provider-accounts.acme: ' + GRAMMAR,
            "operator configuration: factory.provider-accounts.codex: no executor named 'codex' runs in this" +
            " factory; the executors it knows: ${KNOWN}".toString(),
            'operator configuration: factory.provider-accounts.codex: ' + GRAMMAR,
            "operator configuration: factory.provider-accounts.zeta: no executor named 'zeta' runs in this" +
            " factory; the executors it knows: ${KNOWN}".toString()
        ]
    }

    // FR12: the graded accounts hold what was graded, not the caller's map
    def "FR12: the graded accounts are a copy of the setting"() {
        given:
        def configured = [claude: 'team-a']
        def accounts = ProviderAccounts.graded(configured, law())

        when:
        configured.claude = 'team-b'

        then:
        accounts.keyOf('claude').account() == 'team-a'
    }

    // UX4: run's reporter reads the setting its load grades, before the law is loaded; it names the
    //     account by the same default
    def "UX4: the accounts read for run's line name the configured account, and default otherwise"() {
        given:
        def accounts = ProviderAccounts.gradedAtLoad([claude: 'team-a'])

        expect:
        accounts.keyOf('claude').account() == 'team-a'
        accounts.keyOf('acme').account() == ProviderAccounts.DEFAULT_ACCOUNT
    }
}
