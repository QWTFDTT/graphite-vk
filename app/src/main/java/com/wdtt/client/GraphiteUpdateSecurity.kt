package com.wdtt.client

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.security.MessageDigest

/** Check identity before handing an APK to the system package installer.
 * The OS installer performs its own signature/upgrade validation as well.
 */
object GraphiteUpdateSecurity {
    fun requireTrustedApk(context:Context,file:File) {
        val pm=context.packageManager
        val flags=PackageManager.GET_SIGNING_CERTIFICATES
        val candidate=requireNotNull(pm.getPackageArchiveInfo(file.absolutePath,flags)){"Некорректный APK"}
        val installed=pm.getPackageInfo(context.packageName,flags)
        require(candidate.packageName==context.packageName){"Другой пакет обновления"}
        require(candidate.longVersionCode>installed.longVersionCode){"Версия не новее установленной"}
        fun signatures(info:android.content.pm.PackageInfo):Set<String> = info.signingInfo?.apkContentsSigners?.map {
            MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).joinToString(""){b->"%02x".format(b)}
        }?.toSet().orEmpty()
        val current=signatures(installed);val next=signatures(candidate)
        require(current.isNotEmpty()&&current==next){"Подпись обновления не совпадает"}
    }
}
