package com.wdtt.client
import org.junit.Assert.*
import org.junit.Test
class GraphiteReleasePolicyTest {
 private val apk="https://github.com/QWTFDTT/graphite-vk/releases/download/v1.1.1/Graphite-1.1.1-universal.apk"
 private fun r(tag:String="v1.1.1",url:String?=apk,preview:Boolean=false,source:RemoteVersionSource=RemoteVersionSource.Release)=AppReleaseInfo(tag,"https://github.com/QWTFDTT/graphite-vk/releases/tag/$tag",source,url,isPrerelease=preview)
 @Test fun bareNewerTagNeverHidesRelease(){val s=r("v1.0.0");assertEquals(s,chooseInstallableGraphiteRelease(listOf(s,r("v9.0.0",null,source=RemoteVersionSource.Tag)),false))}
 @Test fun bareTagAloneIsNotUpdate(){assertNull(chooseInstallableGraphiteRelease(listOf(r(url=null,source=RemoteVersionSource.Tag)),true))}
 @Test fun missingApkSkipped(){assertEquals("v1.0.0",chooseInstallableGraphiteRelease(listOf(r("v2.0.0",null),r("v1.0.0")),true)?.versionTag)}
 @Test fun numericVersionOrdering(){assertEquals("v1.10.0",chooseInstallableGraphiteRelease(listOf(r("v1.9.0"),r("v1.10.0")),false)?.versionTag)}
 @Test fun stableExcludesPreview(){assertEquals("v1.0.0",chooseInstallableGraphiteRelease(listOf(r("v1.1.0",preview=true),r("v1.0.0")),false)?.versionTag)}
 @Test fun manualIncludesPreview(){assertEquals("v1.1.0",chooseInstallableGraphiteRelease(listOf(r("v1.1.0",preview=true),r("v1.0.0")),true)?.versionTag)}
 @Test fun rcExcludedFromStable(){assertNull(chooseInstallableGraphiteRelease(listOf(r("v1.1.1-rc.1")),false))}
 @Test fun manualRcAllowed(){assertNotNull(chooseInstallableGraphiteRelease(listOf(r("v1.1.1-rc.1",preview=true)),true))}
 @Test fun noReleasesAvailable(){assertNull(chooseInstallableGraphiteRelease(emptyList(),true))}
 @Test fun trustedUrl(){assertTrue(isTrustedGraphiteApkUrl(apk))}
 @Test fun rejectsHttp(){assertFalse(isTrustedGraphiteApkUrl(apk.replace("https:","http:")))}
 @Test fun rejectsOtherRepo(){assertFalse(isTrustedGraphiteApkUrl(apk.replace("graphite-vk/","other/")))}
 @Test fun rejectsLookalike(){assertFalse(isTrustedGraphiteApkUrl(apk.replace("github.com/","github.com.evil.example/")))}
 @Test fun rejectsUserInfo(){assertFalse(isTrustedGraphiteApkUrl(apk.replace("https://","https://user@")))}
 @Test fun rejectsNonApk(){assertFalse(isTrustedGraphiteApkUrl(apk.replace(".apk",".zip")))}
 @Test fun rejectsEmpty(){assertFalse(isTrustedGraphiteApkUrl(""));assertFalse(isTrustedGraphiteApkUrl(null))}
 @Test fun rejectsTraversal(){assertFalse(isTrustedGraphiteApkUrl(apk.replace("v1.1.1/","../v1.1.1/")))}
 @Test fun rejectsWrongPort(){assertFalse(isTrustedGraphiteApkUrl(apk.replace("github.com/","github.com:8443/")))}
 @Test fun hotfixIsNewerThanBothBrokenReleases(){
  assertTrue(isNewerVersion("1.2.8",BuildConfig.VERSION_NAME))
  assertTrue(isNewerVersion("1.2.9",BuildConfig.VERSION_NAME))
  assertTrue("APK code must exceed both published build-13 releases",BuildConfig.VERSION_CODE>13)
 }
 @Test fun sameVersion(){assertFalse(isNewerVersion("1.1.1","v1.1.1"))}
 @Test fun updatesBothOldVersions(){assertTrue(isNewerVersion("1.0.0","v1.1.1"));assertTrue(isNewerVersion("1.1.0","v1.1.1"))}
 @Test fun acceptsRenamedOwnerCaseInsensitive(){assertTrue(isTrustedGraphiteApkUrl(apk.replace("QWTFDTT","qwtfdtt")))}
 @Test fun rejectsDifferentOwner(){assertFalse(isTrustedGraphiteApkUrl(apk.replace("QWTFDTT","unrelated-owner")))}
 @Test fun rejectsOwnerSuffix(){assertFalse(isTrustedGraphiteApkUrl(apk.replace("QWTFDTT","QWTFDTT-evil")))}
}
