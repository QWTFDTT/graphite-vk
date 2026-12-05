package com.wdtt.client

import java.net.URI

/** Pure policies: no Android lifecycle or networking, so regression tests run on JVM. */
internal fun isTrustedVkAuthUrl(raw:String):Boolean=runCatching {
    val uri=URI(raw)
    val host=uri.host?.lowercase()?:return@runCatching false
    uri.scheme=="https" && uri.rawUserInfo==null && uri.port in listOf(-1,443) &&
        listOf("vk.com","vk.ru").any{host==it||host.endsWith(".$it")}
}.getOrDefault(false)

internal fun retainedGraphiteCalls(saved:String,ended:Set<String>,limit:Int):List<String> =
    saved.split(',').asSequence().map{it.trim()}.filter{it.isNotBlank()&&it !in ended}
        .distinct().take(limit.coerceIn(1,10)).toList()


internal fun graphiteTabs(admin:Boolean):List<String> =
    listOf("VPN","Маршруты","Настройки") + if(admin)listOf("Админка") else emptyList()
