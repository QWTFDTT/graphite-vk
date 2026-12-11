package com.wdtt.client

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wdtt.client.ui.LogsTab
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val GraphiteColors = darkColorScheme(
    primary=Color(0xFFF2F3F5), onPrimary=Color(0xFF111215),
    primaryContainer=Color(0xFF303238), onPrimaryContainer=Color.White,
    secondary=Color(0xFFC6CBD3), secondaryContainer=Color(0xFF25272D),
    onSecondaryContainer=Color(0xFFF2F3F5), background=Color(0xFF101114),
    onBackground=Color(0xFFF1F2F4), surface=Color(0xFF191B20),
    onSurface=Color(0xFFF1F2F4), surfaceVariant=Color(0xFF25272D),
    onSurfaceVariant=Color(0xFFAEB3BF), outline=Color(0xFF626773),
    outlineVariant=Color(0xFF34373F), error=Color(0xFFFFB4AB)
)
private val commandMutex=Mutex()
private val callMutex=Mutex()
private val routingMutex=Mutex()

@Composable
fun MainScreen(settingsStore: SettingsStore, themeMode:String="dark", onThemeChange:(String)->Unit={},
    isDynamicColor:Boolean=false, onDynamicColorChange:(Boolean)->Unit={},
    currentPalette:String="graphite", onPaletteChange:(String)->Unit={}) {
    MaterialTheme(colorScheme=GraphiteColors, typography=WDTTTypography) {
        GraphiteRoot(settingsStore)
    }
}

@Composable
private fun GraphiteRoot(store:SettingsStore) {
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    val cfg=remember{GraphiteConfig.get(ctx)}
    val mode by cfg.role.collectAsStateWithLifecycle()
    val pager=rememberPagerState(pageCount={graphiteTabs(mode=="admin").size})
    LaunchedEffect(mode){pager.scrollToPage(0)}
    val autoInterval by store.updateCheckIntervalHours.collectAsStateWithLifecycle(12)
    var autoUpdate by remember { mutableStateOf<AppReleaseInfo?>(null) }
    LaunchedEffect(autoInterval) {
        if(autoInterval>0) while(isActive) {
            val release=runCatching{fetchLatestReleaseInfo(BuildConfig.VERSION_NAME)}.getOrNull()
            if(release!=null && isNewerVersion(BuildConfig.VERSION_NAME,release.versionTag)) autoUpdate=release
            delay(autoInterval*3600000L)
        }
    }
    if(autoUpdate!=null) AlertDialog(onDismissRequest={autoUpdate=null},title={Text("Доступно обновление")},text={Text(autoUpdate!!.versionTag)},confirmButton={TextButton(onClick={autoUpdate=null;scope.launch{pager.animateScrollToPage(2)}}){Text("Открыть")}},dismissButton={TextButton(onClick={autoUpdate=null}){Text("Позже")}})
    var logs by rememberSaveable { mutableStateOf(false) }
    var setup by rememberSaveable { mutableStateOf(false) }
    var adminSetup by rememberSaveable { mutableStateOf(false) }
    val onboardStore=remember{ServersStore(ctx)}
    val onboardServers by onboardStore.servers.collectAsStateWithLifecycle(emptyList())
    LaunchedEffect(onboardStore){onboardStore.migrateLegacyServerIfNeeded()}
    val peer by store.peer.collectAsStateWithLifecycle("")
    LaunchedEffect(Unit) {
        store.saveVkAuthMode("account")
        store.saveThemeMode("dark")
        store.saveAutoSwitchToLogs(false)
        store.saveHasSeenWelcomeDialog(true)
        store.saveConnectionMode(SettingsStore.CONNECTION_MODE_VPN)
        store.saveTurnHosts("")
        store.saveConnectionPipelineEnabled(true)
        setup=false
    }
    Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize().safeDrawingPadding()) {
            Column(Modifier.fillMaxSize().padding(bottom=88.dp)) {
                Row(Modifier.fillMaxWidth().padding(24.dp,20.dp),verticalAlignment=Alignment.CenterVertically) {
                    GraphiteMark(Modifier.size(30.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("GRAPHITE",style=MaterialTheme.typography.titleMedium,letterSpacing=3.sp)
                    Spacer(Modifier.weight(1f))
                    Text("VK / TURN",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    IconButton(onClick={scope.launch{pager.animateScrollToPage(2)}}) { Icon(Icons.Outlined.Tune,"Настройки приложения") }
                }
                HorizontalPager(pager,modifier=Modifier.weight(1f),verticalAlignment=Alignment.Top) { page ->
                    when(page) {
                        0 -> TunnelPage(store,onSetup={if(mode=="admin")scope.launch{pager.animateScrollToPage(3)} else setup=true})
                        1 -> RoutingPage(store)
                        2 -> SettingsPage(store,onLogs={logs=true},onSetup={if(mode=="admin")scope.launch{pager.animateScrollToPage(3)} else setup=true})
                        3 -> GraphiteAdminPage()
                    }
                }
            }
            GraphiteDock(mode=="admin",pager.currentPage,{scope.launch{pager.animateScrollToPage(it)}},Modifier.align(Alignment.BottomCenter))
        }
    }
    if(mode.isBlank()&&!adminSetup)GraphiteRoleDialog {
        if(it=="admin")adminSetup=true else {cfg.setRole("user");setup=true}
    }
    if(adminSetup)GraphiteServerWizard(
        onboardServers.firstOrNull{it.id==cfg.activeServerId.value}?:onboardServers.firstOrNull(),
        onDismiss={adminSetup=false},
        onConnected={server->scope.launch{
            val saved=if(onboardServers.any{it.id==server.id}){onboardStore.updateServer(server);server}else onboardStore.addServer(server)
            cfg.selectServer(saved.id)
            cfg.setRole("admin")
            adminSetup=false
        }}
    )
    if(setup) {if(mode=="user")GraphiteSubscriptionDialog{setup=false} else ServerDialog(store,{setup=false})}
    if(logs) {
        androidx.compose.ui.window.Dialog(onDismissRequest={logs=false},properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false)) {
            Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background) {
                Column(Modifier.safeDrawingPadding()) {
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                        IconButton(onClick={logs=false}){Icon(Icons.Outlined.ArrowBack,"Назад")}
                        Text("Диагностика",style=MaterialTheme.typography.titleLarge)
                    }
                    LogsTab()
                }
            }
        }
    }
}

@Composable
private fun GraphiteMark(modifier:Modifier=Modifier) {
    Canvas(modifier) {
        val w=size.width;val h=size.height
        val p=Path().apply {
            moveTo(w*.53f,h*.06f);lineTo(w*.92f,h*.29f);lineTo(w*.92f,h*.72f)
            lineTo(w*.53f,h*.95f);lineTo(w*.1f,h*.72f);lineTo(w*.1f,h*.29f);close()
        }
        drawPath(p,Brush.linearGradient(listOf(Color(0xFFF5F6F8),Color(0xFF6A707C),Color(0xFFE4E7EC))))
        val cut=Path().apply{moveTo(w*.53f,h*.27f);lineTo(w*.73f,h*.39f);lineTo(w*.33f,h*.63f);lineTo(w*.33f,h*.39f);close()}
        drawPath(cut,Color(0xFF15161A))
        drawLine(Color(0xFF15161A),Offset(w*.53f,h*.57f),Offset(w*.73f,h*.69f),w*.09f)
    }
}

@Composable
private fun GraphiteDock(admin:Boolean,page:Int,onPage:(Int)->Unit,modifier:Modifier=Modifier) {
    val icons=listOf(Icons.Outlined.PowerSettingsNew,Icons.Outlined.AltRoute,Icons.Outlined.Tune)+(if(admin)listOf(Icons.Outlined.AdminPanelSettings)else emptyList())
    val labels=graphiteTabs(admin)
    val position by animateFloatAsState(page.toFloat(),spring(dampingRatio=.82f,stiffness=360f),label="dock")
    BoxWithConstraints(modifier.fillMaxWidth().padding(horizontal=24.dp,vertical=10.dp)
        .clip(RoundedCornerShape(32.dp))
        .background(Brush.verticalGradient(listOf(Color(0xFF2A2D34),Color(0xFF191B20))))
        .border(1.dp,Color(0xFF454951),RoundedCornerShape(32.dp))) {
        val cell=(maxWidth-12.dp)/labels.size
        Box(Modifier.padding(6.dp).offset(x=cell*position).width(cell).height(58.dp)
            .clip(RoundedCornerShape(26.dp)).background(Brush.linearGradient(listOf(Color(0xFF4D525D),Color(0xFF30343C),Color(0xFF777C86)))))
        var dragX by remember{mutableFloatStateOf(0f)}
        val widthPx=with(LocalDensity.current){maxWidth.toPx()}
        Row(Modifier.fillMaxWidth().padding(6.dp).pointerInput(widthPx,admin) {
            detectHorizontalDragGestures(onDragStart={dragX=it.x},onDragEnd={},onDragCancel={}) { change,delta ->
                change.consume();dragX+=delta
                onPage((dragX/(widthPx/labels.size)).toInt().coerceIn(0,labels.lastIndex))
            }
        }) {
            labels.forEachIndexed { i,label ->
                Column(Modifier.weight(1f).height(58.dp).clip(RoundedCornerShape(26.dp)).clickable(role=Role.Tab){onPage(i)},
                    horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
                    Icon(icons[i],label,Modifier.size(22.dp),tint=if(page==i)Color.White else Color(0xFFAEB3BF))
                    Text(label,fontSize=11.sp,color=if(page==i)Color.White else Color(0xFFAEB3BF))
                }
            }
        }
    }
}

@Composable
private fun TunnelPage(store:SettingsStore,onSetup:()->Unit) {
    val ctx=LocalContext.current;val scope=rememberCoroutineScope()
    val running by TunnelManager.running.collectAsStateWithLifecycle()
    val connecting by TunnelManager.isConnecting.collectAsStateWithLifecycle()
    val reconnecting by TunnelManager.isReconnecting.collectAsStateWithLifecycle()
    val workers by TunnelManager.activeWorkers.collectAsStateWithLifecycle()
    val error by TunnelManager.lastFatalError.collectAsStateWithLifecycle()
    val peer by store.peer.collectAsStateWithLifecycle("")
    val hashes by store.vkHashes.collectAsStateWithLifecycle("")
    var busy by remember{mutableStateOf(false)}
    var startJob by remember{mutableStateOf<Job?>(null)}
    var startIssue by rememberSaveable{mutableStateOf<String?>(null)}
    var startPhase by remember{mutableStateOf("Подготовка подключения…")}
    val connectedAt by TunnelManager.connectedSinceElapsedMs.collectAsStateWithLifecycle()
    var elapsed by remember{mutableLongStateOf(0L)}
    LaunchedEffect(connectedAt,running){
        if(connectedAt==0L){elapsed=0L;return@LaunchedEffect}
        while(isActive){elapsed=android.os.SystemClock.elapsedRealtime()-connectedAt;delay(1000)}
    }
    val lifecycle=androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val profilePassword by store.connectionPassword.collectAsStateWithLifecycle("")
    var loginBusy by remember{mutableStateOf(false)}
    var loggedIn by remember{mutableStateOf(VkAuthWebViewManager.hasVkSessionCookie())}
    var callBusy by remember{mutableStateOf(false)}
    val cfg=remember{GraphiteConfig.get(ctx)}
    val callLimit by cfg.calls.collectAsStateWithLifecycle()
    val preparedCalls by cfg.preparedCalls.collectAsStateWithLifecycle()
    val assignedCalls by cfg.assignedCalls.collectAsStateWithLifecycle()
    val role by cfg.role.collectAsStateWithLifecycle()
    val activeProvider by cfg.activeTransport.collectAsStateWithLifecycle()
    val providerPolicy by cfg.transportProvider.collectAsStateWithLifecycle()
    val standbyStatus by GraphiteStandby.status.collectAsStateWithLifecycle()
    LaunchedEffect(peer,profilePassword,providerPolicy){
        while(isActive){
            if(lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)&&providerPolicy!="calls")GraphiteStandby.request(ctx)
            delay(30000)
        }
    }
    val vpnSource by cfg.vpnSource.collectAsStateWithLifecycle()
    val status=when{reconnecting->"Восстановление";connecting->"Подключение";running->"VPN включён";busy->"Подготовка";else->"VPN выключен"}
    val stateColor=if(running)Color(0xFF9DE6C1) else if(connecting||reconnecting)Color(0xFFFFD38A) else Color(0xFFC6CBD3)
    val transition=rememberInfiniteTransition(label="silver")
    val shine by transition.animateFloat(0f,1f,infiniteRepeatable(tween(6000, easing=LinearEasing),RepeatMode.Reverse),label="sheen")
    var issueDialog by remember{mutableStateOf(false)}
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal=24.dp)) {
      val showDetails=maxHeight>=380.dp
      val powerSize=GraphiteBootstrapPolicy.powerSize(maxHeight.value,showDetails).dp
      Column(Modifier.fillMaxSize(),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.SpaceEvenly) {
        val headerScale=GraphiteRepairPolicy.headerScale(LocalDensity.current.fontScale)
        Column(Modifier.fillMaxWidth().height(88.dp),horizontalAlignment=Alignment.CenterHorizontally){
            Box(Modifier.fillMaxWidth().height(30.dp),contentAlignment=Alignment.Center){
                Text(status,style=MaterialTheme.typography.headlineMedium,fontSize=22.sp,lineHeight=26.sp,color=stateColor,maxLines=1,overflow=TextOverflow.Ellipsis,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
            }
            Box(Modifier.fillMaxWidth().height(38.dp),contentAlignment=Alignment.Center){
                if(busy)Text(startPhase,fontSize=14.sp,lineHeight=18.sp,maxLines=2,overflow=TextOverflow.Ellipsis,textAlign=androidx.compose.ui.text.style.TextAlign.Center,color=MaterialTheme.colorScheme.onSurfaceVariant)
                else Text(GraphiteFastPolicy.clock(if(running||reconnecting)elapsed else 0L),fontSize=28.sp,fontWeight=FontWeight.Medium,fontFamily=androidx.compose.ui.text.font.FontFamily.Monospace,color=if(running)Color(0xFF9DE6C1)else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(if(peer.isBlank())"Добавьте подписку или свой сервер" else peer,style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
        Box(contentAlignment=Alignment.Center,modifier=Modifier.size(powerSize)
            .background(Brush.radialGradient(listOf(Color.White.copy(alpha=if(running).09f else .035f),Color.Transparent)),CircleShape)) {
            Canvas(Modifier.fillMaxSize()) {
                drawCircle(if(running)Color(0xFF64D7A2)else Color(0xFF30333B),radius=size.minDimension*.49f,style=androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
                drawCircle(Brush.linearGradient(listOf(Color(0xFF363A43),Color(0xFFDADEE5),Color(0xFF363A43)),start=Offset(size.width*shine,0f),end=Offset(size.width,size.height)),radius=size.minDimension*.42f,style=androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
            }
            Box(Modifier.size(powerSize*.72f).clip(CircleShape).background(Brush.linearGradient(if(running)listOf(Color(0xFF5D8D79),Color(0xFF254A3A),Color(0xFF142B22))else listOf(Color(0xFF464B55),Color(0xFF25282F),Color(0xFF14161B))))
                .border(1.dp,Color(0xFF555B65),CircleShape).clickable(role=Role.Button) {
                    if(busy||running||connecting||reconnecting){startJob?.cancel();TunnelControl.stop(ctx);busy=false;return@clickable}
                    if(peer.isBlank()&&role!="admin"){onSetup();return@clickable}
                    busy=true;startIssue=null;startPhase="Разрешение Android на VPN…"
                    startJob=scope.launch {
                        try {
                            commandMutex.withLock {
                                if(running||connecting||reconnecting) TunnelControl.stop(ctx)
                                else {
                                    // Ask Android before fetching short-lived TURN parameters.
                                    // Keep this coroutine pending until the user grants or refuses.
                                    val activity=MainActivity.currentActivity?:error("Вернитесь в приложение и повторите подключение")
                                    if(!activity.awaitVpnConsent())return@withLock
                                    ensureActive()
                                    kotlinx.coroutines.withTimeout(180000L) {
                                        GraphiteTransport.prepare(ctx){startPhase=it}
                                    }
                                    startPhase="Запуск VPN-клиента…"
                                    ensureActive()
                                    check(MainActivity.currentActivity===activity){"Вернитесь в приложение и повторите подключение"}
                                    TunnelControl.startFromSavedSettings(ctx)
                                }
                                delay(1200)
                            }
                        } catch(e:kotlinx.coroutines.TimeoutCancellationException){startIssue="Подготовка подключения превысила 3 минуты. Проверьте доступность выбранного сервера $peer. Это ещё не запуск потоков VPN."}
                        catch(e:CancellationException){throw e}
                        catch(e:Exception){startIssue=when(e){
                            is java.net.SocketTimeoutException -> "$startPhase Превышено время ожидания ответа. Это не подтверждает блокировку VPN-порта."
                            is java.net.UnknownHostException -> "Не удалось определить адрес сервера. Проверьте DNS и адрес подключения."
                            is javax.net.ssl.SSLException -> "Не удалось проверить защищённое соединение с сервером. Проверьте дату телефона и отпечаток сервера; не отключайте проверку сертификата."
                            is java.net.ConnectException -> "Не удалось связаться с выбранным сервером $peer."
                            else -> e.message?:"Не удалось подготовить подключение"
                        }}
                        finally {busy=false}
                    }
                },contentAlignment=Alignment.Center) {
                if(busy||connecting||reconnecting) CircularProgressIndicator(Modifier.size((powerSize*.28f).coerceAtMost(62.dp)),color=Color.White,strokeWidth=2.dp)
                else Icon(Icons.Outlined.PowerSettingsNew,if(running)"Отключить VPN" else "Включить VPN",Modifier.size((powerSize*.28f).coerceAtMost(62.dp)),tint=if(running)Color(0xFFB8FFDC) else Color(0xFFB9BFCA))
            }
        }
        if(showDetails){
            Row(Modifier.fillMaxWidth().height(64.dp),horizontalArrangement=Arrangement.spacedBy(12.dp)){
                listOf("Транспорт" to if(activeProvider=="teams")"TARVIS" else "VK TURN","Потоки" to if(running)workers.toString() else "—").forEach{(label,value)->
                    Surface(Modifier.weight(1f).fillMaxHeight(),shape=RoundedCornerShape(20.dp),color=MaterialTheme.colorScheme.surface){
                        Column(Modifier.padding(horizontal=14.dp,vertical=8.dp)){Text(label,fontSize=12.sp,maxLines=1);Text(value,fontSize=20.sp,fontWeight=FontWeight.Bold,maxLines=1)}
                    }
                }
            }
            Column(Modifier.height(48.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){
                Text("UDP / TCP · автоматический подбор",fontSize=12.sp,color=Color(0xFF9DE6C1))
                Text(standbyStatus,fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
            }
        }
        val issue=startIssue?:error
        Box(Modifier.fillMaxWidth().height(52.dp).clickable(enabled=!issue.isNullOrBlank()){issueDialog=true},contentAlignment=Alignment.Center){
            Text(issue.orEmpty(),color=MaterialTheme.colorScheme.error,fontSize=12.sp,lineHeight=16.sp,maxLines=3,overflow=TextOverflow.Ellipsis,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
        }
      }
    }
    if(issueDialog)AlertDialog(onDismissRequest={issueDialog=false},title={Text("Ошибка подключения")},text={Text(startIssue?:error.orEmpty())},confirmButton={TextButton(onClick={issueDialog=false}){Text("Понятно")}})
}

@Composable private fun GraphitePanel(content:@Composable ColumnScope.()->Unit) {
    Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(24.dp),color=MaterialTheme.colorScheme.surface,border=BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(18.dp),content=content)
    }
}
@Composable private fun Metric(label:String,value:String,modifier:Modifier) {
    Surface(modifier,shape=RoundedCornerShape(20.dp),color=MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(18.dp)) {
            Text(label,style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp));Text(value,style=MaterialTheme.typography.titleLarge)
        }
    }
}

data class GraphiteAppItem(val name:String,val pkg:String,val icon:ImageBitmap,val system:Boolean)

@Composable
private fun RoutingPage(store:SettingsStore) {
    val ctx=LocalContext.current;val scope=rememberCoroutineScope()
    val mode by store.routingMode.collectAsStateWithLifecycle("auto")
    val rawManual by store.routingManualApps.collectAsStateWithLifecycle("")
    val running by TunnelManager.running.collectAsStateWithLifecycle()
    val connecting by TunnelManager.isConnecting.collectAsStateWithLifecycle()
    val reconnecting by TunnelManager.isReconnecting.collectAsStateWithLifecycle()
    val transport=remember(ctx.packageName){setOf(ctx.packageName)}
    val manual=remember(rawManual){GraphiteAppRoutingPolicy.parse(rawManual)}
    val directPackages=remember(mode,manual,transport){GraphiteAppRoutingPolicy.choiceDirectPackages(mode,manual,transport)}
    var query by rememberSaveable{mutableStateOf("")};var filter by rememberSaveable{mutableIntStateOf(0)}
    var chooseMode by rememberSaveable{mutableStateOf(false)};var pending by rememberSaveable{mutableStateOf(false)}
    var saving by remember{mutableStateOf(false)};var loadError by remember{mutableStateOf<String?>(null)}
    var apps by remember{mutableStateOf<List<GraphiteAppItem>>(emptyList())};var loading by remember{mutableStateOf(true)}
    val enabled=!saving&&!loading&&!connecting&&!reconnecting
    fun change(action:suspend()->Unit){scope.launch{saving=true;loadError=null;try{routingMutex.withLock{action()};pending=running}catch(e:CancellationException){throw e}catch(e:Exception){loadError=e.message?:"Не удалось сохранить маршрут"}finally{saving=false}}}
    LaunchedEffect(Unit){
        try{store.migrateAutomaticAppRouting();apps=withContext(Dispatchers.IO){ctx.packageManager.getInstalledApplications(PackageManager.GET_META_DATA)
            .filter{it.packageName!=ctx.packageName}.mapNotNull{a->runCatching{GraphiteAppItem(a.loadLabel(ctx.packageManager).toString(),a.packageName,a.loadIcon(ctx.packageManager).toBitmap(96,96).asImageBitmap(),a.flags and ApplicationInfo.FLAG_SYSTEM!=0)}.getOrNull()}.sortedBy{it.name.lowercase()}}}
        catch(e:CancellationException){throw e}catch(e:Exception){loadError="Не удалось загрузить приложения"}finally{loading=false}
    }
    val visible=remember(apps,query,filter,directPackages){apps.filter{a->graphiteRoutingListVisible(a.name,a.pkg,a.system,query,query.isNotBlank(),a.pkg in directPackages,a.pkg in directPackages,filter)}}
    val modeLabel=when(mode){"full"->"Весь трафик через VPN";"manual"->"Выбранные напрямую";else->"Автоматически"}
    if(chooseMode)AlertDialog(onDismissRequest={chooseMode=false},title={Text("Маршрутизация")},text={Column{
        listOf("auto" to "Автоматически","full" to "Весь трафик через VPN","manual" to "Выбрать приложения").forEach{(value,label)->
            Row(Modifier.fillMaxWidth().heightIn(min=56.dp).clickable(enabled=enabled){change{store.saveRoutingMode(value)};chooseMode=false},verticalAlignment=Alignment.CenterVertically){
                RadioButton(selected=mode==value,onClick=null);Spacer(Modifier.width(8.dp));Text(label,fontSize=16.sp)
            }
        }
        Text("Нажатие на приложение сразу меняет его маршрут и включает ручной режим. Напрямую всегда идёт только само приложение Graphite.",fontSize=14.sp)
    }},confirmButton={TextButton(onClick={chooseMode=false}){Text("Закрыть")}})
    Column(Modifier.fillMaxSize().padding(horizontal=16.dp)){
        Row(verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text("Маршруты",style=MaterialTheme.typography.headlineSmall);Text(modeLabel,fontSize=14.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)};TextButton(enabled=enabled,onClick={chooseMode=true}){Text("Режим")}}
        Text("Галочка — напрямую. Без галочки — через VPN.",fontSize=14.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(value=query,onValueChange={query=it},singleLine=true,placeholder={Text("Найти приложение")},leadingIcon={Icon(Icons.Outlined.Search,null)},trailingIcon={if(query.isNotEmpty())IconButton(onClick={query=""}){Icon(Icons.Outlined.Close,"Очистить поиск")}},modifier=Modifier.fillMaxWidth().padding(top=8.dp),shape=RoundedCornerShape(16.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){listOf("Все","Напрямую","Через VPN").forEachIndexed{i,label->FilterChip(selected=filter==i,onClick={filter=i},label={Text(label,fontSize=14.sp)},modifier=Modifier.heightIn(min=44.dp))}}
        if(loading||connecting||reconnecting)LinearProgressIndicator(Modifier.fillMaxWidth())
        LazyColumn(Modifier.weight(1f).fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(4.dp),contentPadding=PaddingValues(top=4.dp,bottom=12.dp)){
            if(!loading&&visible.isEmpty())item{Text("Приложения не найдены. Измените поиск или фильтр.",fontSize=16.sp,modifier=Modifier.padding(vertical=24.dp))}
            items(visible,key={it.pkg}){app->val direct=app.pkg in directPackages;val editable=app.pkg !in transport
                val base=Modifier.fillMaxWidth().heightIn(min=80.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF202228))
                val row=if(editable)base.toggleable(value=direct,enabled=enabled,role=Role.Checkbox,onValueChange={change{store.toggleManualRoutingApp(app.pkg,transport)}}) else base.semantics(mergeDescendants=true){}
                Row(row.padding(12.dp),verticalAlignment=Alignment.CenterVertically){Image(app.icon,null,Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)));Spacer(Modifier.width(12.dp));Column(Modifier.weight(1f)){Text(app.name,maxLines=2,overflow=TextOverflow.Ellipsis,fontSize=17.sp,fontWeight=FontWeight.Medium);Text(if(app.pkg in transport)"Напрямую · транспорт VPN" else if(direct)"Напрямую" else "Через VPN",fontSize=14.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}
                    if(editable)Checkbox(direct,null,enabled=enabled) else Icon(if(direct)Icons.Outlined.NorthEast else Icons.Outlined.Shield,null,Modifier.size(24.dp))
                }
            }
        }
        loadError?.let{Text(it,fontSize=14.sp,color=MaterialTheme.colorScheme.error)}
        if(pending&&running)Button(enabled=enabled,onClick={scope.launch{saving=true;try{BypassRoutes.clearResolveCache();TunnelManager.reconnectAll("применение маршрутизации",force=true,preserveVpn=false);pending=false}catch(e:CancellationException){throw e}catch(e:Exception){loadError=e.message}finally{saving=false}}},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)){Text("Применить и переподключить")}
    }
}

@Composable
private fun SettingsPage(store:SettingsStore,onLogs:()->Unit,onSetup:()->Unit) {
    val ctx=LocalContext.current;val scope=rememberCoroutineScope()
    var updateState by remember{mutableStateOf("")}
    var checking by remember{mutableStateOf(false)}
    var workers by remember{mutableFloatStateOf(4f)}
    val running by TunnelManager.running.collectAsStateWithLifecycle()
    val cfg=remember{GraphiteConfig.get(ctx)}
    val mode by cfg.role.collectAsStateWithLifecycle()
    val provider by cfg.transportProvider.collectAsStateWithLifecycle()
    val source by cfg.vpnSource.collectAsStateWithLifecycle()
    val guestChannels by cfg.guestChannels.collectAsStateWithLifecycle()
    val allowedWorkers by cfg.workers.collectAsStateWithLifecycle()
    val limitSync by cfg.limitSyncStatus.collectAsStateWithLifecycle()
    val relay by cfg.controlRelay.collectAsStateWithLifecycle()
    var syncingLimits by remember{mutableStateOf(false)}
    val connecting by TunnelManager.isConnecting.collectAsStateWithLifecycle()
    var subscriptionDialog by remember{mutableStateOf(false)}
    if(subscriptionDialog)GraphiteSubscriptionDialog{subscriptionDialog=false}
    val interval by store.updateCheckIntervalHours.collectAsStateWithLifecycle(12)
    LaunchedEffect(Unit){workers=store.vkAccountWorkersPerHash.first().toFloat()}
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=24.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
        Text("Настройки",style=MaterialTheme.typography.headlineLarge)
        GraphitePanel {
            Text("Транспорт VK",style=MaterialTheme.typography.titleMedium)
            listOf("auto" to "Авто · звонки VK → TARVIS (рекомендуется)","calls" to "Только обычные звонки VK","teams" to "Только TARVIS / VK Teams").forEach{(value,label)->
                Row(Modifier.fillMaxWidth().heightIn(min=56.dp).clickable(enabled=!running&&!connecting){cfg.setTransportProvider(value)},verticalAlignment=Alignment.CenterVertically){
                    RadioButton(selected=provider==value,onClick=null,enabled=!running&&!connecting)
                    Spacer(Modifier.width(8.dp));Text(label,Modifier.weight(1f))
                }
            }
            Text("По умолчанию — обычные звонки, заранее подготовленный личный TARVIS — резерв. Первый канал запускается без ожидания остальных. UDP/TCP подбирается автоматически. При сетевой ошибке подготовки или отсутствии готовых потоков — один переход на TARVIS. Ошибки сертификата, отмена и запрет доступа не обходятся. Следующее ручное подключение снова начинает со звонков.",style=MaterialTheme.typography.bodySmall)
            val transportStatus by cfg.transportStatus.collectAsStateWithLifecycle()
            Text(transportStatus,style=MaterialTheme.typography.bodySmall)
            Text("Лимит: $guestChannels каналов × $allowedWorkers потоков = ${guestChannels*allowedWorkers}. Меняется администратором в карточке доступа.",style=MaterialTheme.typography.bodyMedium)
            Text(limitSync,style=MaterialTheme.typography.bodySmall)
            OutlinedButton(enabled=!running&&!connecting&&!syncingLimits,onClick={syncingLimits=true;scope.launch{try{GraphiteGuestLimits.refresh(ctx)}catch(e:kotlinx.coroutines.CancellationException){throw e}catch(e:Exception){Toast.makeText(ctx,e.message?:"Не удалось обновить лимиты",Toast.LENGTH_LONG).show()}finally{syncingLimits=false}}}){Text(if(syncingLimits)"Проверка…" else "Обновить лимиты из админки")}
            Row(verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text("Резерв управления");Text("Зашифрованный доступ к админке через второй VPS. VPN идёт через прежний сервер.",style=MaterialTheme.typography.bodySmall)};Switch(relay,{cfg.setControlRelay(it)},enabled=!running&&!connecting)}
        }
        GraphitePanel {
            SettingAction(if(mode=="user")"Подписка" else "Мой сервер и VK",Icons.Outlined.Dns,onSetup)
            SettingAction("Режим: "+if(mode=="admin")"администратор" else "пользователь",Icons.Outlined.ManageAccounts){
                if(running||connecting)Toast.makeText(ctx,"Сначала отключите VPN",Toast.LENGTH_SHORT).show() else cfg.setRole("")
            }
            HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
            SettingAction("Диагностика",Icons.Outlined.Terminal,onLogs)
            SettingAction("Питание приложения",Icons.Outlined.Settings){MainActivity.currentActivity?.openBatterySettings()}
            Text("Запрос исключения из энергосбережения показывается один раз. Если Android позже вернёт ограничения, изменить их можно вручную. Приложение не может закрепить системную настройку за Android.",style=MaterialTheme.typography.bodySmall)
            Text("Android 9+ · архитектура: "+android.os.Build.SUPPORTED_ABIS.joinToString(", "),style=MaterialTheme.typography.bodySmall)
        }
        if(mode=="admin")GraphitePanel {
            Text("Профиль VPN",style=MaterialTheme.typography.titleMedium)
            Text(if(source=="subscription")"Выбрана подписка" else "Выбран доступ сервера",style=MaterialTheme.typography.bodyMedium)
            OutlinedButton(enabled=!running&&!connecting,onClick={subscriptionDialog=true}){Text("Выбрать подписку для VPN")}
            TextButton(enabled=!running&&!connecting&&source!="admin",onClick={cfg.selectVpnSource("admin")}){Text("Использовать доступ сервера")}
        }
        GraphitePanel {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Обновления",style=MaterialTheme.typography.titleMedium)
                    Text("Проверять каждые 12 часов",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(interval>0,{enabled->scope.launch{store.saveUpdateCheckIntervalHours(if(enabled)12 else -1)}})
            }
            if(updateState.isNotBlank())Text(updateState,Modifier.padding(top=12.dp),style=MaterialTheme.typography.bodyMedium)
            OutlinedButton(enabled=!checking,onClick={
                checking=true
                scope.launch {
                    try {
                        val release=fetchLatestReleaseInfo(BuildConfig.VERSION_NAME,includePrerelease=true)
                        if(release==null)updateState="Не удалось проверить обновления"
                        else if(!isNewerVersion(BuildConfig.VERSION_NAME,release.versionTag))updateState="Установлена последняя версия"
                        else if(release.downloadUrl==null)updateState="Файл обновления ещё не опубликован"
                        else downloadUpdate(ctx,release.downloadUrl,release.versionTag).collect { state ->
                            when(state) {
                                is DownloadState.Downloading -> updateState="Загрузка ${(state.progress*100).toInt()}%"
                                is DownloadState.Finished -> {updateState=if(installApk(ctx,state.file))"Подтвердите установку в Android" else "Разрешите установку для Graphite и вернитесь в приложение"}
                                is DownloadState.Error -> updateState="Ошибка обновления: ${state.message}"
                                else -> Unit
                            }
                        }
                    } catch(e:CancellationException){throw e}
                    catch(e:Exception){updateState=e.message?:"Не удалось проверить обновление"}
                    finally{checking=false}
                }
            },modifier=Modifier.fillMaxWidth().padding(top=12.dp)) {Icon(Icons.Outlined.SystemUpdate,null);Spacer(Modifier.width(8.dp));Text(if(checking)"Проверка…" else "Обновить")}
        }
        Text("Graphite ${BuildConfig.VERSION_NAME}",color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodyMedium)
        TextButton(onClick={ctx.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/QWTFDTT/graphite-vk")))}){Text("Исходный код · GPLv3")}
        Spacer(Modifier.height(8.dp))
    }
}

@Composable private fun SettingAction(text:String,icon:androidx.compose.ui.graphics.vector.ImageVector,onClick:()->Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick=onClick).padding(vertical=16.dp),verticalAlignment=Alignment.CenterVertically) {
        Icon(icon,null);Spacer(Modifier.width(12.dp));Text(text,Modifier.weight(1f),style=MaterialTheme.typography.titleMedium);Icon(Icons.Outlined.ChevronRight,null)
    }
}

@Composable
private fun ServerDialog(store:SettingsStore,onDismiss:()->Unit) {
    val scope=rememberCoroutineScope();val ctx=LocalContext.current
    var host by rememberSaveable{mutableStateOf("")};var port by rememberSaveable{mutableStateOf("56000")};var password by remember{mutableStateOf("")};var hashes by rememberSaveable{mutableStateOf("")}
    var error by remember{mutableStateOf("")};var busy by remember{mutableStateOf(false)}
    val running by TunnelManager.running.collectAsStateWithLifecycle()
    val connecting by TunnelManager.isConnecting.collectAsStateWithLifecycle()
    LaunchedEffect(Unit){host=store.peer.first().substringBefore(':');port=store.serverDtlsPort.first().toString();password=store.connectionPassword.first();hashes=store.vkHashes.first()}
    AlertDialog(onDismissRequest=onDismiss,title={Text("Ваш сервер")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(host,{host=it},label={Text("IPv4 или домен")},singleLine=true)
            OutlinedTextField(port,{port=it.filter{c->c.isDigit()}},label={Text("Порт TURN-туннеля")},singleLine=true)
            OutlinedTextField(password,{password=it},label={Text("Пароль WDTT")},singleLine=true,visualTransformation=PasswordVisualTransformation())
            OutlinedTextField(hashes,{hashes=it},label={Text("Ссылки звонков · необязательно")},minLines=2,maxLines=3)
            if(running||connecting)Text("Сначала отключите туннель",color=MaterialTheme.colorScheme.error)
            if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
        }
    },confirmButton={TextButton(enabled=!busy&&!running&&!connecting,onClick={
        val p=port.toIntOrNull()
        if(host.isBlank()||host.contains(Regex("[\\s/:]"))||p==null||p !in 1..65535||password.isBlank()){error="Проверьте адрес, порт и пароль";return@TextButton}
        busy=true;scope.launch {
            try {
                store.save(host.trim(),hashes,"",4,"udp",9000)
                store.saveConnectionPassword(password)
                store.savePorts(p,56001,9000);store.saveManualPortsEnabled(true)
                store.saveVkAuthMode("account");store.saveTurnHosts("")
                onDismiss()
            }finally{busy=false}
        }
    }){Text("Сохранить")}},dismissButton={TextButton(onClick=onDismiss){Text("Отмена")}})
}
