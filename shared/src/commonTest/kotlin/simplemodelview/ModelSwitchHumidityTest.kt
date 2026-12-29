package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals

/** The three-level stack over 2-m humidity, the view for thinking about the long range, goes from one model to the other. */
class ModelSwitchHumidityTest {
    private val stored = ModelPick("hw", 300, "speed")
    private fun stack(color: String) = ModelPick("hw", WindProducts.STACK, color)

    @Test fun theStackOverDewpointIsTheSameInBoth() {
        assertEquals(stack("td2m"), ModelSwitch.counterpart(stack("td2m"), true, stored))
        assertEquals(stack("td2m"), ModelSwitch.counterpart(stack("td2m"), false, stored))
    }

    @Test fun relativeHumidityWhichAifsLacksBecomesTheDewpoint() = assertEquals(stack("td2m"), ModelSwitch.counterpart(stack("rh2m"), true, stored))
}
