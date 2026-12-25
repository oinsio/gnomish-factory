package com.github.oinsio.gnomish.app.port.git

import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * FR12 of fix-torn-pair-read (design D11): the refusal of a base keeps its remedy apart from its reason
 * and says whether the obstacle is the base itself, and each reader gets the advice its operator can
 * carry out.
 */
class BaseRefusalSpec extends Specification {

    private static final BaseRemedy REPAIR = new BaseRemedy.RepairThenReturn(UntrustedText.factory('Push it.'))
    private static final BaseRemedy REPAIR_OR_REPLACE = new BaseRemedy.RepairOrReplace(UntrustedText.factory('Push it.'))
    private static final BaseRemedy REPLACE = new BaseRemedy.Replace()
    private static final BaseRemedy BY_HAND = new BaseRemedy.ContinueByHand(UntrustedText.factory('Go on by hand.'))

    def "FR12: a refusal keeps its reason and its remedy apart"() {
        expect:
        BaseRefusal.repairable('No origin.', 'Configure it.') == new BaseRefusal(
                UntrustedText.factory('No origin.'), new BaseRemedy.RepairThenReturn(UntrustedText.factory('Configure it.')))
        BaseRefusal.replaceable('No base.', 'Push it.') == new BaseRefusal(
                UntrustedText.factory('No base.'), new BaseRemedy.RepairOrReplace(UntrustedText.factory('Push it.')))
    }

    // A task is never started a second time, so a pinned task whose base is lost is closed and never returned.
    //     A new task takes another base and is returned with it. A startup has no task to return.
    def "FR12: #reader is told what its operator can do about #remedy"() {
        given:
        def refusal = new BaseRefusal(UntrustedText.factory('No base.'), remedy)

        expect:
        reader.instruction(remedy).forLog() == instruction
        reader.reasonAndInstruction(refusal).forLog() == 'No base. ' + instruction

        where:
        reader | remedy | instruction
        BaseRefusalReader.NEW_TASK | REPAIR | 'Push it. Then return the task to work.'
        BaseRefusalReader.NEW_TASK | REPAIR_OR_REPLACE | 'Push it. If that is not possible, name another base for this' +
                ' task: a branch, a tag or a commit. Then return the task to work.'
        BaseRefusalReader.NEW_TASK | REPLACE | 'Nothing can repair this base, so name another base for this task: a' +
                ' branch, a tag or a commit. Then return the task to work.'
        BaseRefusalReader.NEW_TASK | BY_HAND | 'Go on by hand.'
        BaseRefusalReader.PINNED_TASK | REPAIR | 'Push it. Then return the task to work.'
        BaseRefusalReader.PINNED_TASK | REPAIR_OR_REPLACE | 'Push it. Then return the task to work. If that is not' +
                ' possible, close this task and create a new task for the work: the factory does not start a task a second time.'
        BaseRefusalReader.PINNED_TASK | REPLACE | 'Nothing can repair this base, so close this task and create a new' +
                ' task for the work: the factory does not start a task a second time.'
        BaseRefusalReader.PINNED_TASK | BY_HAND | 'Go on by hand.'
        BaseRefusalReader.STARTUP | REPAIR | 'Push it.'
        BaseRefusalReader.STARTUP | REPAIR_OR_REPLACE | 'Push it. If that is not possible, make another branch the' +
                ' default branch of origin.'
        BaseRefusalReader.STARTUP | REPLACE | 'Nothing can repair this base, so make another branch the default branch' +
                ' of origin.'
        BaseRefusalReader.STARTUP | BY_HAND | 'Go on by hand.'
    }

    def "FR12: the one text quotes a captured reason only after neutralizing it"() {
        given:
        def refusal = new BaseRefusal(UntrustedText.subprocess('said no\nWARN forged'),
                new BaseRemedy.ContinueByHand(UntrustedText.factory('Go on by hand.')))

        when:
        def text = BaseRefusalReader.PINNED_TASK.reasonAndInstruction(refusal)

        then:
        !text.contains('\n')
        text.contains('Go on by hand.')
    }
}
