package com.github.oinsio.gnomish.app.take;

import com.github.oinsio.gnomish.app.port.git.BaseRefusal;
import com.github.oinsio.gnomish.app.port.git.BaseRefusalReader;

/**
 * The closing paragraph every deterministic base park shares: what the factory did <em>not</em>
 * spend, why re-claiming would not help, and the one remedy that would. The four park reports of
 * add-base-ref-resolution ({@link FreshClaimBaseReport#underdetermined}, {@link
 * FreshClaimBaseReport#refused}, {@link ResumeBaseReport#unresolved}, {@link BaseLawReport#of})
 * repeated it verbatim; extracted at the fourth occurrence so the sentence an operator learns to
 * recognize cannot drift between reports (rule of three, {@code .claude/rules/manual-sync-pairs.md}).
 *
 * <p>Only the remedy differs per report, so it is the one thing a caller supplies. A report about a
 * refused base hands over the {@link BaseRefusal} and names its {@link BaseRefusalReader}, so the remedy
 * that closes it is one its operator can carry out. The reader owns the whole of it, the return of the
 * task included, and nothing is added here. That remedy is a carrier and leaves through the
 * comment plane's inline shape. Every other remedy is a factory-authored literal. Pure text, no I/O.
 *
 * <p>Implements FR2, FR6, FR9, FR12, FR13 of add-base-ref-resolution; FR12 of fix-torn-pair-read.
 */
final class ParkedBaseTrailer {

    private ParkedBaseTrailer() {}

    /**
     * Renders the trailer.
     *
     * @param remedy the report's own closing instruction, a factory-authored sentence; never blank
     * @return the trailer paragraph; never blank
     */
    static String withRemedy(String remedy) {
        return "No stage attempt was spent and the claim was not released: the failure is deterministic,"
                + " so re-claiming would only repeat it. " + remedy;
    }

    /**
     * Renders the trailer of a report about a refused base.
     *
     * @param reader whose task the report is about; never null
     * @param refusal the refusal the report is about; never null
     * @return the trailer paragraph, closing with the refusal's remedy as this reader can carry it out;
     *     never blank
     */
    static String of(BaseRefusalReader reader, BaseRefusal refusal) {
        return withRemedy(reader.instruction(refusal.remedy()).forCommentInline());
    }
}
