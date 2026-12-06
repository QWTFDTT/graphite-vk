package com.wdtt.client

import org.junit.Assert.*
import org.junit.Test

class ConnectionStartupPolicyTest {
 private fun state(step:ConnectionStep)=ConnectionPipelineState(current=step,visible=true)
 @Test fun lateRelayCannotRewindVpn(){val s=state(ConnectionStep.VPN);assertEquals(ConnectionStep.VPN,advanceGraphiteStartup(s,ConnectionStep.TURN,ConnectionStep.DTLS).current)}
 @Test fun lateWorkerCannotReopenDone(){val s=state(ConnectionStep.DONE);assertEquals(s,advanceGraphiteStartup(s,ConnectionStep.TURN,ConnectionStep.DTLS))}
 @Test fun lateSuccessCannotClearFailure(){val s=state(ConnectionStep.DTLS).copy(failed=ConnectionStep.DTLS,timedOut=true);assertEquals(s,advanceGraphiteStartup(s,ConnectionStep.DTLS,ConnectionStep.WORKERS))}
 @Test fun invisiblePipelineStaysInvisible(){val s=ConnectionPipelineState();assertEquals(s,advanceGraphiteStartup(s,ConnectionStep.TURN,ConnectionStep.DTLS))}
 @Test fun forwardProgressRecordsCompletedStep(){val n=advanceGraphiteStartup(state(ConnectionStep.DTLS),ConnectionStep.DTLS,ConnectionStep.WORKERS);assertEquals(ConnectionStep.WORKERS,n.current);assertTrue(ConnectionStep.DTLS in n.completed)}
 @Test fun duplicateProgressIsIdempotent(){val s=state(ConnectionStep.DTLS);val n=advanceGraphiteStartup(s,ConnectionStep.TURN,ConnectionStep.DTLS);assertEquals(n,advanceGraphiteStartup(n,ConnectionStep.TURN,ConnectionStep.DTLS))}
 @Test fun dtlsBudgetExceedsNativeTwentySecondHandshake(){assertTrue(graphiteStartupTimeoutMs(ConnectionStep.DTLS)>20_000L);assertTrue(graphiteStartupTimeoutMs(ConnectionStep.DTLS)<=45_000L)}
 @Test fun configWaitIsBoundedAndDoesNotWaitForAllWorkers(){assertEquals(45_000L,graphiteStartupTimeoutMs(ConnectionStep.WORKERS));assertEquals(20_000L,graphiteStartupTimeoutMs(ConnectionStep.VPN))}
}
