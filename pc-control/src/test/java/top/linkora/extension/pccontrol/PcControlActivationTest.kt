package top.linkora.extension.pccontrol

import org.junit.Assert.assertEquals
import org.junit.Test

class PcControlActivationTest {
    private val action = "top.linkora.pccontrol.ACTIVATE_QA"

    @Test
    fun activatesOnlyForTheContractAction() {
        assertEquals(
            PcControlActivation.Decision.Activate("activation requested"),
            PcControlActivation.decide(action, action, enabled = true),
        )
    }

    @Test
    fun deactivatesOnTheSameActionWithEnabledFalse() {
        assertEquals(
            PcControlActivation.Decision.Deactivate("deactivation requested"),
            PcControlActivation.decide(action, action, enabled = false),
        )
    }

    @Test
    fun ignoresForeignActionEvenWhenEnabled() {
        assertEquals(
            PcControlActivation.Decision.Ignore("unexpected action top.linkora.pccontrol.ACTIVATE"),
            PcControlActivation.decide(
                "top.linkora.pccontrol.ACTIVATE",
                action,
                enabled = true,
            ),
        )
    }

    @Test
    fun ignoresMissingAction() {
        assertEquals(
            PcControlActivation.Decision.Ignore("unexpected action null"),
            PcControlActivation.decide(null, action, enabled = true),
        )
    }
}
