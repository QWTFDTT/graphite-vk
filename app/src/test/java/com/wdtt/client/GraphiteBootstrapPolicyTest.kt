package com.wdtt.client
import org.junit.Assert.*
import org.junit.Test
class GraphiteBootstrapPolicyTest {
 @Test fun matchingSavedAdminCanUseOwnVk(){assertTrue(GraphiteBootstrapPolicy.allowLocal("admin","admin",true,true,true,3,true))}
 @Test fun subscriberCannotUseAdminFallback(){assertFalse(GraphiteBootstrapPolicy.allowLocal("user","subscription",true,true,true,3,true))}
 @Test fun wrongServerCannotReuseSavedAccess(){assertFalse(GraphiteBootstrapPolicy.allowLocal("admin","admin",false,true,true,3,true))}
 @Test fun changedPinCannotReuseSavedAccess(){assertFalse(GraphiteBootstrapPolicy.allowLocal("admin","admin",true,false,true,3,true))}
 @Test fun noMasterPasswordFallback(){assertFalse(GraphiteBootstrapPolicy.allowLocal("admin","admin",true,true,false,3,true))}
 @Test fun noVkSessionFailsClosed(){assertFalse(GraphiteBootstrapPolicy.allowLocal("admin","admin",true,true,true,3,false))}
 @Test fun noCallsCannotStart(){assertFalse(GraphiteBootstrapPolicy.allowLocal("admin","admin",true,true,true,0,true))}
 @Test fun timeoutCanUseFreshVkRoute(){assertTrue(GraphiteBootstrapPolicy.networkFailure(java.net.SocketTimeoutException()))}
 @Test fun certificateFailureCannotTriggerFallback(){assertFalse(GraphiteBootstrapPolicy.networkFailure(javax.net.ssl.SSLException("bad pin")))}
 @Test fun serverDenialCannotTriggerFallback(){assertFalse(GraphiteBootstrapPolicy.networkFailure(IllegalArgumentException("HTTP 403")))}
 @Test fun compactPortraitFits(){val h=480f;assertTrue(GraphiteBootstrapPolicy.powerSize(h,true)+292f<=h)}
 @Test fun landscapeUsesCompactControls(){val h=240f;assertTrue(GraphiteBootstrapPolicy.powerSize(h,false)+152f<=h)}
}
