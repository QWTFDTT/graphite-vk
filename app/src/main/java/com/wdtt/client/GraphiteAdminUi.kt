package com.wdtt.client

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.compose.animation.AnimatedContent
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID

@Composable
fun GraphiteRoleDialog(onSelect:(String)->Unit) {
    AlertDialog(onDismissRequest={},icon={Icon(Icons.Outlined.Shield,null)},title={Text("Добро пожаловать")},text={Column(verticalArrangement=Arrangement.spacedBy(12.dp)){
        Text("Один Graphite. Два режима.")
        Text("Пользователь — подключение по подписке. Администратор — свой VPS и управление доступом.")
    }},confirmButton={Button(onClick={onSelect("user")}){Text("Я пользователь")}},dismissButton={TextButton(onClick={onSelect("admin")}){Text("Я администратор")}})
}

@Composable
fun GraphiteSubscriptionDialog(onDismiss:()->Unit) {
    val ctx=LocalContext.current;val cfg=remember{GraphiteConfig.get(ctx)};val scope=rememberCoroutineScope()
    var link by remember{mutableStateOf(cfg.subscription.value)};var busy by remember{mutableStateOf(false)};var error by remember{mutableStateOf("")}
    AlertDialog(onDismissRequest={if(!busy)onDismiss()},icon={Icon(Icons.Outlined.Link,null)},title={Text("Ваша подписка")},text={Column(verticalArrangement=Arrangement.spacedBy(12.dp)){
        Text("Вставьте HTTPS-ссылку или офлайн-доступ qwdtt от администратора. Офлайн-доступ импортируется без обращения к IP VPS. SSH-доступ и пароль сервера не нужны.")
        OutlinedTextField(link,{link=it},label={Text("Ссылка подписки")},modifier=Modifier.fillMaxWidth(),maxLines=4,enabled=!busy)
        Text("VK и звонками управляет сервер администратора. Вход VK на вашем устройстве не нужен.",style=MaterialTheme.typography.bodySmall)
        if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
    }},confirmButton={Button(enabled=!busy&&link.isNotBlank(),onClick={busy=true;scope.launch{val r=GraphiteSubscriptions.import(ctx,link);busy=false;r.onSuccess{onDismiss()}.onFailure{error=it.message?:"Не удалось импортировать"}}}){Text(if(busy)"Импорт…" else "Подключить")}},dismissButton={TextButton(enabled=!busy,onClick=onDismiss){Text("Позже")}})
}

@Composable
fun GraphiteAdminPage() {
    val ctx=LocalContext.current;val scope=rememberCoroutineScope();val store=remember{ServersStore(ctx)}
    val servers by store.servers.collectAsStateWithLifecycle(emptyList())
    val cfg=remember{GraphiteConfig.get(ctx)}
    val activeId by cfg.activeServerId.collectAsStateWithLifecycle()
    var selected by remember{mutableStateOf<ManagedServer?>(null)}
    var serverUpdating by remember{mutableStateOf(false)}
    var backupBusy by remember{mutableStateOf(false)}
    var wizard by remember{mutableStateOf(false)};var inspected by remember{mutableStateOf<GraphiteServerState?>(null)}
    var busy by remember{mutableStateOf(false)};var status by remember{mutableStateOf("")};var error by remember{mutableStateOf("")}
    var vkSaved by remember{mutableStateOf(false)}
    var query by remember{mutableStateOf("")}
    var vkBusy by remember{mutableStateOf(false)}
    var confirmCleanup by remember{mutableStateOf(false)}
    var vkStatus by remember{mutableStateOf("")}
    var entries by remember{mutableStateOf<List<AdminApiClient.AdminPassword>>(emptyList())}
    var editing by remember{mutableStateOf<AdminApiClient.AdminPassword?>(null)};var create by remember{mutableStateOf(false)}
    var pendingDelete by remember{mutableStateOf<Pair<ManagedServer,AdminApiClient.AdminPassword>?>(null)}
    val vpnRunning by TunnelManager.running.collectAsStateWithLifecycle()
    val vpnConnecting by TunnelManager.isConnecting.collectAsStateWithLifecycle()
    val localSettings=remember{SettingsStore(ctx)}
    val activePassword by localSettings.connectionPassword.collectAsStateWithLifecycle("")
    var refreshSerial by remember{mutableIntStateOf(0)}
    fun refresh(server:ManagedServer) {
        val ticket=++refreshSerial
        busy=true;error=""
        scope.launch{
            try {
                AdminApiClient.configureServer(server.ip,server.adminCertPin)
                val result=AdminApiClient.listPasswords(server.ip,56002,server.adminApiToken)
                if(ticket==refreshSerial&&selected?.id==server.id)when(result){
                    is AdminApiClient.Result.Success->entries=result.value
                    is AdminApiClient.Result.Failure->error=GraphiteRepairPolicy.adminError(result.message,server.ip)
                }
            } finally {if(ticket==refreshSerial)busy=false}
        }
    }
    LaunchedEffect(store){store.migrateLegacyServerIfNeeded()}
    LaunchedEffect(servers,activeId){
        selected=servers.firstOrNull{it.id==activeId}?:servers.firstOrNull()
        if(selected!=null&&activeId!=selected!!.id)cfg.selectServer(selected!!.id)
    }
    LaunchedEffect(selected?.id,selected?.adminApiToken){
        vkSaved=false;vkStatus="";entries=emptyList();error=""
        selected?.takeIf{it.adminApiToken.isNotBlank()&&it.adminCertPin.isNotBlank()}?.let{
            refresh(it)
            try{val state=GraphiteServerVkAdmin.sessionStatus(it);vkSaved=state.configured;vkStatus=when{state.needsReauth->"VK запросил подтверждение. Обновите вход ниже.";state.retryAfter>0->"Пауза VK: повторите через ${state.retryAfter} с";state.configured->"Вход сохранён на сервере. Повторный вход нужен только по запросу VK.";else->"Вход ещё не сохранён"}}
            catch(e:CancellationException){throw e}
            catch(e:Exception){vkStatus=e.message?:"Не удалось проверить VK на сервере"}
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=24.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
        Text("Админка",style=MaterialTheme.typography.headlineLarge)
        Text("Сервер, авторизация и доступ пользователей — в одном месте.",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
        Surface(shape=RoundedCornerShape(24.dp),color=MaterialTheme.colorScheme.surface) {Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
            Text(selected?.name?.ifBlank{selected?.ip.orEmpty()}?:"Подключите VPS",style=MaterialTheme.typography.titleLarge)
            Text(if(selected?.adminApiToken?.isNotBlank()==true)"Защищённое управление · HTTPS" else "IP, SSH-логин, порт и пароль — один раз",style=MaterialTheme.typography.bodyMedium)
            if(servers.size>1)servers.forEach{s->
                TextButton(enabled=!busy&&!serverUpdating&&!backupBusy,onClick={cfg.selectServer(s.id)}){Text((if(s.id==selected?.id)"✓ " else "")+s.name.ifBlank{s.ip})}
            }
            OutlinedButton(onClick={wizard=true},enabled=!busy&&!serverUpdating&&!backupBusy,modifier=Modifier.fillMaxWidth()){Icon(Icons.Outlined.Dns,null);Spacer(Modifier.width(8.dp));Text(if(selected==null)"Подключить сервер" else "Проверить / другой сервер")}
        }}
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
        if(status.isNotBlank())Text(status)
        if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
        selected?.let{GraphiteServerUpdateCard(it,disabled=busy||vkBusy||backupBusy,onBusyChange={serverUpdating=it})}
        val server=selected
        if(server!=null&&server.adminApiToken.isNotBlank()&&server.adminCertPin.isNotBlank()) {
            Surface(shape=RoundedCornerShape(20.dp),color=MaterialTheme.colorScheme.surface){
                Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                    Text("VK на сервере",style=MaterialTheme.typography.titleMedium)
                    Text(if(vkSaved)"Сессия сохранена на VPS. Пользователям вход VK не нужен." else "Один вход администратора — подключения для пользователей.")
                    Text("Официальный вход открывается здесь. Сессия передаётся только вашему серверу и хранится там, а не в подписках пользователей.",style=MaterialTheme.typography.bodySmall)
                    if(vkStatus.isNotBlank())Text(vkStatus,style=MaterialTheme.typography.bodyMedium)
                    Button(enabled=!vkBusy&&!busy,onClick={
                        vkBusy=true;vkStatus=""
                        scope.launch{try{
                            GraphiteServerVkAdmin.saveSession(ctx,server)
                            vkSaved=true;vkStatus="Авторизация сохранена на сервере"
                        }catch(e:CancellationException){throw e}
                        catch(e:Exception){vkStatus=e.message?:"Не удалось сохранить вход VK"}
                        finally{vkBusy=false}}
                    },modifier=Modifier.fillMaxWidth()){
                        Text(if(vkBusy)"Подтверждение…" else if(vkSaved)"Обновить вход VK на VPS" else "Войти VK и сохранить на VPS")
                    }
                    OutlinedButton(enabled=!vkBusy&&!busy&&vkSaved,onClick={confirmCleanup=true},modifier=Modifier.fillMaxWidth()){
                        Text("Завершить неиспользуемые звонки")
                    }
                }
            }
            GraphiteUserBackupCard(server,disabled=busy||vkBusy||serverUpdating,onBusyChange={backupBusy=it},onRestored={refresh(server)})
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Button(enabled=!busy&&!backupBusy,onClick={create=true},modifier=Modifier.weight(1f)){Icon(Icons.Outlined.PersonAdd,null);Spacer(Modifier.width(8.dp));Text("Пользователь")}
                OutlinedButton(enabled=!busy,onClick={refresh(server)}){Icon(Icons.Outlined.Refresh,"Обновить список")}
            }
            if(entries.isNotEmpty())OutlinedTextField(query,{query=it},label={Text("Найти пользователя")},singleLine=true,modifier=Modifier.fillMaxWidth(),leadingIcon={Icon(Icons.Outlined.Search,null)})
            if(entries.isEmpty()&&!busy)Text("Пока нет пользователей. Создайте доступ и отправьте человеку личную ссылку.")
            entries.filter{query.isBlank()||it.label.contains(query,ignoreCase=true)}.forEach {entry->key(entry.password){Surface(shape=RoundedCornerShape(20.dp),color=MaterialTheme.colorScheme.surface){Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Row(verticalAlignment=Alignment.CenterVertically){Text(entry.label.ifBlank{"Пользователь"},Modifier.weight(1f),style=MaterialTheme.typography.titleMedium);IconButton(onClick={editing=entry}){Icon(Icons.Outlined.Edit,"Лимиты пользователя")}}
                Text("${entry.callLimit} каналов × ${entry.workersPerCall} потоков · до ${entry.maxDevices} устройств",style=MaterialTheme.typography.bodyMedium)
                Text("«Офлайн» — личный ключ без загрузки с VPS. Не публикуйте ссылку; пауза, срок и удаление действуют на сервере.",style=MaterialTheme.typography.bodySmall)
                Text(if(entry.isDeactivated)"Доступ приостановлен" else "Активен · онлайн ${entry.activeDevices}",color=if(entry.isDeactivated)MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    GraphiteCopyButton(GraphiteAdminApi.subscriptionLink(server,entry.subscriptionToken),entry.subscriptionToken.isNotBlank(),Modifier.weight(1f))
                    GraphiteCopyButton(GraphiteOfflineProfile.create(server.ip,entry.password,entry.label,entry.workersPerCall,entry.callLimit,GraphiteAdminApi.subscriptionLink(server,entry.subscriptionToken)),!busy&&!entry.isDeactivated,Modifier.weight(1f),"Офлайн")
                }
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    TextButton(enabled=!busy,onClick={busy=true;error="";scope.launch{val result=if(entry.isDeactivated)AdminApiClient.activatePassword(server.ip,56002,server.adminApiToken,entry.password) else AdminApiClient.deactivatePassword(server.ip,56002,server.adminApiToken,entry.password);if(result is AdminApiClient.Result.Failure){error=result.message;busy=false}else refresh(server)}}){Text(if(entry.isDeactivated)"Включить" else "Пауза")}
                    TextButton(enabled=!busy&&graphiteCanDeleteAccess(entry.password,server.adminPassword,activePassword,vpnRunning||vpnConnecting),onClick={pendingDelete=server to entry}){Text("Удалить",color=MaterialTheme.colorScheme.error)}
                }
            }}}}
        }
        Spacer(Modifier.height(16.dp))
    }
    pendingDelete?.let{(server,entry)->
        AlertDialog(onDismissRequest={if(!busy)pendingDelete=null},
            title={Text("Удалить пользователя?")},
            text={Text("Доступ «${entry.label.ifBlank{"Пользователь"}}» и его ссылка будут отозваны. Вернуть эту ссылку после удаления нельзя.")},
            confirmButton={TextButton(enabled=!busy,onClick={
                pendingDelete=null
                if(selected?.id!=server.id||!graphiteCanDeleteAccess(entry.password,server.adminPassword,activePassword,vpnRunning||vpnConnecting)){
                    error="Удаление недоступно: проверьте сервер и отключите VPN этого пользователя"
                }else{
                    busy=true;error=""
                    scope.launch{
                        AdminApiClient.configureServer(server.ip,server.adminCertPin)
                        when(val result=AdminApiClient.deletePassword(server.ip,56002,server.adminApiToken,entry.password)){
                            is AdminApiClient.Result.Success->{status="Пользователь удалён";refresh(server)}
                            is AdminApiClient.Result.Failure->{error=result.message;busy=false}
                        }
                    }
                }
            }){Text("Удалить",color=MaterialTheme.colorScheme.error)}},
            dismissButton={TextButton(enabled=!busy,onClick={pendingDelete=null}){Text("Отмена")}}
        )
    }
    if(confirmCleanup)AlertDialog(onDismissRequest={confirmCleanup=false},title={Text("Завершить лишние звонки?")},text={Text("Сервер завершит только собственные звонки, которые не назначены ни одному доступу. Звонки пользователей и ваш VPN останутся нетронутыми.")},confirmButton={TextButton(onClick={
        confirmCleanup=false
        selected?.let{server->vkBusy=true;scope.launch{try{
            val result=GraphiteServerVkAdmin.request(server,"calls/cleanup",okhttp3.FormBody.Builder().build())
            vkStatus="Завершено: ${result.optInt("finished",0)} · осталось: ${result.optInt("remaining",0)}"
        }catch(e:CancellationException){throw e}catch(e:Exception){vkStatus=e.message?:"Не удалось завершить звонки"}finally{vkBusy=false}}}
    }){Text("Завершить")}},dismissButton={TextButton(onClick={confirmCleanup=false}){Text("Отмена")}})
    if(wizard)GraphiteServerWizard(selected,onDismiss={wizard=false},onConnected={s->scope.launch{val saved=if(servers.any{it.id==s.id}){store.updateServer(s);s}else store.addServer(s);selected=s;cfg.selectServer(s.id);wizard=false;status="Сервер подключён";val settings=SettingsStore(ctx);if(settings.peer.first().isBlank()){settings.save(s.ip+":"+s.dtlsPort,"","",4,"udp",9000);settings.saveConnectionPassword(s.adminPassword)}}})
    if(create||editing!=null)selected?.let{s->GraphiteAccessDialog(s,editing,onDismiss={create=false;editing=null},onSaved={create=false;editing=null;refresh(s)})}
}

@Composable
internal fun GraphiteServerWizard(existing:ManagedServer?,onDismiss:()->Unit,onConnected:(ManagedServer)->Unit) {
    val ctx=LocalContext.current;val scope=rememberCoroutineScope()
    var host by remember{mutableStateOf(existing?.ip.orEmpty())};var login by remember{mutableStateOf(existing?.sshLogin?:"root")};var port by remember{mutableStateOf(existing?.sshPort?:"22")};var password by remember{mutableStateOf("")}
    var busy by remember{mutableStateOf(false)};var error by remember{mutableStateOf("")};var status by remember{mutableStateOf("")};var info by remember{mutableStateOf<GraphiteServerState?>(null)}
    var trust by remember{mutableStateOf<String?>(null)};var confirmUpgrade by remember{mutableStateOf(false)};var upgradeText by remember{mutableStateOf("")}
    fun server():ManagedServer {
        val prior=existing?.takeIf{it.ip==host.trim()&&it.sshPort==port}
        val base=prior?:ManagedServer(UUID.randomUUID().toString(),"Graphite · $host",host.trim(),login.trim(),"",false,"","","",port,"1.1.1.1","1.0.0.1","")
        return base.copy(ip=host.trim(),sshLogin=login.trim(),sshPort=port,sshPassword=password.ifBlank{base.sshPassword},sshUseKey=if(password.isNotBlank())false else base.sshUseKey)
    }
    fun check() {busy=true;error="";scope.launch{try{val s=server();val r=GraphiteAdminBridge.inspect(ctx,s);info=r
        if(r.compatible&&r.active&&(r.serverVk||r.nativeAdmin)&&r.token.isNotBlank()&&r.pin.isNotBlank())onConnected(s.copy(adminApiToken=r.token,adminCertPin=r.pin,adminPassword=r.mainPassword))
        else status=if(r.nativeAdmin)"WDTT уже работает. Подключим или обновим управление VK без замены сервера и перезапуска VPN." else if(r.installed&&!r.safeUpgrade)"Найден нестандартный WDTT. Автообновление заблокировано, чтобы не повредить работающий VPN. Нужна отдельная миграция." else if(r.installed)"WDTT найден. Для подписок нужна совместимая серверная версия." else "Graphite не установлен. Можно установить автоматически."
    }catch(e:GraphiteHostTrust){trust=e.fingerprint}catch(e:CancellationException){throw e}catch(e:Exception){error=e.message?:"Не удалось проверить сервер"}finally{busy=false}}}
    fun install(confirmed:Boolean) {busy=true;error="";scope.launch{try{val s=GraphiteAdminBridge.install(ctx,server(),confirmed){step->scope.launch{status=step}};onConnected(s)}catch(e:CancellationException){throw e}catch(e:Exception){error=e.message?:"Установка не завершена"}finally{busy=false}}}
    AlertDialog(onDismissRequest={if(!busy)onDismiss()},title={Text("Свой VPS")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
        Text("SSH-данные хранятся только на этом устройстве, в зашифрованном виде.",style=MaterialTheme.typography.bodySmall)
        OutlinedTextField(host,{host=it;info=null},label={Text("IP или домен VPS")},singleLine=true,enabled=!busy)
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
            OutlinedTextField(login,{login=it;info=null},label={Text("SSH-логин")},singleLine=true,modifier=Modifier.weight(1f),enabled=!busy)
            OutlinedTextField(port,{port=it.filter(Char::isDigit);info=null},label={Text("SSH-порт")},singleLine=true,modifier=Modifier.weight(1f),enabled=!busy)
        }
        OutlinedTextField(password,{password=it;info=null},label={Text(if(existing!=null)"SSH-пароль · пусто = сохранённый" else "SSH-пароль")},singleLine=true,visualTransformation=PasswordVisualTransformation(),enabled=!busy)
        if(status.isNotBlank())Text(status)
        if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
        if(info!=null&&!busy&&(!info!!.installed||info!!.safeUpgrade))Button(onClick={if(info!!.installed&&!info!!.nativeAdmin)confirmUpgrade=true else install(false)},modifier=Modifier.fillMaxWidth()){Text(if(info!!.nativeAdmin)"Подключить админку" else if(info!!.installed)"Обновить с резервной копией" else "Установить Graphite")}
    }},confirmButton={Button(enabled=!busy&&host.isNotBlank()&&login.isNotBlank()&&port.toIntOrNull() in 1..65535,onClick={check()}){Text(if(busy)"Подождите…" else "Проверить")}},dismissButton={TextButton(enabled=!busy,onClick=onDismiss){Text("Закрыть")}})
    if(trust!=null)AlertDialog(onDismissRequest={trust=null},title={Text("SSH-ключ сервера")},text={Column(verticalArrangement=Arrangement.spacedBy(12.dp)){Text("Первое подключение. Сравните отпечаток с данными своего VPS. При изменении ключа Graphite заблокирует доступ.");Text(trust!!,style=MaterialTheme.typography.bodySmall)}},confirmButton={TextButton(onClick={GraphiteConfig.get(ctx).trustSsh(host.trim(),port.toInt(),trust!!);trust=null;check()}){Text("Доверять")}},dismissButton={TextButton(onClick={trust=null}){Text("Отмена")}})
    if(confirmUpgrade)AlertDialog(onDismissRequest={confirmUpgrade=false},title={Text("Обновление существующего WDTT")},text={Column(verticalArrangement=Arrangement.spacedBy(12.dp)){Text("Сервис будет перезапущен, активные подключения прервутся. Бинарник, база и служба сохраняются в резервную копию. Не обновляйте чужую или нестандартную установку без проверки.");OutlinedTextField(upgradeText,{upgradeText=it},label={Text("Введите ОБНОВИТЬ")})}},confirmButton={TextButton(enabled=upgradeText=="ОБНОВИТЬ",onClick={confirmUpgrade=false;install(true)}){Text("Обновить")}},dismissButton={TextButton(onClick={confirmUpgrade=false}){Text("Отмена")}})
}

@Composable
private fun GraphiteAccessDialog(server:ManagedServer,entry:AdminApiClient.AdminPassword?,onDismiss:()->Unit,onSaved:()->Unit) {
    val ctx=LocalContext.current;val scope=rememberCoroutineScope();var label by remember{mutableStateOf(entry?.label.orEmpty())}
    val teams=remember{GraphiteConfig.get(ctx).transportProvider.value=="teams"}
    var calls by remember{mutableStateOf((entry?.callLimit?:1).toFloat())};var workers by remember{mutableStateOf((entry?.workersPerCall?:4).toFloat())}
    var days by remember{mutableStateOf("30")};var devices by remember{mutableStateOf("1")};var busy by remember{mutableStateOf(false)};var error by remember{mutableStateOf("")}
    AlertDialog(onDismissRequest={if(!busy)onDismiss()},title={Text(if(entry==null)"Новый пользователь" else "Лимиты пользователя")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
        OutlinedTextField(label,{label=it.take(80)},label={Text("Имя / заметка")},singleLine=true,enabled=!busy)
        Text((if(teams)"Каналов Teams: " else "Звонков VK: ")+calls.toInt(),style=MaterialTheme.typography.titleMedium)
        Slider(calls,{calls=it},valueRange=1f..10f,steps=8,enabled=!busy)
        Text("Потоков на звонок: ${workers.toInt()}")
        Slider(workers,{workers=it},valueRange=1f..8f,steps=6,enabled=!busy)
        Text("Итого: ${calls.toInt()} × ${workers.toInt()} = ${(calls*workers).toInt()} параллельных потоков. Каждый гостевой канал имеет отдельные TURN-параметры. Больше независимых каналов может увеличить скорость, но зависит от сети, CPU и ограничений VK.",style=MaterialTheme.typography.bodySmall)
        Text("Изменения лимитов могут переподключить только этого пользователя. В приложении пользователя переподключите VPN для получения новых параметров.",style=MaterialTheme.typography.bodySmall)
        Text("Одна подписка — одно устройство. Для другого устройства создайте отдельный доступ.",style=MaterialTheme.typography.bodySmall)
        if(entry==null)OutlinedTextField(days,{days=it.filter(Char::isDigit)},label={Text("Срок, дней · 1–365")},singleLine=true,enabled=!busy)
        if(busy){LinearProgressIndicator(Modifier.fillMaxWidth());Text("Сервер сохраняет лимиты…",style=MaterialTheme.typography.bodySmall)}
        if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
    }},confirmButton={Button(enabled=!busy&&devices.toIntOrNull() in 1..10&&days.toIntOrNull() in 1..365,onClick={busy=true;error="";scope.launch{
        try {
            val saved=entry?.vkHash.orEmpty().split(',').map{it.trim()}.filter{it.isNotBlank()}
            val hashes=if(teams){
                // Teams credentials are created on the client, never through the administrator's VK session.
                saved.joinToString(",").ifBlank{(1..calls.toInt()).joinToString(","){"graphite_teams_guest_${it}_v1"}}
            }else{
                val existing=saved.filterNot{it.startsWith("graphite_teams_guest_")}.take(calls.toInt())
                val fresh=GraphiteServerVkAdmin.createCalls(server,calls.toInt()-existing.size)
                (existing+fresh).take(calls.toInt()).joinToString(",")
            }
            GraphiteAdminApi.save(server,entry?.password,label,hashes,calls.toInt(),workers.toInt(),devices.toInt(),days.toInt()).getOrThrow()
            onSaved()
        }catch(e:CancellationException){throw e}catch(e:Exception){error=e.message?:"Не удалось сохранить пользователя"}finally{busy=false}
    }}){Text(if(entry==null)"Создать подписку" else "Сохранить")}},dismissButton={TextButton(enabled=!busy,onClick=onDismiss){Text("Отмена")}})
}

object GraphiteAdminApi {
    fun subscriptionLink(server:ManagedServer,token:String):String {
        val host=if(server.ip.contains(':'))"[${server.ip}]" else server.ip
        return "https://$host:56002/sub/$token#pin="+java.net.URLEncoder.encode(server.adminCertPin,"UTF-8")
    }
    suspend fun save(server:ManagedServer,password:String?,label:String,hashes:String,calls:Int,workers:Int,devices:Int,days:Int):Result<Unit> = withContext(Dispatchers.IO){
        runCatching {
            val form=okhttp3.FormBody.Builder().add("label",label).add("vk_hash",hashes).add("call_limit",calls.toString()).add("workers_per_call",workers.toString()).add("max_devices",devices.toString())
            if(password!=null)form.add("password",password) else form.add("days",days.toString())
            val host=if(server.ip.contains(':'))"[${server.ip}]" else server.ip
            val endpoint=if(password==null)"/admin/passwords" else "/admin/passwords/update"
            val request=okhttp3.Request.Builder().url("https://$host:56002$endpoint").header("Authorization","Bearer ${server.adminApiToken}").post(form.build()).build()
            GraphiteHttps.client(server.adminCertPin).newCall(request).awaitGraphiteResponse().use{require(it.isSuccessful){"Сервер не сохранил изменения: HTTP ${it.code}"}}
        }
    }
}


/** No secret is rendered in UI or Android's clipboard preview. */
@Composable
private fun GraphiteCopyButton(value:String,enabled:Boolean,modifier:Modifier=Modifier,label:String="Скопировать") {
    val ctx=LocalContext.current
    var copied by remember(value){mutableStateOf(false)}
    LaunchedEffect(copied){if(copied){delay(1800);copied=false}}
    OutlinedButton(enabled=enabled,onClick={
        val clip=ClipData.newPlainText("Личная подписка Graphite",value)
        if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.TIRAMISU){
            clip.description.extras=android.os.PersistableBundle().apply{putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE,true)}
        }
        (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(clip)
        copied=true
    },modifier=modifier){
        AnimatedContent(targetState=copied,label="copy-confirmation"){done->
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Icon(if(done)Icons.Outlined.Check else Icons.Outlined.ContentCopy,null,Modifier.size(18.dp))
                Text(if(done)"Скопировано" else label)
            }
        }
    }
}
