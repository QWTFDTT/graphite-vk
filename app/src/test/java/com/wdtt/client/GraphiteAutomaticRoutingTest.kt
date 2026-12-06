package com.wdtt.client
import org.junit.Assert.*
import org.junit.Test
class GraphiteAutomaticRoutingTest {
 private val ozon="ru.ozon.app.android"
 private val chrome="com.android.chrome"
 @Test fun automaticOzonNeedsNoSelectedCheckbox(){assertTrue(ozon in GraphiteAppRoutingPolicy.automaticPlan(emptySet(),false,emptySet(),setOf(ozon)).packages)}
 @Test fun oldWhitelistCannotOverrideBuiltInOzon(){assertTrue(ozon in GraphiteAppRoutingPolicy.automaticPlan(setOf(ozon),true,emptySet(),setOf(ozon)).packages)}
 @Test fun oldWhitelistDoesNotInvertVpnAppToDirect(){assertFalse(chrome in GraphiteAppRoutingPolicy.automaticPlan(setOf(chrome),true,emptySet(),setOf(ozon,chrome)).packages)}
 @Test fun actualPlanNeverUsesWhitelistMode(){assertFalse(GraphiteAppRoutingPolicy.automaticPlan(emptySet(),true,emptySet(),setOf(ozon)).onlySelected)}
 @Test fun intentionalLegacyDirectExceptionsAreRetained(){assertTrue(chrome in GraphiteAppRoutingPolicy.automaticPlan(setOf(chrome),false,emptySet(),setOf(chrome)).packages)}
 @Test fun browserDefaultsToVpn(){assertFalse(chrome in GraphiteAppRoutingPolicy.automaticPlan(emptySet(),false,emptySet(),setOf(chrome)).packages)}
 @Test fun transportIsAlwaysDirect(){assertTrue("vk" in GraphiteAppRoutingPolicy.automaticPlan(emptySet(),false,setOf("vk"),setOf("vk")).packages)}
 @Test fun uninstalledAppsAreNeverPassedToAndroid(){assertEquals(setOf(ozon),GraphiteAppRoutingPolicy.automaticPlan(emptySet(),false,emptySet(),setOf(ozon)).packages)}
 @Test fun legacyWhitelistMigrationIsEmpty(){assertEquals(emptySet<String>(),GraphiteAppRoutingPolicy.legacyDirectExceptions(setOf(chrome),true))}
 @Test fun directPackagePolicyHasNoRuntimeDisableOrForcedVpnInput(){assertTrue(GraphiteRuApps.packages.all{it in GraphiteAppRoutingPolicy.automaticDirectPackages(emptySet(),false,emptySet())})}
}
