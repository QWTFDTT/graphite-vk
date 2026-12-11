package com.wdtt.client
import org.junit.Assert.*
import org.junit.Test
class GraphiteFastPolicyTest {
 @Test fun clockStartsWithHoursMinutesSeconds(){assertEquals("00:00:00",GraphiteFastPolicy.clock(0))}
 @Test fun clockUsesWholeSeconds(){assertEquals("00:00:01",GraphiteFastPolicy.clock(1999))}
 @Test fun clockHandlesLongSessions(){assertEquals("25:01:01",GraphiteFastPolicy.clock(90061000))}
 @Test fun clockNeverBecomesNegative(){assertEquals("00:00:00",GraphiteFastPolicy.clock(-1000))}
 @Test fun reserveMarginIsRequired(){assertFalse(GraphiteFastPolicy.fresh(61000,1000));assertTrue(GraphiteFastPolicy.fresh(61001,1000))}
 @Test fun primaryKeepsChanceButWarmReserveAvoidsLongWait(){assertEquals(8000L,GraphiteFastPolicy.primaryBudget(true));assertEquals(15000L,GraphiteFastPolicy.primaryBudget(false))}
 @Test fun guestGroupsRemainSeparateAndBounded(){val groups=GraphiteFastPolicy.guestAliases(10);assertEquals(10,groups.toSet().size);assertEquals("graphite_teams_guest_v1",groups.first());assertEquals("graphite_teams_guest_10_v1",groups.last())}
 @Test(expected=IllegalArgumentException::class)fun cannotExceedAssignedMaximum(){GraphiteFastPolicy.guestAliases(11)}
 @Test(expected=IllegalArgumentException::class)fun cannotCreateZeroChannels(){GraphiteFastPolicy.guestAliases(0)}
}
