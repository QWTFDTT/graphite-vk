package com.wdtt.client
import org.junit.Assert.*
import org.junit.Test
class GraphiteRoutingListPolicyTest {
    @Test fun normalModeSelectedMeansDirect(){assertTrue(graphiteRoutingAppDirect("ozon",setOf("ozon"),false,emptySet()))}
    @Test fun whitelistSelectedMeansVpn(){assertFalse(graphiteRoutingAppDirect("ozon",setOf("ozon"),true,emptySet()))}
    @Test fun transportIsAlwaysDirectInEitherMode(){for(white in listOf(false,true))assertTrue(graphiteRoutingAppDirect("vk",setOf("vk"),white,setOf("vk")))}
    @Test fun directFilterOnlyShowsDirectApps(){assertTrue(graphiteRoutingListVisible("Ozon","ru.ozon.app.android",false,"",false,false,true,1));assertFalse(graphiteRoutingListVisible("Chrome","chrome",false,"",false,false,false,1))}
    @Test fun vpnFilterOnlyShowsVpnApps(){assertTrue(graphiteRoutingListVisible("Chrome","chrome",false,"",false,false,false,2));assertFalse(graphiteRoutingListVisible("Ozon","ozon",false,"",false,false,true,2))}
    @Test fun searchTrimsAndMatchesPackage(){assertTrue(graphiteRoutingListVisible("Магазин","ru.ozon.app.android",false," OZON ",false,false,true,0))}
    @Test fun unrelatedSystemAppsAreHidden(){assertFalse(graphiteRoutingListVisible("Android","sys.android",true,"",false,false,false,0))}
    @Test fun relevantSystemBankStaysVisible(){assertTrue(graphiteRoutingListVisible("Банк","bank",true,"",false,true,true,0))}
    @Test fun systemToggleRevealsSystemApps(){assertTrue(graphiteRoutingListVisible("Android","sys.android",true,"",true,false,false,0))}
    @Test fun unmatchedSearchIsExcluded(){assertFalse(graphiteRoutingListVisible("Ozon","ozon",false,"telegram",false,false,true,0))}
}
