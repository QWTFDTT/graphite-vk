package com.wdtt.client
import org.junit.Assert.*
import org.junit.Test

class GraphiteRuntimePolicyTest {
    @Test fun acceptsOnlyVkHttpsHosts(){
        assertTrue(isTrustedVkAuthUrl("https://oauth.vk.com/authorize"))
        assertTrue(isTrustedVkAuthUrl("https://login.vk.ru/?act=grant_access"))
        assertFalse(isTrustedVkAuthUrl("http://login.vk.com/"))
        assertFalse(isTrustedVkAuthUrl("https://vk.com.evil.example/"))
        assertFalse(isTrustedVkAuthUrl("https://vk.com@evil.example/"))
        assertFalse(isTrustedVkAuthUrl("https://evil.example@vk.com/"))
        assertFalse(isTrustedVkAuthUrl("https://vk.ru:8443/"))
        assertFalse(isTrustedVkAuthUrl("not a URL"))
    }
    @Test fun removesDeadAndDuplicateCalls(){
        assertEquals(listOf("a","c"),retainedGraphiteCalls(" a,b,a,,c ",setOf("b"),3))
    }
    @Test fun trimsSurplusWithoutCreatingCalls(){
        assertEquals(listOf("a","b"),retainedGraphiteCalls("a,b,c,d",emptySet(),2))
    }
    @Test fun handlesAllDeadCalls(){
        assertTrue(retainedGraphiteCalls("a,b",setOf("a","b"),3).isEmpty())
    }
    @Test fun boundsAllocation(){
        assertEquals(listOf("a"),retainedGraphiteCalls("a,b",emptySet(),0))
        assertEquals(10,retainedGraphiteCalls((1..20).joinToString(","),emptySet(),100).size)
    }

    @Test fun administratorKeepsVpnAndAdminTabs(){
        assertEquals(listOf("VPN","Маршруты","Настройки","Админка"),graphiteTabs(true))
    }
    @Test fun subscriberKeepsSimpleVpnTabs(){
        assertEquals(listOf("VPN","Маршруты","Настройки"),graphiteTabs(false))
    }
}
