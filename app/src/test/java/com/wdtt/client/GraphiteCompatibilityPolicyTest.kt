package com.wdtt.client
import org.junit.Assert.*
import org.junit.Test
class GraphiteCompatibilityPolicyTest {
    private val files=listOf("Graphite-1.2.23-arm64-v8a.apk","Graphite-1.2.23-arm32-armeabi-v7a.apk","Graphite-1.2.23-universal.apk","Graphite-1.2.23-x86_64.apk")
    @Test fun freshInstallPromptsOnce(){assertTrue(GraphiteCompatibilityPolicy.shouldPromptBattery(false,false))}
    @Test fun acceptedPermissionDoesNotPrompt(){assertFalse(GraphiteCompatibilityPolicy.shouldPromptBattery(true,false))}
    @Test fun declinedPermissionDoesNotPromptAgain(){assertFalse(GraphiteCompatibilityPolicy.shouldPromptBattery(false,true))}
    @Test fun revokedPermissionDoesNotPromptAgain(){assertFalse(GraphiteCompatibilityPolicy.shouldPromptBattery(true,true))}
    @Test fun arm32NeverGetsArm64(){assertEquals(files[1],GraphiteCompatibilityPolicy.apkName(files,listOf("armeabi-v7a","armeabi")))}
    @Test fun arm64UsesNativeSmallApk(){assertEquals(files[0],GraphiteCompatibilityPolicy.apkName(files,listOf("arm64-v8a","armeabi-v7a")))}
    @Test fun x64NeverGetsArm(){assertEquals(files[3],GraphiteCompatibilityPolicy.apkName(files,listOf("x86_64","x86")))}
    @Test fun respectsOsAbiOrder(){assertEquals(files[1],GraphiteCompatibilityPolicy.apkName(files,listOf("armeabi-v7a","arm64-v8a")))}
    @Test fun compatibleUniversalIsFallback(){assertEquals(files[2],GraphiteCompatibilityPolicy.apkName(listOf(files[0],files[2]),listOf("armeabi-v7a")))}
    @Test fun wrongArchitectureIsNotFallback(){assertNull(GraphiteCompatibilityPolicy.apkName(listOf(files[0]),listOf("armeabi-v7a")))}
    @Test fun unsupportedCpuDoesNotGetUniversal(){assertNull(GraphiteCompatibilityPolicy.apkName(files,listOf("x86")))}
    @Test fun absentAbiDoesNotGuess(){assertNull(GraphiteCompatibilityPolicy.apkName(files,emptyList()))}
    @Test fun emptyReleaseDoesNotOfferApk(){assertNull(GraphiteCompatibilityPolicy.apkName(emptyList(),listOf("armeabi-v7a")))}
    @Test fun nonApkCannotBeSelected(){assertNull(GraphiteCompatibilityPolicy.apkName(listOf("Graphite-armeabi-v7a.apk.sha256"),listOf("armeabi-v7a")))}
    @Test fun explicitArm32AliasIsRecognized(){assertEquals("Graphite-ARM32.apk",GraphiteCompatibilityPolicy.apkName(listOf("Graphite-ARM32.apk"),listOf("armeabi-v7a")))}
    @Test fun caseInsensitiveApkNames(){assertEquals("Graphite-ARM64.APK",GraphiteCompatibilityPolicy.apkName(listOf("Graphite-ARM64.APK"),listOf("arm64-v8a")))}
}
