package com.wdtt.client

import android.content.Context
import com.jcraft.jsch.ChannelSftp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID

internal class GraphiteUpdateNeedsConfirmation:IllegalStateException("Задание ещё не запускалось. Требуется подтверждение перезапуска.")

internal data class GraphiteUpdatePlan(val operation:String,val sha256:String,val oldSha256:String,val revision:String,val arch:String) {
    val stage:String get()="/var/lib/graphite-updates/$operation"
    fun json()=JSONObject().put("operation",operation).put("sha256",sha256).put("old_sha256",oldSha256).put("revision",revision).put("arch",arch)
    companion object {
        fun parse(o:JSONObject):GraphiteUpdatePlan {
            val p=GraphiteUpdatePlan(o.getString("operation"),o.getString("sha256"),o.getString("old_sha256"),o.getString("revision"),o.getString("arch"))
            require(p.operation.matches(Regex("[a-f0-9-]{36}"))&&p.sha256.matches(Regex("[a-f0-9]{64}"))&&p.oldSha256.matches(Regex("[a-f0-9]{64}"))){"Повреждена запись обновления"}
            return p
        }
    }
}
internal fun graphiteUpdateError(code:String):String=when(code) {
    "DIFFERENT_SERVER_FAMILY"->"Обновление VPN-движка остановлено: на VPS другая сборка WDTT. Используйте «Обновить управление сервером» ниже. VPN-движок не заменён; переустановка не нужна."
    "NEWER_SERVER_INSTALLED"->"На VPS более новая серверная версия. Понижение заблокировано."
    "CUSTOM_SERVICE_EXECUTABLE","UNSUPPORTED_INSTALLATION","INCOMPATIBLE_SERVICE_ARGUMENTS"->"Это другая или нестандартная серверная сборка. Автообновление остановлено до замены файлов; нужна проверка совместимости."
    "SERVER_CHANGED_SINCE_CONFIRMATION","SERVER_CHANGED_DURING_UPDATE"->"Сервер изменился после проверки. Обновление остановлено; проверьте его заново."
    "CANDIDATE_CHECKSUM_MISMATCH","INVALID_CHECKSUM"->"Контрольная сумма серверного файла не совпала. Обновление остановлено."
    "UNSUPPORTED_ARCHITECTURE"->"Поддерживаются только серверы Linux x86-64 и ARM64."
    "NOT_ENOUGH_BACKUP_SPACE","NOT_ENOUGH_INSTALL_SPACE","CONFIG_BACKUP_TOO_LARGE"->"Недостаточно места для безопасного обновления или резервная копия слишком велика. Сервер не заменён."
    "SERVER_NOT_RUNNING","INVALID_SERVER_PROCESS"->"Сервер не запущен. Сначала нужно проверить его службу; автоматическая замена заблокирована."
    "ANOTHER_UPDATE_RUNNING"->"На сервере уже выполняется другое обновление. Дождитесь его результата."
    "ROOT_REQUIRED"->"Для обновления нужен сохранённый SSH-доступ root."
    "ACCESS_DATABASE_NOT_FOUND","UNSAFE_CONFIG_DIRECTORY"->"Не удалось безопасно определить базу пользователей. Сервер не заменён."
    "NEW_SERVER_HEALTH_FAILED","ACCESS_DATA_CHANGED","SERVICE_CONFIG_CHANGED"->"Новая версия не прошла проверку. Проверьте результат автоматического отката ниже."
    else->"Обновление не подтверждено. Проверьте результат повторно; не переустанавливайте сервер."
}

internal object GraphiteServerUpdater {
    private fun quote(s:String)="'"+s.replace("'","'\"'\"'")+"'"
    private fun key(server:ManagedServer)=MessageDigest.getInstance("SHA-256").digest("${server.id}|${server.ip}|${server.sshPort}".toByteArray()).joinToString(""){"%02x".format(it)}
    private fun prefs(ctx:Context)=ctx.getSharedPreferences("graphite_server_update_jobs",Context.MODE_PRIVATE)
    fun pending(ctx:Context,server:ManagedServer):GraphiteUpdatePlan?=prefs(ctx).getString(key(server),null)?.let{GraphiteUpdatePlan.parse(JSONObject(it))}
    fun lastResult(ctx:Context,server:ManagedServer):String=prefs(ctx).getString(key(server)+"_result","").orEmpty()
    private fun command(plan:GraphiteUpdatePlan,mode:String)="/usr/bin/python3 ${quote(plan.stage+"/update_server.py")} $mode --sha256 ${plan.sha256} --expected-old ${plan.oldSha256}"
    private fun result(raw:String):JSONObject {
        val o=runCatching{JSONObject(raw)}.getOrElse{error("Сервер не вернул корректный результат проверки. VPN не переустанавливайте.")}
        if(o.optString("phase")=="failed")error(graphiteUpdateError(o.optString("error")))
        return o
    }
    suspend fun prepare(ctx:Context,server:ManagedServer,onProgress:(String)->Unit):GraphiteUpdatePlan=withContext(Dispatchers.IO) {
        require(pending(ctx,server)==null){"Сначала проверьте результат предыдущего обновления"}
        val s=GraphiteAdminBridge.session(ctx,server)
        val stage="/var/lib/graphite-updates/"+UUID.randomUUID().toString()
        var keep=false
        try {
            require(GraphiteAdminBridge.exec(s,"id -u")=="0"){"Для обновления нужен SSH-доступ root"}
            GraphiteAdminBridge.exec(s,"test -x /usr/bin/python3 && command -v systemd-run >/dev/null && command -v systemctl >/dev/null")
            val arch=GraphiteAdminBridge.exec(s,"uname -m")
            val asset=when(arch){"x86_64"->"server";"aarch64","arm64"->"server-arm64";else->error(graphiteUpdateError("UNSUPPORTED_ARCHITECTURE"))}
            val meta=ctx.assets.open("server-update.json").bufferedReader().use{JSONObject(it.readText())}
            val sha=meta.getJSONObject("sha256").getString(asset)
            require(sha.matches(Regex("[a-f0-9]{64}"))){"Некорректная контрольная сумма в APK"}
            val digest=MessageDigest.getInstance("SHA-256")
            ctx.assets.open(asset).use{input->val b=ByteArray(65536);while(true){val n=input.read(b);if(n<0)break;digest.update(b,0,n)}}
            require(digest.digest().joinToString(""){"%02x".format(it)}==sha){"Серверный файл в APK повреждён"}
            GraphiteAdminBridge.exec(s,"umask 077; mkdir -p /var/lib/graphite-updates; chmod 700 /var/lib/graphite-updates; mkdir -m 700 ${quote(stage)}")
            onProgress("Загрузка и проверка серверной версии ${meta.getString("revision")}… VPN пока не изменяется.")
            val c=s.openChannel("sftp") as ChannelSftp
            try {c.connect(15000);for((src,dst) in listOf(asset to "server","update_server.py" to "update_server.py")){ctx.assets.open(src).use{c.put(it,"$stage/$dst")};c.chmod(if(dst=="server")448 else 384,"$stage/$dst")}}finally{c.disconnect()}
            val raw=GraphiteAdminBridge.exec(s,"/usr/bin/python3 ${quote(stage+"/update_server.py")} probe --sha256 $sha; exit 0",60000)
            val o=result(raw)
            require(o.getString("sha256")==sha&&o.getString("revision")==meta.getString("revision")){"Серверная версия не совпала с APK"}
            if(o.optBoolean("up_to_date"))error("На сервере уже установлен этот файл ${meta.getString("revision")}. Обновление не требуется.")
            keep=true
            GraphiteUpdatePlan.parse(o.put("operation",stage.substringAfterLast('/')))
        } finally {
            if(!keep)runCatching{GraphiteAdminBridge.exec(s,"rm -rf -- ${quote(stage)}",10000)}
            s.disconnect()
        }
    }
    suspend fun discard(ctx:Context,server:ManagedServer,plan:GraphiteUpdatePlan)=withContext(Dispatchers.IO) {
        if(pending(ctx,server)?.operation==plan.operation)return@withContext
        val s=GraphiteAdminBridge.session(ctx,server)
        try{GraphiteAdminBridge.exec(s,"rm -rf -- ${quote(plan.stage)}",10000)}finally{s.disconnect()}
    }
    suspend fun applyOrResume(ctx:Context,server:ManagedServer,plan:GraphiteUpdatePlan,confirmed:Boolean,onProgress:(String)->Unit):String=withContext(Dispatchers.IO) {
        // Persist before the start command: an ambiguous SSH failure must not start a second upgrade.
        require(pending(ctx,server)?.operation.let{it==null||it==plan.operation}){"Уже сохранено другое обновление"}
        require(prefs(ctx).edit().putString(key(server),plan.json().toString()).commit()){"Не удалось сохранить задание обновления"}
        val s=GraphiteAdminBridge.session(ctx,server)
        try {
            val unit="graphite-update-${plan.operation}"
            val loaded=GraphiteAdminBridge.exec(s,"systemctl show ${quote(unit+".service")} -p LoadState --value 2>/dev/null || true")
            if(loaded.isBlank()||loaded=="not-found") {
                val state=result(GraphiteAdminBridge.exec(s,command(plan,"status")))
                if(state.optString("phase")=="prepared") {
                    // A result-check button must never start/restart the VPN service.
                    if(!confirmed)throw GraphiteUpdateNeedsConfirmation()
                    val recovery=command(plan,"recover")
                    val launch="systemd-run --unit=$unit --no-block --property=Type=oneshot --property=RemainAfterExit=yes --property=RuntimeMaxSec=300 --property=TimeoutStartSec=300 --property=TimeoutStopSec=100 --property=UMask=0077 ${quote("--property=ExecStopPost=$recovery")} ${command(plan,"apply")}"
                    GraphiteAdminBridge.exec(s,launch,30000)
                }
            }
            val until=System.currentTimeMillis()+240000
            while(System.currentTimeMillis()<until){
                val o=runCatching{JSONObject(GraphiteAdminBridge.exec(s,command(plan,"status")))}.getOrElse{error("Связь прервалась. Задание сохранено: нажмите «Проверить обновление». Повторная установка не нужна.")}
                val phase=o.optString("phase")
                onProgress(when(phase){"prepared"->"Ожидание запуска обновления…";"stopping"->"Остановка VPN и резервная копия…";"installing"->"Установка серверного файла…";"checking"->"Проверка запуска, пользователей и ключей…";"rolling_back"->"Возврат предыдущей серверной версии…";else->"Проверка результата…"})
                if(phase in setOf("success","up_to_date","rolled_back","failed","rollback_failed")) {
                    val backup=o.optString("backup").takeIf{it=="/root/graphite-server-backups/${plan.operation}"}.orEmpty()
                    val text=when(phase){"success"->"Сервер обновлён до ${plan.revision}. Запуск и сохранность доступов проверены. Теперь включите VPN и проверьте восстановление потоков.";"up_to_date"->"На сервере уже установлена ${plan.revision}.";"rolled_back"->"Обновление не прошло проверку. Предыдущая версия восстановлена и запущена.";"rollback_failed"->"ВНИМАНИЕ: автоматический откат не подтвердил запуск VPN. Нужна проверка службы на VPS; не переустанавливайте сервер.";else->graphiteUpdateError(o.optString("error"))}+(if(backup.isNotBlank())"\nРезервная копия на VPS: $backup" else "")
                    require(prefs(ctx).edit().remove(key(server)).putString(key(server)+"_result",text).commit()){"Результат не сохранён. Проверьте обновление повторно."}
                    runCatching{GraphiteAdminBridge.exec(s,"rm -f -- ${quote(plan.stage+"/server")}",10000)}
                    return@withContext text
                }
                delay(1500)
            }
            error("Проверка заняла больше времени. Задание сохранено: нажмите «Проверить обновление». Не запускайте переустановку.")
        }finally{s.disconnect()}
    }
}
