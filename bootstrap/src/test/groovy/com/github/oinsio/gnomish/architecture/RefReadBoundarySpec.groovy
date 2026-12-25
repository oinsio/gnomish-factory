package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import java.util.regex.Pattern
import spock.lang.Specification

/**
 * FR12 of fix-torn-pair-read (design D11): one ref is read by one owner, {@code RefLookup}, or its twin
 * {@code RefRead} over bare objects. {@code git rev-parse} given a ref name also answers from a tag of
 * that name, and a failed {@code --verify} does not say that the ref is missing. So every production
 * file that spells one of the three words is listed here with what it asks. A new file fails the build,
 * and its author either asks the owner or adds a row that a reviewer reads.
 *
 * <p>The scan sees files, not calls: a second question in a listed file is left to review. It does not
 * see a ref name given to {@code GitObjects.resolveRef} or to another git command, a word put together
 * by a method, or a shell script kept as a resource.
 */
class RefReadBoundarySpec extends Specification {

    private static final String GIT = 'adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git/'
    private static final String OBJECTS = 'gitobjects/src/main/java/com/github/oinsio/gnomish/gitobjects/'
    private static final String AGENT = 'adapters/agent/src/main/java/com/github/oinsio/gnomish/adapter/agent/'
    private static final String FIXTURES = 'test-fixtures/src/main/groovy/com/github/oinsio/gnomish/adapter/git/'

    private static final Pattern VERIFY = ~/(?<![\w-])--verify(?![\w-])/

    /** The word, or a constant of another class that holds it. {@code --show-ref-format} is another word. */
    private static final Pattern SHOW_REF =
    ~/(?<![\w-])show-ref(?![\w-])|\bShown(?:Ref|Pair)\s*\.\s*(?:COMMAND\b|\*)/

    private static final Pattern REV_PARSE = ~/(?<![\w-])rev-parse(?![\w-])/

    /** What each file verifies, and what it takes a failure for. */
    private static final Map<String, String> VERIFY_SPELLERS = [
        (OBJECTS + 'RefRead.java'): 'the owner over bare objects: a failure is followed by show-ref --exists',
        (OBJECTS + 'GitObjects.java'): 'resolveRef resolves a revision, and its failure means only that the'
        + ' revision does not resolve; a ref name is read by ref',
        (AGENT + 'program/WorkingCopyCheck.java'): 'a path inside a commit held by id; a failure means that no lag'
        + ' was recognised, and the difference then refuses the answer',
        (GIT + 'ShownRef.java'): 'the lookup behind the owner: a failure is handed to it as no answer',
        (GIT + 'RefLookup.java'): 'the owner peels the id it has read; a failure is unavailability',
        (GIT + 'FactoryRegisterRead.java'): 'the first parent of a registered commit held by id; a failure is read'
        + ' as no parent, which is an object read (NG2)',
        (GIT + 'PendingStateLag.java'): 'a path in the index and in commits held by id; a failure restores nothing',
        (GIT + 'CommitBaseFetch.java'): 'the base commit an operator wrote, and whether a ref has that name; a'
        + ' failure of the first sends the question to origin (exception of D11)',
        (GIT + 'ResumeBaseResolution.java'): 'a pin without a namespace, in a clone without an origin; a failure'
        + ' refuses the base as one that does not resolve (exception of D11)',
        (FIXTURES + 'TaskStart.groovy'): 'a fixture of the specs: a failure fails the spec',
        (FIXTURES + 'PlumbingCommitFixture.groovy'): 'a fixture of the specs: takes a failure for "nothing is'
        + ' quarantined yet", in a repository the spec has just built',
    ]

    /** Who runs {@code git show-ref}, and who only names it. */
    private static final Map<String, String> SHOW_REF_SPELLERS = [
        (OBJECTS + 'RefRead.java'): 'the owner over bare objects',
        (GIT + 'RefLookup.java'): 'the owner: asks whether a ref exists',
        (GIT + 'ShownRef.java'): 'the lookup of one name behind the owner',
        (GIT + 'FactoryRegisterRead.java'): 'the one reading of the pair',
        (GIT + 'ShownPair.java'): 'reads what the one reading of the pair printed',
        (GIT + 'VerifiedTip.java'): 'names the command in the refusal of a ref the owner found missing',
        (GIT + 'WriteReading.java'): 'names the command in the failure of the reading a write begins with',
    ]

    /** What each file gives to {@code git rev-parse}. */
    private static final Map<String, String> REV_PARSE_SPELLERS = [
        (OBJECTS + 'RefRead.java'): 'the id git showed for the ref, to peel it',
        (OBJECTS + 'GitObjects.java'): 'the revision a caller of resolveRef gives: a commit id, its parent, or the'
        + ' base an operator wrote',
        (AGENT + 'program/WorkingCopyCheck.java'): 'a path inside a commit held by id',
        (GIT + 'RefLookup.java'): 'the id the owner has read, to peel it',
        (GIT + 'FactoryRegisterRead.java'): 'the first parent of a registered commit held by id',
        (GIT + 'WorktreeClosingCommit.java'): 'the tree of the commit the reading of the pair gave by id',
        (GIT + 'PendingStateLag.java'): 'a path in the index, and a path inside commits held by id',
        (GIT + 'CommitBaseFetch.java'): 'the base commit an operator wrote, by a full id or an abbreviation no ref'
        + ' is named by (exception of D11)',
        (GIT + 'ResumeBaseResolution.java'): 'a pin without a namespace, as an operator wrote it; a branch, a tag'
        + ' and HEAD are read by the owner (exception of D11)',
        (GIT + 'HostPendingCommit.java'): 'no revision: asks for the common git directory',
        (GIT + 'GitProcessRunner.java'): 'no revision: asks for the common git directory, the key of the lock',
        (GIT + 'FactoryCloneRefFormat.java'): 'no revision: asks for the ref format of the clone',
        'application/src/main/java/com/github/oinsio/gnomish/app/port/git/CloneRefFormatRefusedException.java':
        'only names the command in its message',
        'bootstrap/src/main/java/com/github/oinsio/gnomish/app/doctor/RefFormatDoctorCheck.java':
        'only names the command in the advice it prints',
        'sandbox/docker/src/main/java/com/github/oinsio/gnomish/sandbox/environment/DockerSeedCloneCommand.java':
        'the word HEAD, in the script that seeds a box, for the text of a failure already decided. Design D11 does'
        + ' not name this reader',
        'build-logic/src/main/groovy/com/github/oinsio/gnomish/buildlogic/MutationScopeSource.groovy':
        'the main branch and HEAD of the checkout being built, by name. The build reads them and the factory does'
        + ' not; a failure widens the mutation scope. Design D11 does not name this reader',
        (FIXTURES + 'TaskStart.groovy'): 'a fixture of the specs: the revision a spec names',
        (FIXTURES + 'PlumbingCommitFixture.groovy'): 'a fixture of the specs: refs of a repository the spec built',
        (FIXTURES + 'BareGitRepoFixture.groovy'): 'a fixture of the specs: HEAD of a repository the spec built',
        (FIXTURES + 'SeedTransferFixture.groovy'): 'a fixture of the specs, no revision: asks for the ref format',
    ]

    def "FR12: only the listed files spell #word"() {
        given:
        def sources = RepoSourceTree.productionSources()

        expect: 'the scan reached every module'
        sources.size() > RepoSourceTree.KNOWN_PRODUCTION_SOURCES

        and: 'the files that spell the word are the listed ones'
        SourceSpelling.spellers(sources, spelling) == listed.keySet()

        where:
        word | spelling | listed
        '--verify' | VERIFY | VERIFY_SPELLERS
        'show-ref' | SHOW_REF | SHOW_REF_SPELLERS
        'rev-parse' | REV_PARSE | REV_PARSE_SPELLERS
    }

    // Over a clean tree a broken detector looks like a clean tree, so the detector is shown what it must find.
    def "the detector tells the word from its neighbours: #source"() {
        expect:
        SourceSpelling.spells(source, spelling) == detected

        where:
        source | spelling || detected
        'git.run("rev-parse", "--verify", name);' | VERIFY || true
        'sh("git rev-parse --quiet --verify $1");' | VERIFY || true
        'git.run("push", "--no-verify");' | VERIFY || false
        'static final String COMMAND = "show-ref";' | SHOW_REF || true
        'git.run(ShownRef.COMMAND, "--exists", name);' | SHOW_REF || true
        'import static com.github.oinsio.gnomish.adapter.git.ShownPair.COMMAND;' | SHOW_REF || true
        'git.run("show" + "-ref", name);' | SHOW_REF || true
        'git.run("rev-parse", "--show-ref-format");' | SHOW_REF || false
        "run(git, 'rev-parse', name)" | REV_PARSE || true
        'var script = """\n    at=$(git rev-parse HEAD)\n    """;' | REV_PARSE || true
        'git.run("rev-"\n    + "parse", name);' | REV_PARSE || true
        '/** Runs {@code git rev-parse}. */ int x; // rev-parse' | REV_PARSE || false
    }
}
