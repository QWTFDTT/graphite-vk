package com.wdtt.client
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.CancellationException

class GraphiteReliabilityTest {
 @Test fun encryptedBackupRoundTrip(){val raw="{\"users\":{\"passwords\":{}}}".toByteArray();val encrypted=GraphiteBackupCrypto.seal(raw,"long-safe-password".toCharArray());assertTrue(GraphiteBackupCrypto.encrypted(encrypted));assertArrayEquals(raw,GraphiteBackupCrypto.open(encrypted,"long-safe-password".toCharArray()))}
 @Test(expected=IllegalArgumentException::class)fun wrongBackupPasswordDoesNotDecrypt(){val e=GraphiteBackupCrypto.seal("{}".toByteArray(),"correct-password".toCharArray());GraphiteBackupCrypto.open(e,"wrong-password".toCharArray())}
 @Test(expected=IllegalArgumentException::class)fun tamperedBackupRejected(){val e=GraphiteBackupCrypto.seal("{}".toByteArray(),"correct-password".toCharArray());e[e.lastIndex]=(e.last().toInt() xor 1).toByte();GraphiteBackupCrypto.open(e,"correct-password".toCharArray())}
 @Test(expected=IllegalArgumentException::class)fun shortBackupPasswordRejected(){GraphiteBackupCrypto.seal("{}".toByteArray(),"123".toCharArray())}
 @Test fun freshSaltAndNonceEveryExport(){val a=GraphiteBackupCrypto.seal("{}".toByteArray(),"correct-password".toCharArray());val b=GraphiteBackupCrypto.seal("{}".toByteArray(),"correct-password".toCharArray());assertFalse(a.contentEquals(b))}
 @Test fun legacyPlainJsonCanBeValidated(){val raw="{\"passwords\":{}}".toByteArray();assertArrayEquals(raw,GraphiteBackupCrypto.open(raw,charArrayOf()))}
 @Test fun networkFailureAllowsReserve(){assertTrue(GraphiteTransportPolicy.reserveAllowed(java.net.SocketTimeoutException()));assertTrue(GraphiteTransportPolicy.reserveAllowed(GraphiteCallUnavailable("VK unavailable")))}
 @Test fun certificateFailureNeverAllowsReserve(){assertFalse(GraphiteTransportPolicy.reserveAllowed(javax.net.ssl.SSLHandshakeException("bad pin")))}
 @Test fun cancelledStartNeverAllowsReserve(){assertFalse(GraphiteTransportPolicy.reserveAllowed(CancellationException("stop")))}
 @Test fun invalidAccessNeverAllowsReserve(){assertFalse(GraphiteTransportPolicy.reserveAllowed(IllegalArgumentException("access revoked")))}
 @Test fun reservesOnlyAfterZeroWorkersDeadline(){assertFalse(GraphiteTransportPolicy.shouldReserve("auto","calls",0,true,11999,false));assertTrue(GraphiteTransportPolicy.shouldReserve("auto","calls",0,true,12000,false))}
 @Test fun noSwitchForPartialCapacityOrOffline(){assertFalse(GraphiteTransportPolicy.shouldReserve("auto","calls",1,true,99999,false));assertFalse(GraphiteTransportPolicy.shouldReserve("auto","calls",0,false,99999,false))}
 @Test fun noLoopOrAuthBypass(){assertFalse(GraphiteTransportPolicy.shouldReserve("auto","teams",0,true,99999,false));assertFalse(GraphiteTransportPolicy.shouldReserve("calls","calls",0,true,99999,false));assertFalse(GraphiteTransportPolicy.shouldReserve("auto","calls",0,true,99999,true))}
}
