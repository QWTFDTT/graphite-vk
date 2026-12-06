package com.wdtt.client

import org.junit.Assert.*
import org.junit.Test

class GraphiteServerUpdatePolicyTest {
    @Test fun incompatibleServerFailsClosed(){
        for(code in listOf("DIFFERENT_SERVER_FAMILY","CUSTOM_SERVICE_EXECUTABLE","INCOMPATIBLE_SERVICE_ARGUMENTS")){
            val text=graphiteUpdateError(code)
            assertTrue(text.contains("остановлено"))
            assertFalse(text.contains("Сервер обновлён"))
        }
    }
    @Test fun checksumFailureNeverClaimsSuccess(){
        assertTrue(graphiteUpdateError("CANDIDATE_CHECKSUM_MISMATCH").contains("не совпала"))
    }
    @Test fun unknownServerOutputCannotLeakCredentials(){
        val secret="private-password-token-example"
        assertFalse(graphiteUpdateError(secret).contains(secret))
        assertTrue(graphiteUpdateError(secret).contains("не подтверждено"))
    }
    @Test fun backupSpaceFailureDoesNotSuggestReinstall(){
        assertTrue(graphiteUpdateError("NOT_ENOUGH_BACKUP_SPACE").contains("не заменён"))
    }
}
