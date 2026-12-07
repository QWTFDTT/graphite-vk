package com.wdtt.client
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.runBlocking
class GraphiteRepair1218Test {
 private val own=setOf("net.graphite.vk");private val ozon="ru.ozon.app.android"
 @Test fun clickingAutomaticOzonRemovesIt(){val s=GraphiteAppRoutingPolicy.editedChoice("auto",emptySet(),own,ozon);assertFalse(ozon in s);assertTrue((GraphiteRuApps.packages-ozon).all{it in s})}
 @Test fun clickingFullModeAddsJustThisApp(){assertEquals(own+ozon,GraphiteAppRoutingPolicy.editedChoice("full",setOf("old.manual"),own,ozon))}
 @Test fun anyOrdinaryAppCanBeAddedThenRemoved(){val a=GraphiteAppRoutingPolicy.editedChoice("auto",emptySet(),own,"test.browser");assertTrue("test.browser" in a);assertFalse("test.browser" in GraphiteAppRoutingPolicy.editedChoice("manual",a,own,"test.browser"))}
 @Test fun vkAppIsEditableWithoutIncludingGraphiteItself(){val a=GraphiteAppRoutingPolicy.editedChoice("manual",setOf("com.vkontakte.android"),own,"com.vkontakte.android");assertFalse("com.vkontakte.android" in a);assertTrue(own.all{it in a})}
 @Test fun firstStepTimeoutUsesReserve()=runBlocking {var reserve=0;GraphiteBootstrapPolicy.networkFallback({throw java.net.SocketTimeoutException()},{reserve++;Unit});assertEquals(1,reserve)}
 @Test fun lateTurnTimeoutAfterSuccessfulPrepareUsesReserve()=runBlocking {val order=mutableListOf<String>();GraphiteBootstrapPolicy.networkFallback({order+="prepare";order+="subscription";throw java.net.SocketTimeoutException("turn")},{order+="localVK"});assertEquals(listOf("prepare","subscription","localVK"),order)}
 @Test fun wrappedSubscriptionTimeoutUsesReserve()=runBlocking {var called=false;GraphiteBootstrapPolicy.networkFallback({throw IllegalArgumentException("import",java.net.ConnectException())},{called=true});assertTrue(called)}
 @Test fun certificateTimeoutCauseStillFailsClosed(){assertFalse(GraphiteBootstrapPolicy.networkFailure(javax.net.ssl.SSLException("pin",java.net.SocketTimeoutException())))}
 @Test fun serverDenialNeverUsesReserve()=runBlocking {var called=false;try{GraphiteBootstrapPolicy.networkFallback({throw IllegalArgumentException("HTTP 403")},{called=true})}catch(_:IllegalArgumentException){};assertFalse(called)}
 @Test fun cancellationNeverUsesReserve()=runBlocking {var called=false;try{GraphiteBootstrapPolicy.networkFallback({throw java.util.concurrent.CancellationException()},{called=true})}catch(_:java.util.concurrent.CancellationException){};assertFalse(called)}
}
