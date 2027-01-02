package com.github.oinsio.gnomish.architecture

import com.github.oinsio.gnomish.testsupport.RepoSourceTree
import spock.lang.Specification

/**
 * Design D12 of model-task-run-aggregate, three single-owner rows that each have one old way left
 * to come back through:
 *
 * <ul>
 *   <li>Next position: {@code Advancement} chooses where a pass or an approval leaves the task, and
 *       {@code TaskState} asks it. A {@code new Position.…} anywhere else is a second chooser.
 *   <li>Start position: {@code Advancement.start} chooses where a new task starts. A
 *       {@code stages().getFirst()} anywhere else is a second chooser, the one nine consumers
 *       each spelled before (proposal M2).
 *   <li>Attempt exhaustion: {@code TaskState.attemptsExhausted(limit)} answers "is the budget
 *       spent". A comparison of {@code attemptsUsed} with anything outside {@code TaskState} is a
 *       second answer.
 * </ul>
 *
 * <p>Design D16, D21 of add-signal-transitions add a fourth: the transition limits. The limits of a
 * law are resolved and compared under {@code domain/engine} ({@code Advancement} judges a
 * transition, {@code TransitionStanding} answers a report), declared under {@code domain/pipeline}
 * and read from the configuration by the pipeline loader. A {@code transitionLimits(} or {@code
 * ruleLimitFor(} anywhere else is a second reader of a count against its limit.
 *
 * <p>And a fifth: where an approval leads. {@code Advancement.afterApproval} answers it, the pending
 * signal's target or the stage's exit. {@code Advancement.afterGate} knows the exit alone, so a caller
 * of it outside {@code Advancement} would pass a gate and drop the signal it holds.
 *
 * <p>D12 names {@code VisitRecordBoundarySpec} for the exhaustion ban; tasks.md 6.6 puts it here,
 * beside the other two, and {@code VisitRecordBoundarySpec}'s javadoc points here. Each is a
 * whole-tree question, so it lives in {@code :bootstrap}, the one module that sees every layer.
 *
 * <p>The construction allowlist is narrower than D12's row. D12 permits {@code Advancement},
 * {@code TaskState} and the state mapper; today {@code TaskState} constructs no position (its
 * transitions take theirs from {@code Advancement}), so the gate pins the constructors to exactly
 * {@code Advancement} and {@code StateJsonMapper} (which turns the recorded position back into the
 * variant), and checks that {@code TaskState} still constructs none. A {@code TaskState}
 * transition that really needs to construct one adds it to {@link #CONSTRUCTORS} with its reason.
 *
 * <p>{@code PositionConstructionGateSpec} stays as it is: it pins the gate variant, {@code
 * Position.AwaitingApproval}, over the whole production tree including {@code :test-fixtures};
 * this spec covers every variant.
 *
 * <p>Scope: production Java under any {@code src/main}, at any depth. {@code :test-fixtures} is
 * left out: its sources are Groovy fixtures that only ever sit on a {@code testImplementation}
 * classpath (FR7 of split-into-modules), and they build hand-written states for specs
 * ({@code StatusReportReferenceFixture}, {@code EngineEventListenerContract}) exactly as specs do.
 * Comments are stripped; whitespace and line breaks inside a pattern are ignored.
 *
 * <p>Each gate asserts its offenders are exactly the allowlist, not merely a subset: an
 * allowlisted file the detector no longer finds is either a moved owner (update the list) or a
 * detector that went blind, and a clean tree cannot tell the two apart. The seeded scenarios
 * below test the detectors themselves.
 */
class PositionOwnerBoundarySpec extends Specification {

    private static final String ADVANCEMENT =
    'domain/src/main/java/com/github/oinsio/gnomish/domain/engine/Advancement.java'

    private static final String TASK_STATE =
    'domain/src/main/java/com/github/oinsio/gnomish/domain/engine/TaskState.java'

    private static final String TRANSITION_STANDING =
    'domain/src/main/java/com/github/oinsio/gnomish/domain/engine/TransitionStanding.java'

    private static final String STATE_MAPPER =
    'adapters/git/src/main/java/com/github/oinsio/gnomish/adapter/git/state/StateJsonMapper.java'

    /** The files allowed to construct a {@code Position}, each with why. */
    private static final Map<String, String> CONSTRUCTORS = [
        (ADVANCEMENT): 'the owner: start, positionAfter, afterGate, positionOn, afterApproval',
        (STATE_MAPPER): 'the wire reader: a recorded position back into its variant',
    ]

    /** The directories whose files may spell the transition limits, each with why. */
    private static final Map<String, String> LIMIT_READERS = [
        'domain/src/main/java/com/github/oinsio/gnomish/domain/engine/': 'the owners: Advancement and TransitionStanding',
        'domain/src/main/java/com/github/oinsio/gnomish/domain/pipeline/': 'the declaration of the limits',
        'adapters/src/main/java/com/github/oinsio/gnomish/adapter/pipeline/': 'the loader: config.yaml into the limits',
    ]

    private static final String POSITION_FQN = 'com\\.github\\.oinsio\\.gnomish\\.domain\\.engine\\.Position'

    private static final String VARIANT = '(?:AtStage|AwaitingApproval|PipelineEnd)'

    private static final String COMPARISON = '(?:<=|>=|==|!=|<|(?<!-)>)'

    // D12, next position: Advancement chooses, TaskState asks, the state mapper reads the record back.
    def "D12: a Position is constructed only by Advancement and the state mapper; TaskState constructs none"() {
        given: 'every production Java source, comments stripped'
        def code = productionCode()

        expect: 'the scan reached every allowlisted file'
        code.keySet().containsAll([
            ADVANCEMENT,
            TASK_STATE,
            STATE_MAPPER
        ])

        and: 'each allowlisted constructor still constructs one, and no other file does'
        offenders(code) { path, text ->
            constructsPosition(path, text)
        } == CONSTRUCTORS.keySet().sort()

        and: 'TaskState takes its positions from Advancement'
        code[TASK_STATE].contains('Advancement.positionAfter(')
        code[TASK_STATE].contains('Advancement.afterApproval(')
        code[TASK_STATE].contains('Advancement.start(')
    }

    // D12, start position: the first stage of the pipeline is spelled once, in Advancement.start.
    def "D12: stages().getFirst() is spelled only in Advancement"() {
        given:
        def code = productionCode()

        expect: 'the scan reached the owner'
        code.containsKey(ADVANCEMENT)

        and: 'the owner spells it and no other file does'
        offenders(code) { path, text ->
            picksFirstStage(text)
        } == [ADVANCEMENT]
    }

    // D12, attempt exhaustion: TaskState.attemptsExhausted is the one comparison of attemptsUsed.
    def "D12: attemptsUsed is compared only inside TaskState"() {
        given:
        def code = productionCode()

        expect: 'the scan reached the owner'
        code.containsKey(TASK_STATE)

        and: 'the owner compares it and no other file does'
        offenders(code) { path, text ->
            comparesAttemptsUsed(text)
        } == [TASK_STATE]
    }

    // D16, D21 of add-signal-transitions: a report takes a limit from TransitionStanding, never from the law.
    def "D16: the transition limits are spelled only under the engine, the pipeline model and the pipeline loader"() {
        given:
        def spelling = offenders(productionCode()) { path, text ->
            readsTransitionLimits(text)
        }

        expect: 'no file outside the three directories spells them'
        spelling.findAll { path ->
            LIMIT_READERS.keySet().every { !path.startsWith(it) }
        } == []

        and: 'each of the three directories holds a file that does'
        LIMIT_READERS.keySet().findAll { directory ->
            !spelling.any { it.startsWith(directory) }
        }.isEmpty()

        and: 'the two owners are among them'
        spelling.containsAll([
            ADVANCEMENT,
            TRANSITION_STANDING
        ])
    }

    // D16, D21 of add-signal-transitions: the exit of a gate is half an answer, asked only by the owner of the whole.
    def "D16: afterGate has no caller outside Advancement"() {
        given:
        def code = productionCode()

        expect: 'the scan reached the owner'
        code.containsKey(ADVANCEMENT)

        and: 'the owner calls it and no other file does'
        offenders(code) { path, text ->
            asksAfterGate(text)
        } == [ADVANCEMENT]
    }

    // The detectors are the gate: over the real tree they fire only on the allowlist, so nothing
    //     above proves they would fire on a new offender.
    def "the construction detector: #shape"() {
        expect:
        constructsPosition(path, RepoSourceTree.stripComments(source)) == detected

        where:
        shape | path | source || detected
        'qualified AtStage' | 'X.java' | 'var p = new Position.AtStage(name);' || true
        'qualified AwaitingApproval' | 'X.java' | 'return new Position.AwaitingApproval(stage);' || true
        'qualified PipelineEnd' | 'X.java' | 'return new Position.PipelineEnd();' || true
        'spaced and wrapped' | 'X.java' | 'var p = new  Position\n        . AtStage (\n        name);' || true
        'fully qualified' | 'X.java' | "var p = new ${fqn()}.AtStage(s);" || true
        'a constructor reference' | 'X.java' | 'names.stream().map(Position.AtStage::new).toList();' || true
        'imported nested type' | 'X.java' | "import ${fqn()}.AtStage;\nvar p = new AtStage(s);" || true
        'static-imported nested type' | 'X.java' | "import static ${fqn()}.PipelineEnd;\nvar p = new PipelineEnd();" || true
        'wildcard nested import' | 'X.java' | "import ${fqn()}.*;\nvar p = new AwaitingApproval(s);" || true
        'imported, constructor reference' | 'X.java' | "import ${fqn()}.AtStage;\nmap(AtStage::new);" || true
        'inside Position.java' | 'domain/src/main/java/com/github/oinsio/gnomish/domain/engine/Position.java' | 'static Position end() { return new PipelineEnd(); }' || true
        'a pattern match' | 'X.java' | 'case Position.AtStage(String name) -> name;' || false
        'an instanceof' | 'X.java' | 'if (p instanceof Position.PipelineEnd) {}' || false
        'a parameter type' | 'X.java' | 'void at(Position.AtStage at) {}' || false
        'a dto of the same name' | 'X.java' | 'return new StatePositionDto.AtStage("atStage", s);' || false
        'unqualified, type not imported' | 'StatePositionDto.java' | 'return new AtStage("atStage", s);' || false
        'a javadoc mention' | 'X.java' | '/** built as {@code new Position.AtStage(name)} */' || false
        'a trailing comment' | 'X.java' | 'var p = Advancement.start(d); // was new Position.AtStage(s)' || false
        'a string literal' | 'X.java' | 'log("new Position.AtStage(x)");' || false
    }

    def "the first-stage detector: #shape"() {
        expect:
        picksFirstStage(RepoSourceTree.stripComments(source)) == detected

        where:
        shape | source || detected
        'the accessor chain' | 'var first = definition.stages().getFirst();' || true
        'wrapped by the formatter' | 'var first = definition\n        .stages()\n        .getFirst()\n        .name();' || true
        'spaced' | 'var first = definition.stages ( ) . getFirst ( );' || true
        'the index spelling' | 'var first = definition.stages().get(0);' || true
        'another first element' | 'int earliest = declaringStages.getFirst();' || false
        'a stage by index' | 'var next = definition.stages().get(i + 1);' || false
        'the stage list' | 'for (StageDefinition stage : definition.stages()) {' || false
        'a commented-out pick' | '// var first = definition.stages().getFirst();' || false
    }

    def "the exhaustion detector: #shape"() {
        expect:
        comparesAttemptsUsed(RepoSourceTree.stripComments(source)) == detected

        where:
        shape | source || detected
        'at or past the limit' | 'if (state.attemptsUsed() >= limit) {' || true
        'below the limit' | 'boolean more = state.attemptsUsed() < stage.maxAttempts();' || true
        'past the limit' | 'return state.attemptsUsed() > limit;' || true
        'at most the limit' | 'return state.attemptsUsed() <= limit;' || true
        'equal to the limit' | 'return state.attemptsUsed() == limit;' || true
        'not equal to the limit' | 'return state.attemptsUsed() != limit;' || true
        'the limit first' | 'if (limit <= state.attemptsUsed()) {' || true
        'the limit first, past' | 'return stage.maxAttempts() > context.state().attemptsUsed();' || true
        'wrapped by the formatter' | 'return state\n        .attemptsUsed()\n        >= limit;' || true
        'the bare field' | 'return attemptsUsed >= limit;' || true
        'the field, limit first' | 'return limit <= this.attemptsUsed;' || true
        'a read into a field' | 'this.stageAttempts = finalState.attemptsUsed();' || false
        'an argument' | 'new Progress(stageOf(p), started.attemptsUsed()));' || false
        'a lambda over the count' | 'rows.map(s -> s.attemptsUsed()).toList();' || false
        'a printed count' | 'line += ", stageAttempts=" + state.attemptsUsed();' || false
        'the query' | 'if (state.attemptsExhausted(limit)) {' || false
        'a commented-out comparison' | '// if (state.attemptsUsed() >= limit) {' || false
    }

    def "the transition-limit detector: #shape"() {
        expect:
        readsTransitionLimits(RepoSourceTree.stripComments(source)) == detected

        where:
        shape | source || detected
        'the limits of a law' | 'int max = definition.transitionLimits().taskLimit();' || true
        'the limit of a rule' | 'int max = limits.ruleLimitFor(rule);' || true
        'wrapped by the formatter' | 'int max = definition\n        .transitionLimits ()\n        .taskLimit();' || true
        'a reference to the accessor' | 'law.map(PipelineDefinition::transitionLimits)' || true
        'a reference to the rule limit' | 'rules.map(limits::ruleLimitFor)' || true
        'the standing' | 'int max = TransitionStanding.of(state, law).taskLimit();' || false
        'the attempt limit' | 'int max = stage.limits().attemptLimit();' || false
        'a javadoc link' | '/** {@link PipelineDefinition#transitionLimits()} */' || false
        'a string literal' | 'log("transitionLimits(");' || false
    }

    def "the gate-exit detector: #shape"() {
        expect:
        asksAfterGate(RepoSourceTree.stripComments(source)) == detected

        where:
        shape | source || detected
        'the old call of an approval' | 'var next = Advancement.afterGate(definition, stage);' || true
        'statically imported' | 'return afterGate(definition, stage);' || true
        'wrapped by the formatter' | 'var next = Advancement\n        .afterGate (\n        definition, stage);' || true
        'a reference to it' | 'BiFunction<D, S, Position> exit = Advancement::afterGate;' || true
        'the owner of the whole answer' | 'switch (Advancement.afterApproval(definition, gate, pending)) {' || false
        'a longer name' | 'resumeAfterGate(order);' || false
        'a javadoc link' | '/** {@link Advancement#afterGate(PipelineDefinition, StageDefinition)} */' || false
        'a string literal' | 'log("afterGate(");' || false
    }

    /** Every production Java source outside {@code :test-fixtures}, by relative path, comments stripped. */
    private static Map<String, String> productionCode() {
        def sources = RepoSourceTree.productionSources {
            it.endsWith('.java') && !it.startsWith('test-fixtures/')
        }
        assert sources.size() >= RepoSourceTree.KNOWN_PRODUCTION_SOURCES
        sources.collectEntries {
            [(RepoSourceTree.relative(it)): RepoSourceTree.code(it)]
        }
    }

    /** The paths whose comment-stripped code the detector fires on, sorted — the gate's report. */
    private static List<String> offenders(Map<String, String> code, Closure<Boolean> detector) {
        code.findAll { path, text -> detector(path, text) }.keySet().sort()
    }

    private static String fqn() {
        POSITION_FQN.replace('\\.', '.')
    }

    /**
     * Whether the code constructs a {@code Position} variant: {@code new Position.X(} or {@code
     * Position.X::new}, with or without a package prefix; or, in a file that brings the nested type
     * into scope (an import of {@code ...engine.Position.X} or {@code ...engine.Position.*}, plain
     * or static, or {@code Position.java} itself), {@code new X(} or {@code X::new}.
     */
    private static boolean constructsPosition(String path, String code) {
        def text = blankLiterals(code)
        if (text =~ /\bnew\s+(?:[\w$]+\s*\.\s*)*Position\s*\.\s*${VARIANT}\s*\(/ ||
                text =~ /\bPosition\s*\.\s*${VARIANT}\s*::\s*new\b/) {
            return true
        }
        boolean nestedInScope = path.endsWith('/domain/engine/Position.java') ||
                text =~ /(?m)^\s*import\s+(?:static\s+)?${POSITION_FQN}\s*\.\s*(?:${VARIANT}|\*)\s*;/
        nestedInScope && (text =~ /(?<![\w.$])new\s+${VARIANT}\s*\(/ ||
                text =~ /(?<![\w.$])${VARIANT}\s*::\s*new\b/)
    }

    /** Whether the code picks the first stage of a pipeline: {@code stages().getFirst()} or {@code stages().get(0)}. */
    private static boolean picksFirstStage(String code) {
        blankLiterals(code) =~ /\bstages\s*\(\s*\)\s*\.\s*(?:getFirst\s*\(\s*\)|get\s*\(\s*0\s*\))/
    }

    /**
     * Whether the code compares {@code attemptsUsed} — the accessor or the bare field — with
     * anything, on either side of {@code <}, {@code <=}, {@code >}, {@code >=}, {@code ==} or
     * {@code !=}. The {@code >} of a lambda arrow is not a comparison.
     */
    private static boolean comparesAttemptsUsed(String code) {
        def text = blankLiterals(code)
        text =~ /\battemptsUsed\b(?:\s*\(\s*\))?\s*${COMPARISON}/ ||
                text =~ /${COMPARISON}\s*(?:[\w$]+\s*(?:\(\s*\))?\s*\.\s*)*attemptsUsed\b/
    }

    /** Whether the code calls or references {@code transitionLimits} or {@code ruleLimitFor}. */
    private static boolean readsTransitionLimits(String code) {
        def text = blankLiterals(code)
        text =~ /\b(?:transitionLimits|ruleLimitFor)\s*\(/ ||
                text =~ /::\s*(?:transitionLimits|ruleLimitFor)\b/
    }

    /** Whether the code calls, declares or references {@code afterGate}. */
    private static boolean asksAfterGate(String code) {
        def text = blankLiterals(code)
        text =~ /\bafterGate\s*\(/ || text =~ /::\s*afterGate\b/
    }

    /** The code with every string literal's content emptied, so a quoted pattern is not code. */
    private static String blankLiterals(String code) {
        code.replaceAll(/"(?:\\.|[^"\\\n])*"/, '""')
    }
}
