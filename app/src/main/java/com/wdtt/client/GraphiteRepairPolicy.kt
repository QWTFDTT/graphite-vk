package com.wdtt.client

internal object GraphiteRepairPolicy {
    fun headerScale(fontScale:Float):Float=fontScale.coerceIn(1f,3f)
    fun visibleCurrentStatus(status:String,error:String):String=if(error.isBlank())status else ""
    fun transferFailure(exit:Int,out:String,err:String):String? {
        val lines=out.lineSequence().map{it.trim()}.toSet()
        return when {
            exit==0&&"GRAPHITE_UPLOAD_OK" in lines->null
            err.contains("No space left",true)->"На VPS закончилось место. Файл не установлен; освободите место на выбранном сервере."
            err.contains("Read-only file system",true)->"Файловая система VPS доступна только для чтения. Файл не установлен."
            err.contains("Permission denied",true)->"VPS запретил запись во временный каталог. Файл не установлен."
            "GRAPHITE_UPLOAD_NO_SHA256" in lines->"На VPS отсутствует sha256sum. Проверка не выполнена; файл не установлен."
            "GRAPHITE_UPLOAD_BAD_HASH" in lines->"SHA-256 переданного файла не совпала. Файл не установлен; повторите передачу через стабильную сеть."
            "GRAPHITE_UPLOAD_WRITE_FAILED" in lines->"VPS не смог записать файл. Проверьте место и права; VPN не заменён."
            exit<0->"SSH-канал закрылся без результата. Установка файла не подтверждена."
            else->"VPS не подтвердил завершение передачи (код $exit). Это не подтверждённая ошибка SHA-256; файл не установлен."
        }
    }
    fun adminError(message:String,host:String):String = when {
        message.contains("SocketTimeoutException",true)||message.contains("failed to connect",true)||message.contains("connect timed out",true)->"Нет связи с админкой $host:56002 из текущей сети. Подключение истекло по тайм-ауту. Сравните с Wi-Fi или запустите диагностику по SSH ниже."
        else->message
    }
    fun sshError(message:String,hasSavedPin:Boolean):String=when {
        hasSavedPin&&(message.contains("HostKey",true)||message.contains("host key has been changed",true))->"SSH-ключ изменился. Подключение остановлено."
        message.contains("timeout",true)||message.contains("timed out",true)->"SSH-сервер не ответил вовремя. Это сетевая ошибка; неверный пароль не подтверждён."
        message.contains("Auth fail",true)||message.contains("authentication fail",true)->"SSH отклонил авторизацию. Проверьте сохранённый логин и способ входа."
        message.contains("algorithm negotiation",true)->"Не согласованы алгоритмы SSH. Нужна проверка совместимости клиента и сервера."
        else->"Не удалось установить SSH-соединение. Проверьте доступность выбранного сервера и сохранённые настройки."
    }
}
