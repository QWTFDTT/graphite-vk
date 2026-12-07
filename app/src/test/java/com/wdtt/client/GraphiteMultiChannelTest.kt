package com.wdtt.client
import java.net.URI
import java.net.URLDecoder
import org.junit.Assert.*
import org.junit.Test
class GraphiteMultiChannelTest {
 private fun parse(link:String)=URI(link).rawQuery.split('&').associate{val kv=it.split('=',limit=2);kv[0] to URLDecoder.decode(kv[1],"UTF-8")}
 @Test fun offlineCarriesChannelAndWorkerBudget(){val p=parse(GraphiteOfflineProfile.create("195.82.146.67","cap","Plan",8,5));assertEquals("5",p["calls"]);assertEquals("8",p["workers"])}
 @Test fun offlineIncludesPinnedControlWithoutFetching(){val control="https://195.82.146.67:56002/sub/"+"a".repeat(64)+"#pin=sha256%2Ftest";val p=parse(GraphiteOfflineProfile.create("195.82.146.67","cap","Plan",4,2,control));assertEquals(control,p["control"]);assertEquals(control,GraphiteGuestLimits.controlLink(control,"195.82.146.67:56000"))}
 @Test fun bracketedIpv6Accepted(){assertEquals("[2001:db8::1]:56000",parse(GraphiteOfflineProfile.create("[2001:db8::1]","cap","Plan",4))["peer"])}
 @Test(expected=IllegalArgumentException::class)fun cannotInjectDifferentControlHost(){GraphiteGuestLimits.controlLink("https://attacker.example/sub/"+"a".repeat(64)+"#pin=x","195.82.146.67:56000")}
}
