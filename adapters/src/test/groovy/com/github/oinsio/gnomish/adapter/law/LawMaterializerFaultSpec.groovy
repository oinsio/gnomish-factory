package com.github.oinsio.gnomish.adapter.law

import com.github.oinsio.gnomish.sandbox.LawDir
import com.github.oinsio.gnomish.sandbox.SealedTree
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.charset.StandardCharsets
import spock.lang.Specification

/**
 * FR1, NFR-C1 of harden-verification-integrity: what the materializer hands the seal over a scripted
 * law source — the whole tree walked from the root, a non-file non-directory entry left out — and
 * how it fails: a law file the source cannot read whole as text refuses the materialization before
 * anything is sealed, as does a directory that cannot be listed.
 */
class LawMaterializerFaultSpec extends Specification {

    def source = Mock(LawSource)
    def env = Mock(TaskExecutionEnvironment)
    def dir = new LawDir('/scratch/law')

    private static LawEntry file(String name) {
        new LawEntry(name, LawEntry.Kind.FILE)
    }

    def "FR1: the seal receives every file of the walked tree, by its root-relative path"() {
        given:
        source.list('') >> [
            file('config.yaml'),
            new LawEntry('verify', LawEntry.Kind.DIRECTORY),
            new LawEntry('link', LawEntry.Kind.OTHER)
        ]
        source.list('verify') >> [
            file('run.sh'),
            new LawEntry('deep', LawEntry.Kind.DIRECTORY)
        ]
        source.list('verify/deep') >> [file('x')]
        source.read('config.yaml') >> new LawSource.Text('stages: []')
        source.read('verify/run.sh') >> new LawSource.Text('echo ünïcode')
        source.read('verify/deep/x') >> new LawSource.Text('')
        SealedTree sealed = null

        when:
        def result = new LawMaterializer(source).materialize(env)

        then:
        1 * env.sealTree(_) >> { SealedTree tree -> sealed = tree; dir }
        result.is(dir)
        sealed.paths() as List == [
            'config.yaml',
            'verify/deep/x',
            'verify/run.sh'
        ]
        sealed.content('verify/run.sh') == 'echo ünïcode'.getBytes(StandardCharsets.UTF_8)
        sealed.content('verify/deep/x').length == 0
        0 * source.read('link')
    }

    def "NFR-C1: a law file the source cannot read refuses the materialization, naming it, and seals nothing"() {
        given:
        source.list('') >> [file('big.bin')]
        source.read('big.bin') >> new LawSource.Unreadable(UntrustedText.manifest('over the read cap'))

        when:
        new LawMaterializer(source).materialize(env)

        then:
        def e = thrown(UnreadableLawFileException)
        e.message.contains('big.bin')
        e.message.contains('over the read cap')
        0 * env.sealTree(_)
    }

    def "NFR-C1: a law file that is no UTF-8 text refuses the materialization rather than sealing altered bytes"() {
        given:
        source.list('') >> [file('image.png')]
        source.read('image.png') >> new LawSource.Text(new String([0x89, 0x50, 0xFF] as byte[], StandardCharsets.UTF_8))

        when:
        new LawMaterializer(source).materialize(env)

        then:
        def e = thrown(UnreadableLawFileException)
        e.message.contains('image.png')
        e.message.contains('not UTF-8 text')
        0 * env.sealTree(_)
    }

    def "a law directory that cannot be listed refuses the materialization, naming it"() {
        given:
        source.list('') >> [
            new LawEntry('stages', LawEntry.Kind.DIRECTORY)
        ]
        source.list('stages') >> { throw new IOException('disk gone') }

        when:
        new LawMaterializer(source).materialize(env)

        then:
        def e = thrown(UncheckedIOException)
        e.message.contains("'stages'")
        e.cause.message == 'disk gone'
        0 * env.sealTree(_)
    }
}
