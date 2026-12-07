package com.wdtt.client
import org.junit.Assert.*
import org.junit.Test
class GraphiteTeamsPolicyTest {
 @Test fun profileKeyStableAndSeparatesCapabilities(){
  assertEquals(GraphiteTeamsPolicy.profileKey("server:56000","key"),GraphiteTeamsPolicy.profileKey("server:56000","key"))
  assertNotEquals(GraphiteTeamsPolicy.profileKey("server:56000","key"),GraphiteTeamsPolicy.profileKey("server:56000","other"))
  assertNotEquals(GraphiteTeamsPolicy.profileKey("server:56000","key"),GraphiteTeamsPolicy.profileKey("other:56000","key"))
  assertEquals(64,GraphiteTeamsPolicy.profileKey("server:56000","key").length)
 }
 @Test fun expiryIsBounded(){assertFalse(GraphiteTeamsPolicy.validExpiry(1000,1000));assertTrue(GraphiteTeamsPolicy.validExpiry(18000,1000));assertFalse(GraphiteTeamsPolicy.validExpiry(90000000,1000))}
 @Test fun networkErrorDoesNotBlameVps(){assertTrue(GraphiteTeamsPolicy.failure("NETWORK","guest").contains("не к IP вашего VPS"))}
 @Test fun uncertainWriteRequiresManualRetry(){assertTrue(GraphiteTeamsPolicy.failure("RETRY_REQUIRED","call").contains("Автоповтор отключён"))}
 @Test fun untrustedErrorTextIsNotReflected(){assertFalse(GraphiteTeamsPolicy.failure("private-secret", "private-secret").contains("private-secret"))}
}
