package com.wdtt.client

import java.security.MessageDigest

internal object GraphiteTeamsPolicy {
    fun profileKey(peer:String,password:String):String=MessageDigest.getInstance("SHA-256").digest((peer+"\u0000"+password).toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it)}
    fun validExpiry(expiry:Long,now:Long):Boolean=expiry-now in 16000L..86400000L
    fun failure(code:String,stage:String):String {
        val safeStage=stage.takeIf{it.matches(Regex("[a-z]{1,16}"))}?:"request"
        return when(code){
            "RETRY_REQUIRED"->"VK Teams: результат прошлого создания неизвестен. Подождите минуту и нажмите подключение вручную. Автоповтор отключён, чтобы не создавать лишние звонки."
            "LIMIT","HTTP_429","API_2","API_8","API_11"->"VK Teams временно ограничил гостевой сервис ($safeStage). Сохранённый доступ не удалён. Подождите и повторите вручную либо выберите «VK звонки» в настройках."
            "TIMEOUT","NETWORK","HTTP_408"->"VK Teams не ответил на этапе $safeStage. Это запрос к гостевому сервису VK, не к IP вашего VPS. Попробуйте другую сеть или «VK звонки» в настройках."
            "STORAGE","KEY"->"Не удалось открыть защищённый гостевой доступ VK Teams. Сохранённые данные не сброшены."
            else->"VK Teams не выдал гостевой доступ ($safeStage, ${code.takeIf{it.matches(Regex("[A-Z0-9_]{1,32}"))}?:"UNAVAILABLE"}). Попробуйте «VK звонки» в настройках."
        }
    }
}
