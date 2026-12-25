package com.github.oinsio.gnomish.gittransfer

import spock.lang.Specification

/**
 * FR13, NFR-S2 of tighten-spec-contract (design D13); FR21 of harden-verification-integrity (design
 * D25): the owner builds the factory's one push to origin, the task branch and the factory register
 * in one atomic push — the closing pushes and the mid-round pushes alike. One feature pins the whole
 * value, so a flag that appears, disappears or moves is a red spec; it opens with the invocation
 * policy's pairs (FR4 of own-git-invocation-policy).
 *
 * <p>FR4, NFR-S1 of fix-torn-pair-read (design D3): the push sends the two object ids of one reading,
 * each beside the ref it belongs to, and refuses anything that is not one full object id.
 */
class GitPushSpec extends Specification {

    private static final List<String> COMMON = [
        '--no-follow-tags',
        '--no-recurse-submodules',
        '--end-of-options',
        'origin'
    ]

    private static final Map<String, Optional<String>> ORIGIN_ENVIRONMENT = [
        GIT_CONFIG_PARAMETERS: Optional.<String> empty(),
        GIT_CONFIG_COUNT: Optional.<String> empty(),
        GIT_OBJECT_DIRECTORY: Optional.<String> empty(),
        GIT_ALTERNATE_OBJECT_DIRECTORIES: Optional.<String> empty(),
        GIT_WORK_TREE: Optional.<String> empty(),
        GIT_INDEX_FILE: Optional.<String> empty(),
        GIT_ALLOW_PROTOCOL: Optional.of('https:http:ssh:file'),
    ]

    private static final RegisterRef REGISTER = RegisterRef.forTask('T-1')

    private static final String TIP = 'a1' * 20
    private static final String REGISTERED = 'b2' * 20

    // FR4 of fix-torn-pair-read: the tip id goes to the branch and the register id to the register.
    //     The two ids differ, so an exchanged pair is a red spec.
    def "FR4: the closing push is atomic and sends the tip id to the branch and the register id to the register"() {
        when:
        def push = GitPush.closing(new GitPush.Branch('gnomish/T-1', tip), new GitPush.Register(REGISTER, registered))

        then:
        push.argv() == GitInvocation.configPairs() + ['push', '--atomic'] + COMMON + [
            tip + ':refs/heads/gnomish/T-1',
            registered + ':refs/gnomish-factory/T-1',
        ]

        and: "origin's environment: inherited overrides stripped, the protocol allowlist set"
        push.environment() == ORIGIN_ENVIRONMENT

        where: 'both object formats git has'
        tip | registered
        TIP | REGISTERED
        'a1' * 32 | 'b2' * 32
    }

    // FR21 (design D25): every push form takes both refs, so no push can leave the register behind.
    //     A branch-only value reappearing as another public factory is a red spec.
    def "FR21: the owner has no push form but the closing push of both refs"() {
        expect:
        GitPush.declaredMethods.findAll {
            java.lang.reflect.Modifier.isPublic(it.modifiers)
        }.collect {
            [
                it.name,
                it.parameterTypes.toList()
            ]
        }.toSet() == [
            [
                'closing',
                [
                    GitPush.Branch,
                    GitPush.Register
                ]
            ],
        ].toSet()
    }

    // NFR-S1: an empty source would delete origin's ref, and the all-zero id is git's word for "no
    //     object", so neither is a value to push.
    def "NFR-S1: a value that is not one full object id is refused for both refs: #label"() {
        when:
        new GitPush.Branch('gnomish/T-1', id)

        then:
        def branch = thrown(IllegalArgumentException)
        branch.message.contains('refs/heads/gnomish/T-1')
        branch.message.contains('full object id')

        when:
        new GitPush.Register(REGISTER, id)

        then:
        def register = thrown(IllegalArgumentException)
        register.message.contains('refs/gnomish-factory/T-1')
        register.message.contains('full object id')

        where:
        label | id
        'empty' | ''
        'blank' | ' ' * 40
        'abbreviated' | 'a' * 39
        'one digit too long' | 'a' * 41
        'between the two formats' | 'a' * 63
        'longer than SHA-256' | 'a' * 65
        'upper case' | 'A' * 40
        'not hexadecimal' | 'g' * 40
        'a ref name' | 'refs/heads/gnomish/T-1'
        'an option' | '--force'
        'a forced id' | '+' + 'a' * 40
        'a trailing line break' | 'a' * 40 + '\n'
        'two ids' | 'a' * 40 + ' ' + 'b' * 40
        'all zeros, SHA-1' | '0' * 40
        'all zeros, SHA-256' | '0' * 64
    }

    // Only the whole id being zeros means "no object"; zeros inside one are ordinary digits.
    def "an id that merely starts or ends with zeros is pushed: '#id'"() {
        expect:
        new GitPush.Branch('gnomish/T-1', id).tipId() == id

        where:
        id << [
            '0' * 39 + '1',
            '1' + '0' * 39
        ]
    }

    def "a branch that is blank or carries a refspec separator is refused: '#branch'"() {
        when:
        new GitPush.Branch(branch, TIP)

        then:
        def e = thrown(IllegalArgumentException)
        e.message.contains('no \':\'')

        where:
        branch << ['', ' ', 'a:b']
    }

    def "a missing input is refused outright"() {
        when:
        construct()

        then:
        thrown(NullPointerException)

        where:
        construct << [
            { new GitPush.Branch(null, TIP) },
            { new GitPush.Branch('gnomish/T-1', null) },
            { new GitPush.Register(null, REGISTERED) },
            { new GitPush.Register(REGISTER, null) },
        ]
    }
}
