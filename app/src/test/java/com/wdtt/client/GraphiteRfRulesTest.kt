package com.wdtt.client

import org.junit.Assert.*
import org.junit.Test

class GraphiteRfRulesTest {
    @Test fun presetIsOffForEmptyConfig() { assertFalse(GraphiteRfRules.isEnabled("")) }
    @Test fun presetIsEnabledAndDeduplicated() {
        val once=GraphiteRfRules.apply("example.org",true)
        assertTrue(GraphiteRfRules.isEnabled(once))
        assertEquals(once,GraphiteRfRules.apply(once,true))
        assertTrue(once.lines().contains("example.org"))
    }
    @Test fun unrelatedUserRulesSurviveToggle() {
        val user="example.org\n10.0.0.0/8"
        assertEquals(user,GraphiteRfRules.apply(GraphiteRfRules.apply(user,true),false))
    }
    @Test fun rulesAreDomainsNotWideRussianCidr() {
        assertTrue(GraphiteRfRules.domains.all { !it.contains('/') && it.contains('.') })
        assertEquals(GraphiteRfRules.domains.size,GraphiteRfRules.domains.distinct().size)
    }
}
