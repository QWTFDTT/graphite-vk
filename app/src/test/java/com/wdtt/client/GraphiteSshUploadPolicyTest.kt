package com.wdtt.client
import org.junit.Assert.*
import org.junit.Test
class GraphiteSshUploadPolicyTest {
 private val id="12345678-1234-1234-1234-123456789abc";private val sha="a".repeat(64)
 @Test fun receiverNeedsNoSftp(){val s=GraphiteSshUploadPolicy.command("/tmp/graphite-$id/server",sha,448,id);assertFalse(s.contains("sftp"));assertTrue(s.contains("cat >"));assertTrue(s.contains("sha256sum -c"));assertTrue(s.contains("chmod 700"))}
 @Test fun verifiesBeforeRename(){val s=GraphiteSshUploadPolicy.command("/var/lib/graphite-updates/$id/server",sha,448,id);assertTrue(s.indexOf("sha256sum")<s.indexOf("mv -f"))}
 @Test fun secretFilesUsePrivateMode(){val s=GraphiteSshUploadPolicy.command("/tmp/graphite-$id/admin.token",sha,384,id);assertTrue(s.contains("umask 077"));assertTrue(s.contains("chmod 600"))}
 @Test(expected=IllegalArgumentException::class) fun cannotWriteLiveServer(){GraphiteSshUploadPolicy.command("/usr/local/bin/wdtt-server",sha,448,id)}
 @Test(expected=IllegalArgumentException::class) fun cannotInjectShell(){GraphiteSshUploadPolicy.command("/tmp/graphite-$id/a';id",sha,448,id)}
 @Test(expected=IllegalArgumentException::class) fun cannotTraverseDirectory(){GraphiteSshUploadPolicy.command("/tmp/graphite-$id/..",sha,448,id)}
 @Test(expected=IllegalArgumentException::class) fun rejectsInvalidHash(){GraphiteSshUploadPolicy.command("/tmp/graphite-$id/server","bad",448,id)}
}
