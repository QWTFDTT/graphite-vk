package com.wdtt.client

import org.junit.Assert.*
import org.junit.Test

class GraphiteBypassRuleInputTest {
    @Test fun cidrMaskIsNeverStripped(){assertEquals("10.0.0.0/8",GraphiteBypassRuleInput.normalize(" 10.0.0.0/8 "))}
    @Test fun invalidNumericPrefixIsNotBroadenedToOneHost(){assertEquals("10.0.0.0/bad",GraphiteBypassRuleInput.normalize("10.0.0.0/bad"))}
    @Test fun fullSpaceMaskIsPreservedForValidation(){assertEquals("0.0.0.0/0",GraphiteBypassRuleInput.normalize("0.0.0.0/0"))}
    @Test fun urlsStillBecomeHosts(){assertEquals("ozon.ru",GraphiteBypassRuleInput.normalize("https://ozon.ru/product/test?x=1"))}
    @Test fun bareDomainPathsStillWork(){assertEquals("ozon.ru",GraphiteBypassRuleInput.normalize("ozon.ru/product/test"))}
    @Test fun wildcardDomainSurvives(){assertEquals("*.ozon.ru",GraphiteBypassRuleInput.normalize("*.ozon.ru"))}
    @Test fun rawParsingRetainsCidrAndComments(){assertEquals(listOf("10.0.0.0/8","ozon.ru"),BypassRoutes.parseRules("10.0.0.0/8 # home\nozon.ru"))}
}
