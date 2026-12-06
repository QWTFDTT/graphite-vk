package com.wdtt.client

import org.junit.Assert.*
import org.junit.Test

class GraphiteAppRoutingPolicyTest {
    private val ozon="ru.ozon.app.android"
    private val wb="com.wildberries.ru"
    private val bank="ru.sberbankmobile"
    private val browser="com.android.chrome"
    private val telegram="org.telegram.messenger"
    private val transport=setOf("net.graphite.vk","com.vkontakte.android","com.vk.calls")
    private val installed=transport+setOf(ozon,wb,bank,browser,telegram)
    private fun plan(selected:Set<String> = emptySet(),white:Boolean=false,builtIn:Boolean=true,forced:Set<String> = emptySet(),available:Set<String> = installed)=
        GraphiteAppRoutingPolicy.plan(selected,white,builtIn,forced,transport,available)
    @Test fun defaultPresetExcludesEntireOzonAndBankApps(){
        val p=plan();assertFalse(p.onlySelected);assertTrue(p.packages.containsAll(setOf(ozon,wb,bank)))
    }
    @Test fun browsersAndTelegramRemainInsideVpn(){
        val p=plan();assertFalse(browser in p.packages);assertFalse(telegram in p.packages)
    }
    @Test fun disablingPresetRetainsTransportOnly(){assertEquals(transport,plan(builtIn=false).packages)}
    @Test fun manualBypassWorksWhenPresetIsDisabled(){assertEquals(transport+browser,plan(setOf(browser),builtIn=false).packages)}
    @Test fun manualForceVpnOverridesAutomaticOzonRule(){assertFalse(ozon in plan(forced=setOf(ozon)).packages)}
    @Test fun explicitManualDirectRuleSurvivesPresetToggle(){assertTrue(ozon in plan(setOf(ozon),builtIn=false).packages)}
    @Test fun manualDirectWinsIfLegacySelectionAndForceBothExist(){assertTrue(ozon in plan(setOf(ozon),forced=setOf(ozon)).packages)}
    @Test fun whitelistCanExplicitlyTunnelAnAutomaticApp(){val p=plan(setOf(ozon),white=true);assertTrue(p.onlySelected);assertEquals(setOf(ozon),p.packages)}
    @Test fun whitelistAlwaysRemovesTransport(){assertEquals(setOf(browser),plan(transport+browser,white=true).packages)}
    @Test(expected=IllegalArgumentException::class) fun emptyWhitelistCannotSilentlyTunnelEverything(){plan(white=true)}
    @Test(expected=IllegalArgumentException::class) fun uninstalledSelectionCannotCreateEmptyWhitelist(){plan(setOf("missing.app"),white=true)}
    @Test fun uninstalledPackagesAreNotPassedToAndroidBuilder(){assertEquals(setOf(ozon),plan(available=setOf(ozon)).packages)}
    @Test fun mandatoryTransportCannotBeForcedIntoVpn(){assertTrue(plan(forced=transport).packages.containsAll(transport))}
    @Test fun packageParsingTrimsAndDeduplicates(){assertEquals(setOf(ozon,wb),GraphiteAppRoutingPolicy.parse(" $ozon,,$wb,$ozon "))}
    @Test fun bundledRulesAreExactOfflinePackageIds(){assertEquals(303,GraphiteRuApps.packages.size);assertTrue(GraphiteRuApps.packages.all{it.matches(Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+"))})}
    @Test fun uncheckingAutomaticAppActuallyForcesVpn(){
        val off=GraphiteAppRoutingPolicy.toggle(emptySet(),false,true,emptySet(),ozon)
        assertFalse(ozon in plan(off.selected,forced=off.forcedVpn).packages)
        val on=GraphiteAppRoutingPolicy.toggle(off.selected,false,true,off.forcedVpn,ozon)
        assertTrue(ozon in plan(on.selected,forced=on.forcedVpn).packages)
    }
    @Test fun uncheckingAlsoRemovesLegacyManualBypass(){
        val off=GraphiteAppRoutingPolicy.toggle(setOf(ozon),false,true,emptySet(),ozon)
        assertFalse(ozon in plan(off.selected,forced=off.forcedVpn).packages)
    }
    @Test fun whitelistSelectionIsNotAnAutomaticException(){
        val next=GraphiteAppRoutingPolicy.toggle(emptySet(),true,true,emptySet(),ozon)
        assertEquals(setOf(ozon),plan(next.selected,white=true,forced=next.forcedVpn).packages)
    }
    @Test fun manualNonPresetSelectionTogglesNormally(){
        val next=GraphiteAppRoutingPolicy.toggle(emptySet(),false,true,emptySet(),browser)
        assertTrue(browser in plan(next.selected,forced=next.forcedVpn).packages)
    }
}
