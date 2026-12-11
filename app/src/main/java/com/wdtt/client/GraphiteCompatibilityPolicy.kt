package com.wdtt.client

/** Pure policies: do not infer Android userspace ABI from the CPU model. */
internal object GraphiteCompatibilityPolicy {
    fun shouldPromptBattery(alreadyExempt: Boolean, prompted: Boolean): Boolean = !alreadyExempt && !prompted

    fun apkName(names: List<String>, supportedAbis: List<String>): String? {
        val apks = names.filter { it.endsWith(".apk", ignoreCase = true) }
        for (abi in supportedAbis) {
            val match = apks.firstOrNull { original ->
                val name = original.lowercase(java.util.Locale.ROOT)
                when (abi.lowercase(java.util.Locale.ROOT)) {
                    "arm64-v8a" -> name.contains("arm64-v8a") || name.contains("arm64") || name.contains("aarch64")
                    "armeabi-v7a" -> name.contains("armeabi-v7a") || Regex("(^|[-_.])arm32([-_.]|$)").containsMatchIn(name)
                    "x86_64" -> name.contains("x86_64") || name.contains("amd64")
                    else -> false
                }
            }
            if (match != null) return match
        }
        // Our universal APK contains these three ABIs only. Never guess an incompatible APK.
        if (supportedAbis.any { it in setOf("arm64-v8a", "armeabi-v7a", "x86_64") }) {
            return apks.firstOrNull { it.contains("universal", ignoreCase = true) }
        }
        return null
    }
}
