package com.wdtt.client
import org.junit.Assert.*
import org.junit.Test
class GraphiteRoutingChoiceTest {
 private val ozon="ru.ozon.app.android";private val transport=setOf("vk")
 @Test fun autoUsesBundledApps(){assertTrue(ozon in GraphiteAppRoutingPolicy.choiceDirectPackages("auto",emptySet(),transport))}
 @Test fun fullOnlyExcludesRequiredTransport(){assertEquals(transport,GraphiteAppRoutingPolicy.choiceDirectPackages("full",setOf(ozon),transport))}
 @Test fun manualCanReturnOzonToVpn(){assertFalse(ozon in GraphiteAppRoutingPolicy.choiceDirectPackages("manual",emptySet(),transport))}
 @Test fun manualCanDirectAnyChosenApp(){assertTrue("chrome" in GraphiteAppRoutingPolicy.choiceDirectPackages("manual",setOf("chrome"),transport))}
 @Test fun transportCannotBeRemovedInAnyMode(){for(m in listOf("auto","full","manual"))assertTrue("vk" in GraphiteAppRoutingPolicy.choiceDirectPackages(m,emptySet(),transport))}
 @Test fun uninstalledPackagesAreFiltered(){assertEquals(setOf(ozon),GraphiteAppRoutingPolicy.choicePlan("auto",emptySet(),transport,setOf(ozon)).packages)}
 @Test fun unknownModeFallsBackToAuto(){assertTrue(ozon in GraphiteAppRoutingPolicy.choiceDirectPackages("broken",emptySet(),transport))}
}
