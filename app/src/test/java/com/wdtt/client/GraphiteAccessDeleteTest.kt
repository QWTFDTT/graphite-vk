package com.wdtt.client
import org.junit.Assert.*
import org.junit.Test
class GraphiteAccessDeleteTest {
    @Test fun allowsOrdinaryRevocation(){assertTrue(graphiteCanDeleteAccess("user","master","admin",true))}
    @Test fun masterCannotBeDeleted(){assertFalse(graphiteCanDeleteAccess("master","master","other",false))}
    @Test fun activeProfileCannotDeleteItself(){assertFalse(graphiteCanDeleteAccess("user","master","user",true))}
    @Test fun inactiveProfileCanBeRevoked(){assertTrue(graphiteCanDeleteAccess("user","master","user",false))}
    @Test fun blankCannotBeDeleted(){assertFalse(graphiteCanDeleteAccess("","master","other",false))}
}
