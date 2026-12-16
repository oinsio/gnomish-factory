package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.app.HumanUsageRenders
import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import java.util.regex.Pattern
import spock.lang.Shared
import spock.lang.Specification

/**
 * Design D9 (as amended twice) and D11 row 4 of fix-untruthful-operator-reports: the usage
 * renderers are the one owner of the text of a task's usage, and {@code UsageText} in {@code status}
 * owns its one-line form. Two halves:
 *
 * <ul>
 *   <li>a scan of every module's production Java, comments stripped, for the two spellings that make
 *       the one-line form: the totals label (a string literal holding {@code Totals:} or {@code
 *       TOTAL:}, either case: the label of the status text's and the usage text's totals line, and
 *       the old {@code TOTAL:} format of {@code UsageTextRenderer} the change removed) and the
 *       per-model token form (one of {@code TokenUsage}'s four counts concatenated with a {@code "/"},
 *       or a {@code %d/%d/%d} format). Each is spelled in {@code UsageText} alone, with no allowlist;
 *       the Markdown parts' {@code Total} cells and a {@code new TreeMap<>(UsageFold.byModel(…))} that
 *       only orders table rows match neither;</li>
 *   <li>the five human renders, built through their production classes over two models with tokens
 *       and costs ({@link HumanUsageRenders}), hold none of a record's own notation.</li>
 * </ul>
 *
 * <p>What the scan cannot see — a render that hands a record to a log argument or a string
 * concatenation — is what the renders feature holds, and beyond these five the truth spec of task 7.1,
 * which reads the whole captured log of a run.
 *
 * <p>FR13 of fix-untruthful-operator-reports.
 */
class UsageTextOwnerSpec extends Specification {

    private static final String OWNER = 'application/src/main/java/com/github/oinsio/gnomish/status/UsageText.java'

    private static final Pattern TOTALS_LABEL = Pattern.compile('"(?:[^"\\\\\\n]|\\\\.)*(?i:\\btotals?:)')

    private static final String COUNT = '\\.(?:input|output|cacheCreation|cacheRead)\\(\\)'
    private static final Pattern PER_MODEL_FORM = Pattern.compile(
    COUNT + '\\s*\\+\\s*"/"|"/"\\s*\\+\\s*[\\w.()]*' + COUNT + '|%d/%d/%d')

    private static final List<String> NOTATIONS = [
        'TokenUsage[',
        'ModelUsage[',
        'tokensByModel='
    ]

    @Shared
    Map<String, String> code = scan()

    private static Map<String, String> scan() {
        def sources = RepoSourceTree.productionSources { it.endsWith('.java') }
        assert sources.size() > RepoSourceTree.KNOWN_PRODUCTION_SOURCES: 'the scan reached the build'
        sources.collectEntries {
            [(RepoSourceTree.relative(it)): RepoSourceTree.code(it)]
        }
    }

    private List<String> spelling(Pattern shape) {
        code.findAll { path, text ->
            shape.matcher(text).find()
        }.keySet().sort()
    }

    def "the owner is reached and spells both"() {
        expect:
        code.containsKey(OWNER)
        TOTALS_LABEL.matcher(code[OWNER]).find()
        PER_MODEL_FORM.matcher(code[OWNER]).find()
    }

    // D11 row 4: a second spelling of the form is a second owner of it
    def "#what is spelled in one production file, the owner"() {
        expect:
        spelling(shape) == [OWNER]

        where:
        what | shape
        'the totals label' | TOTALS_LABEL
        'the per-model form' | PER_MODEL_FORM
    }

    // FR13: no human render prints a value in a programming language's own notation
    def "the #render holds none of a record's own notation"() {
        expect: 'it rendered both models'
        text.contains('alpha-model') && text.contains('zeta-model')

        and:
        NOTATIONS.every { !text.contains(it) }

        where:
        render << renders().keySet().toList()
        text << renders().values().toList()
    }

    private static Map<String, String> renders() {
        HumanUsageRenders.all()
    }

    // The detectors are the gate: each finds its spelling, and neither a comment nor a near miss
    def "the detector of #what: #shape"() {
        expect:
        pattern.matcher(RepoSourceTree.codeOnly(source)).find() == detected

        where:
        what | shape | source || detected
        'the label' | 'the status text\'s label' | 'out.append("Totals: tokensByModel=");' || true
        'the label' | 'the old usage format' | 'String t = "TOTAL: %d";' || true
        'the label' | 'a comment' | '// "Totals: x"\nx();' || false
        'the label' | 'a Markdown cell' | 'out.add("| **Total** | " + n);' || false
        'the label' | 'a word in code' | 'int totals = sum(a, b);' || false
        'the form' | 'a count joined with "/"' | 'return u.input() + "/" + u.output();' || true
        'the form' | 'a "/" before a count' | 'return "/" + usage.tokens().cacheRead();' || true
        'the form' | 'a format' | 'String.format("%d/%d/%d/%d", a, b, c, d);' || true
        'the form' | 'a path joined with "/"' | 'return owner + "/" + repo;' || false
        'the form' | 'a row ordering' | 'new TreeMap<>(UsageFold.byModel(totals));' || false
        'the form' | 'a javadoc' | '/** {@code u.input() + "/"} */\nx();' || false
        pattern = what == 'the label' ? TOTALS_LABEL : PER_MODEL_FORM
    }
}
