package com.wdtt.client
import java.net.URI
import java.net.URLDecoder
import org.junit.Assert.*
import org.junit.Test
class GraphiteOfflineProfileTest {
 private fun parse(link:String)=URI(link).rawQuery.split('&').associate{val kv=it.split('=',limit=2);URLDecoder.decode(kv[0],"UTF-8") to URLDecoder.decode(kv[1],"UTF-8")}
 @Test fun personalAccessRoundTripWithoutNetwork(){val p=parse(GraphiteOfflineProfile.create("195.82.146.67","cap+&=?ability","Мой профиль",4));assertEquals("195.82.146.67:56000",p["peer"]);assertEquals("cap+&=?ability",p["pass"]);assertEquals("teams",p["provider"]);assertEquals("1",p["calls"]);assertEquals("4",p["workers"])}
 @Test fun ipv6IsUnambiguous(){assertEquals("[2001:db8::1]:56000",parse(GraphiteOfflineProfile.create("2001:db8::1","key","x",4))["peer"])}
 @Test fun clampsWorkers(){assertEquals("8",parse(GraphiteOfflineProfile.create("vpn.example","key","x",999))["workers"])}
 @Test(expected=IllegalArgumentException::class)fun rejectsUserInfo(){GraphiteOfflineProfile.create("user@host","key","x",4)}
 @Test(expected=IllegalArgumentException::class)fun rejectsEmptyAccess(){GraphiteOfflineProfile.create("vpn.example","","x",4)}
}
