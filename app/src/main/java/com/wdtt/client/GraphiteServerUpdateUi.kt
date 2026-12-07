package com.wdtt.client

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
internal fun GraphiteServerUpdateCard(server:ManagedServer,disabled:Boolean,onBusyChange:(Boolean)->Unit) {
    val ctx=LocalContext.current;val scope=rememberCoroutineScope()
    val binaryRevision=remember{runCatching{ctx.assets.open("server-update.json").bufferedReader().use{JSONObject(it.readText()).getString("revision")}}.getOrDefault("не определена")}
    val running by TunnelManager.running.collectAsStateWithLifecycle()
    val connecting by TunnelManager.isConnecting.collectAsStateWithLifecycle()
    var busy by remember(server.id){mutableStateOf(false)}
    var pending by remember(server.id){mutableStateOf(runCatching{GraphiteServerUpdater.pending(ctx,server)}.getOrNull())}
    var plan by remember(server.id){mutableStateOf<GraphiteUpdatePlan?>(null)}
    var status by remember(server.id){mutableStateOf("")}
    var showHistory by remember(server.id){mutableStateOf(false)}
    var error by remember(server.id){mutableStateOf("")}
    var confirmation by remember(server.id){mutableStateOf(false)}
    LaunchedEffect(busy){onBusyChange(busy)}
    DisposableEffect(server.id){onDispose{onBusyChange(false)}}
    fun runUpdate(p:GraphiteUpdatePlan,confirmed:Boolean=false){
        busy=true;error="";status="Проверка текущего задания…";showHistory=false;confirmation=false;plan=null
        scope.launch{try{
            status=GraphiteServerUpdater.applyOrResume(ctx,server,p,confirmed){text->status=text}
        }catch(e:GraphiteUpdateNeedsConfirmation){plan=p;confirmation=true;error="Сервер ещё не изменён. Подтвердите запуск задания."}catch(e:CancellationException){throw e}catch(e:Exception){error=e.message?:"Не удалось проверить обновление"}finally{busy=false;pending=runCatching{GraphiteServerUpdater.pending(ctx,server)}.getOrNull()}}
    }
    Surface(tonalElevation=1.dp,shape=MaterialTheme.shapes.large){Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
        Text("Обновление сервера",style=MaterialTheme.typography.titleMedium)
        Text("VPN-движок в APK: $binaryRevision. Версия приложения: ${BuildConfig.VERSION_NAME}. Обновляется VPN на выбранном VPS, а не только админка.",style=MaterialTheme.typography.bodySmall)
        Text("Проверка совместимости → резервная копия → замена только серверного файла → проверка запуска и пользователей. При ошибке — автоматический откат.",style=MaterialTheme.typography.bodySmall)
        if((running||connecting)&&pending==null)Text("Сначала выключите VPN на этом телефоне: SSH не должен зависеть от обновляемого туннеля.",color=MaterialTheme.colorScheme.error)
        val currentStatus=GraphiteRepairPolicy.visibleCurrentStatus(status,error)
        if(currentStatus.isNotBlank())Text(currentStatus,style=MaterialTheme.typography.bodySmall)
        if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
        Button(enabled=!busy&&!disabled&&(pending!=null||(!running&&!connecting)),modifier=Modifier.fillMaxWidth(),onClick={
            val saved=pending
            if(saved!=null)runUpdate(saved) else {
                busy=true;error="";status="Проверка выбранного сервера…";showHistory=false
                scope.launch{try{plan=GraphiteServerUpdater.prepare(ctx,server){status=it};confirmation=true;status="Совместимость проверена. Подтвердите перезапуск."}
                catch(e:CancellationException){throw e}catch(e:Exception){error=e.message?:"Проверка не завершена"}finally{busy=false}}
            }
        }){Text(if(pending!=null)"Проверить обновление" else "Обновить сервер")}
        OutlinedButton(enabled=!busy&&!disabled&&pending==null,modifier=Modifier.fillMaxWidth(),onClick={
            busy=true;error="";status="Проверка управления…";showHistory=false
            scope.launch{try{GraphiteAdminBridge.updateManagement(ctx,server){status=it};status="Управление сервером обновлено. VPN-движок, пользователи и ключи не заменялись."}
            catch(e:CancellationException){throw e}catch(e:Exception){error=e.message?:"Не удалось обновить управление"}finally{busy=false}}
        }){Text("Обновить управление сервером")}
        Text("Для WDTT с локальной админкой обновляется управление без остановки VPN. Кнопка выше меняет движок только у совместимой сборки.",style=MaterialTheme.typography.bodySmall)
        OutlinedButton(enabled=!busy&&!disabled&&!running&&!connecting,modifier=Modifier.fillMaxWidth(),onClick={
            busy=true;error="";status="Диагностика выбранного VPS по SSH…";showHistory=false
            scope.launch{try{status=GraphiteAdminBridge.diagnostics(ctx,server)}catch(e:CancellationException){throw e}catch(e:Exception){error=e.message?:"Диагностика не завершена"}finally{busy=false}}
        }){Text("Диагностика сервера по SSH")}
        if(!busy&&error.isBlank()){
            TextButton(onClick={showHistory=!showHistory}){Text(if(showHistory)"Скрыть историю" else "Последняя завершённая операция")}
            if(showHistory)Text("Предыдущая операция — не проверка текущей доступности:\n"+GraphiteServerUpdater.lastResult(ctx,server).ifBlank{"Завершённых операций нет"},style=MaterialTheme.typography.bodySmall)
        }
        Text("SSH-данные остаются на телефоне. Пароли, подписки, ключи и вход VK не нужно вводить заново.",style=MaterialTheme.typography.bodySmall)
    }}
    val ready=plan
    if(confirmation&&ready!=null)AlertDialog(onDismissRequest={},title={Text("Обновить сервер ${server.ip}?")},text={Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
        Text("Версия ${ready.revision} · ${ready.arch}")
        Text("VPN всех пользователей этого VPS ненадолго отключится. Пользователи, пароли, подписки, ключи и настройки сохраняются. Установщик заново не запускается.")
        Text("Резервная копия останется только на VPS: /root/graphite-server-backups/${ready.operation}",style=MaterialTheme.typography.bodySmall)
        Text("Если связь с телефоном оборвётся, сервер закончит обновление самостоятельно. После возвращения нажмите «Проверить обновление».",style=MaterialTheme.typography.bodySmall)
    }},confirmButton={TextButton(enabled=!running&&!connecting,onClick={runUpdate(ready,true)}){Text("Обновить и перезапустить")}},dismissButton={TextButton(onClick={confirmation=false;plan=null;status="Обновление отменено. Сервер не изменён.";scope.launch{runCatching{GraphiteServerUpdater.discard(ctx,server,ready)}}}){Text("Отмена")}})
}
