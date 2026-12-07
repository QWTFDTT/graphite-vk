package com.wdtt.client
import org.junit.Assert.*
import org.junit.Test
class GraphiteRepairPolicyTest {
 @Test fun historicalSuccessNeverWinsOverCurrentError(){assertEquals("",GraphiteRepairPolicy.visibleCurrentStatus("Сервер обновлён","Ошибка SSH"))}
 @Test fun currentSuccessVisibleWithoutError(){assertEquals("готово",GraphiteRepairPolicy.visibleCurrentStatus("готово",""))}
 @Test fun zeroExitNeedsSuccessMarker(){assertNotNull(GraphiteRepairPolicy.transferFailure(0,"",""))}
 @Test fun successAcceptsCompleteMarkerLineNotWholeStreamEquality(){assertNull(GraphiteRepairPolicy.transferFailure(0,"notice\nGRAPHITE_UPLOAD_OK\n",""))}
 @Test fun nonzeroExitCannotClaimSuccess(){assertNotNull(GraphiteRepairPolicy.transferFailure(1,"GRAPHITE_UPLOAD_OK",""))}
 @Test fun diskFullIsNotCalledChecksumFailure(){val s=GraphiteRepairPolicy.transferFailure(1,"","No space left on device")!!;assertTrue(s.contains("место"));assertFalse(s.contains("SHA-256"))}
 @Test fun hashErrorRequiresSpecificRemoteEvidence(){assertTrue(GraphiteRepairPolicy.transferFailure(65,"GRAPHITE_UPLOAD_BAD_HASH","")!!.contains("SHA-256"))}
 @Test fun absentExitIsAnUnconfirmedChannelFailure(){assertTrue(GraphiteRepairPolicy.transferFailure(-1,"","")!!.contains("не подтверждена"))}
 @Test fun missingToolIsExplained(){assertTrue(GraphiteRepairPolicy.transferFailure(69,"GRAPHITE_UPLOAD_NO_SHA256","")!!.contains("sha256sum"))}
 @Test fun sshTimeoutDoesNotBlamePassword(){assertTrue(GraphiteRepairPolicy.sshError("connect timed out",true).contains("сетевая"))}
 @Test fun actualAuthFailureIsDistinct(){assertTrue(GraphiteRepairPolicy.sshError("Auth fail",true).contains("авторизацию"))}
 @Test fun httpTimeoutNamesEndpointNotJavaStack(){val s=GraphiteRepairPolicy.adminError("SocketTimeoutException failed to connect","example.test");assertTrue(s.contains("example.test:56002"));assertFalse(s.contains("SocketTimeoutException"))}
 @Test fun layoutScaleDependsOnlyOnFontNotConnectionState(){assertEquals(1f,GraphiteRepairPolicy.headerScale(1f));assertEquals(1.8f,GraphiteRepairPolicy.headerScale(1.8f));assertEquals(1f,GraphiteRepairPolicy.headerScale(.8f))}
}
