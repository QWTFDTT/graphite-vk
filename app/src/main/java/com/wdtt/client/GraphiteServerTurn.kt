package com.wdtt.client

import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebSettings
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.Request
import org.json.JSONObject

/** Delegated account authentication: end users never open a local VK WebView. */
object GraphiteServerTurn {
    private val mutex=Mutex()
    private data class Allocation(val creds:Map<String,VkTurnCreds>,val expires:Long,val calls:Int,val workers:Int,val requested:Int)
    private var guestProfile=""
    private var guestAliases=emptyList<String>()
    private val guestAllocations=mutableMapOf<String,GraphiteTeams.Allocation>()
    private var localAdminId=""
    private var localAdminLink=""
    private var localHashes=emptySet<String>()
    private var cachedLink=""
    private var cachedUntil=0L
    private var cached=emptyMap<String,VkTurnCreds>()

    private fun endpoint(link:String):Pair<String,String> {
        val uri=Uri.parse(link)
        require(uri.scheme=="https" && uri.userInfo==null && !uri.host.isNullOrBlank() &&
            uri.path?.matches(Regex("/sub/[0-9a-f]{64}"))==true){
            "Нужна личная HTTPS-подписка с серверным управлением VK. Обратитесь к администратору."
        }
        val pin=Uri.parse("https://local.invalid/?"+uri.encodedFragment.orEmpty()).getQueryParameter("pin").orEmpty()
        require(pin.startsWith("sha256/")){"В подписке нет отпечатка сервера. Запросите новую ссылку у администратора."}
        return uri.buildUpon().fragment(null).encodedQuery(null).appendPath("turn").build().toString() to pin
    }

    private fun message(code:String,status:Int):String=when(code){
        "VK_ADMIN_LOGIN_REQUIRED","VK_REAUTH_REQUIRED","VK_INTERACTIVE_AUTH_REQUIRED" -> "Администратору нужно подтвердить вход VK на сервере. На вашем устройстве вход VK не требуется."
        "VK_CALLS_NOT_ASSIGNED","VK_CALL_ENDED" -> "Администратору нужно обновить звонки в вашей подписке."
        "VK_RATE_LIMITED","VK_BROKER_BUSY" -> "Сервер временно занят. Попробуйте подключиться немного позже."
        else -> when(status){
            404 -> "Сервер ещё не поддерживает подключение без личного VK. Администратору нужно обновить управление сервером."
            410 -> "Подписка истекла или отключена. Обратитесь к администратору."
            401,403 -> "Подписка не разрешает это подключение. Обратитесь к администратору."
            else -> "Сервер не подготовил подключение. Попробуйте позже или обратитесь к администратору."
        }
    }

    private suspend fun fetch(context:Context,hash:String?=null,force:Boolean=false):Allocation {
        val link=GraphiteConfig.get(context).subscription.value
        val (url,pin)=endpoint(link)
        val form=FormBody.Builder().apply{if(hash!=null)add("hash",hash);if(force)add("refresh","1")}.build()
        val request=Request.Builder().url(url).header("Accept","application/json").post(form).build()
        val cfg=GraphiteConfig.get(context)
        val client=if(cfg.role.value=="admin"&&cfg.vpnSource.value=="admin")GraphiteHttps.brokerClient(pin).newBuilder()
            .readTimeout(35,java.util.concurrent.TimeUnit.SECONDS).callTimeout(50,java.util.concurrent.TimeUnit.SECONDS).build() else GraphiteHttps.brokerClient(pin)
        return client.newCall(request).awaitGraphiteResponse().use { response ->
            val bytes=response.body.byteStream().use { stream ->
                val output=java.io.ByteArrayOutputStream();val buffer=ByteArray(8192)
                while(true){val n=stream.read(buffer);if(n<0)break;require(output.size()+n<=262144){"Слишком большой ответ сервера"};output.write(buffer,0,n)}
                output.toByteArray()
            }
            val root=runCatching{JSONObject(String(bytes,Charsets.UTF_8))}.getOrNull()
            if(!response.isSuccessful){
                val code=root?.optString("error").orEmpty();val detail=message(code,response.code)
                if(response.code !in listOf(401,403,404,410)&&(response.code>=500||code in setOf("VK_ADMIN_LOGIN_REQUIRED","VK_REAUTH_REQUIRED","VK_INTERACTIVE_AUTH_REQUIRED","VK_CALLS_NOT_ASSIGNED","VK_CALL_ENDED","VK_RATE_LIMITED","VK_BROKER_BUSY")))throw GraphiteCallUnavailable(detail)
                throw IllegalArgumentException(detail)
            }
            require(root?.optString("feature")=="server-vk-v1"){"Администратору нужно обновить управление VK на сервере."}
            val entries=root!!.optJSONObject("hashes")?:error("Сервер не выдал параметры подключения")
            val expiry=root.optLong("expiresAt",0)
            require(expiry in (System.currentTimeMillis()/1000+16)..(System.currentTimeMillis()/1000+600)){"Сервер выдал неверный срок действия параметров подключения"}
            val calls=root.optInt("callLimit",0);val workers=root.optInt("workersPerCall",0)
            require(calls in 1..10&&workers in 1..8){"Сервер выдал неверные параметры подписки"}
            val result=linkedMapOf<String,VkTurnCreds>()
            val keys=entries.keys()
            while(keys.hasNext()){
                val h=keys.next();require(h.matches(Regex("[A-Za-z0-9_-]{16,1024}"))){"Неверный ответ сервера"}
                require(result.size<10){"Неверное количество звонков в ответе сервера"}
                val item=entries.getJSONObject(h)
                val user=item.optString("u");val password=item.optString("p");val urls=item.optJSONArray("urls")
                require(user.isNotBlank()&&user.length<=4096&&password.isNotBlank()&&password.length<=4096&&urls!=null&&urls.length() in 1..32){"Неполные параметры подключения"}
                val addresses=(0 until urls!!.length()).map{urls.getString(it)}
                require(addresses.all{it.length<=2048&&(it.startsWith("turn:")||it.startsWith("turns:"))}){"Неверный адрес транспорта VK"}
                result[h]=VkTurnCreds(user,password,addresses)
            }
            require(result.isNotEmpty()){"Администратор ещё не подготовил подключение"}
            // Absolute TTL is bounded even if a server accidentally advertises a long one.
            Allocation(result,minOf(expiry*1000,System.currentTimeMillis()+240000),calls,workers,root.optInt("requestedCalls",calls).coerceIn(result.size,10))
        }
    }

    private suspend fun localCredentials(context:Context,hashes:List<String>,allowInteractive:Boolean=false):Map<String,VkTurnCreds> {
        if(allowInteractive)return VkAuthWebViewManager.authenticateAll(context,hashes)
        require(VkAuthWebViewManager.hasVkSessionCookie()){"Для обновления TURN нужен вход VK. Отключите VPN и повторите подключение в приложении."}
        val gate=kotlinx.coroutines.sync.Semaphore(4)
        val result=coroutineScope{hashes.distinct().map{h->async{gate.withPermit{h to VkApiJoin.join(context,h).getOrNull()}}}.awaitAll().mapNotNull{(h,c)->c?.let{h to it}}.toMap()}.toMutableMap()
        if(result.isEmpty())for(h in hashes){
            if(!VkAuthWebViewManager.hasVkSessionCookie())break
            val r=VkAuthWebViewManager.authenticate(context,h,allowInteractive=false,tryApi=false)
            r.exceptionOrNull()?.let{if(it is CancellationException)throw it}
            r.getOrNull()?.let{result[h]=it}
        }
        require(result.isNotEmpty()){"VK не выдал свежие параметры подключения. Откройте приложение и повторите вход VK."}
        return result
    }
    private suspend fun prepareLocalAdminLocked(context:Context,server:ManagedServer,onProgress:(String)->Unit,allowInteractive:Boolean){
        val cfg=GraphiteConfig.get(context);val store=SettingsStore(context)
        val link=cfg.subscr        val link=cfg.subscription.value;val uri=Uri.parse(link)
        val pin=Uri.parse("https://local.invalid/?"+uri.encodedFragment.orEmpty()).getQueryParameter("pin").orEmpty()
        val peer=Uri.parse("https://"+store.peer.first())
        val hashes=store.vkHashes.first().split(',').map{stripVkUrlStatic(it.trim())}.filter{it.matches(Regex("[A-Za-z0-9_-]{16,1024}"))}.distinct()
        val canLogin=allowInteractive&&MainActivity.currentActivity!=null
        require(GraphiteBootstrapPolicy.allowLocal(cfg.role.value,cfg.vpnSource.value,
            uri.scheme=="https"&&uri.host==server.ip&&peer.host==server.ip&&uri.path?.matches(Regex("/sub/[a-f0-9]{64}"))==true,
            pin==server.adminCertPin&&pin.startsWith("sha256/"),store.connectionPassword.first().isNotBlank(),hashes.size,VkAuthWebViewManager.hasVkSessionCookie()||canLogin)){
            "Нет связи с админкой ${server.ip}:56002. Для запуска через VK нужен сохранённый личный профиль этого сервера и его звонки. Доступы не менялись."
        }
        onProgress("Подключение через VK без прямого запроса к админке…")
        val creds=localCredentials(context,hashes,canLogin)
        require(cfg.subscription.value==link&&cfg.activeServerId.value==server.id&&cfg.vpnSource.value=="admin"){"Профиль изменился. Повторите подключение."}
        localAdminId=server.id;localAdminLink=link;localHashes=hashes.toSet()
        cachedLink=link;cached=creds;cachedUntil=System.currentTimeMillis()+240000
        cfg.preparedCalls.value=creds.size;cfg.assignedCalls.value=hashes.size
    }
    suspend fun prepareLocalAdmin(context:Context,server:ManagedServer,onProgress:(String)->Unit)=withContext(Dispatchers.IO){
        mutex.withLock{prepareLocalAdminLocked(context,server,onProgress,allowInteractive=true)}
    }
    suspend fun prepareGuestIfSaved(context:Context,onProgress:(String)->Unit={}):Boolean=withContext(Dispatchers.IO){
        mutex.withLock{prepareGuestLocked(context,onProgress,explicit=true)}
    }
    private suspend fun prepareGuestLocked(context:Context,onProgress:(String)->Unit,explicit:Boolean):Boolean {
        val cfg=GraphiteConfig.get(context)
        if(cfg.activeTransport.value!="teams")return false
        val store=SettingsStore(context);val peer=store.peer.first();val password=store.connectionPassword.first()
        if(peer.isBlank()||password.isBlank())return false
        if(cfg.role.value=="admin"&&cfg.vpnSource.value=="admin"){
            val servers=ServersStore(context).servers.first()
            val selected=servers.firstOrNull{it.id==cfg.activeServerId.value}?:servers.firstOrNull()
            if(selected!=null){
                val savedHost=java.net.URI("turn://$peer").host.orEmpty().trim('[',']')
                require(savedHost.equals(selected.ip.trim('[',']'),ignoreCase=true)){"Сохранённый ключ относится к другому серверу. Выберите его либо импортируйте офлайн-доступ нужного сервера."}
            }
        }
        if(explicit){onProgress("Сверка лимитов доступа…");GraphiteGuestLimits.refresh(context)}
        val profile=GraphiteTeamsPolicy.profileKey(peer,password)
        val selectedId=cfg.activeServerId.value;val selectedRole=cfg.role.value;val selectedSource=cfg.vpnSource.value;val selectedLink=cfg.subscription.value
        val desired=cfg.guestChannels.value
        val aliases=GraphiteFastPolicy.guestAliases(desired)
        onProgress("VK Teams: первый канал — быстрый запуск…")
        val first=GraphiteStandby.take(profile)?:GraphiteTeams.fetch(context,profile,explicit,0)
        require(GraphiteTeamsPolicy.profileKey(store.peer.first(),store.connectionPassword.first())==profile&&cfg.activeTransport.value=="teams"){"Профиль изменён. Повторите подключение."}
        val allocations=linkedMapOf(aliases.first() to first.creds)
        val until=first.expiresAt
        require(cfg.activeServerId.value==selectedId&&cfg.role.value==selectedRole&&cfg.vpnSource.value==selectedSource&&cfg.subscription.value==selectedLink&&cfg.activeTransport.value=="teams"&&GraphiteTeamsPolicy.profileKey(store.peer.first(),store.connectionPassword.first())==profile){"Профиль изменился во время подготовки. Повторите запуск."}
        store.save(peer,aliases.joinToString(","),"",cfg.workers.value,"udp",9000,serverAccountWorkers=cfg.workers.value)
        store.saveVkAuthMode("account");store.saveTurnHosts("")
        guestProfile=profile;guestAliases=aliases;guestAllocations.clear();guestAllocations[aliases.first()]=first;localAdminId="";localAdminLink="";localHashes=emptySet()
        cachedLink=cfg.subscription.value;cached=allocations;cachedUntil=until
        cfg.preparedCalls.value=allocations.size;cfg.assignedCalls.value=desired
        cfg.limitSyncStatus.value="Первый канал готов; остальные ${desired-1} добавляются после запуска. Лимит: $desired × ${cfg.workers.value}."
        onProgress("VK Teams: ${allocations.size} × ${cfg.workers.value} = ${allocations.size*cfg.workers.value} потоков, запуск…")
        return true
    }
    suspend fun prepareStart(context:Context,onProgress:(String)->Unit={})=withContext(Dispatchers.IO){
        mutex.withLock {
            if(prepareGuestLocked(context,onProgress,explicit=true))return@withLock
            guestProfile=""
            val cfg=GraphiteConfig.get(context)
            localAdminId="";localAdminLink="";localHashes=emptySet()
            val link=cfg.subscription.value
            require(link.isNotBlank()){"Сначала добавьте подписку"}
            onProgress("Подготовка VK TURN на сервере…")
            val (creds,expiry,calls,workers,requested)=fetch(context)
            require(cfg.subscription.value==link){"Подписка изменилась во время подключения. Повторите запуск."}
            cfg.saveSubscription(link,calls,workers)
            cfg.preparedCalls.value=creds.size
            cfg.assignedCalls.value=requested
            // Server-selected calls replace stale local links; the subscriber cannot create calls.
            val store=SettingsStore(context)
            store.save(store.peer.first(),creds.keys.joinToString(","),"",workers,"udp",9000,serverAccountWorkers=workers)
            cachedLink=link;cached=creds;cachedUntil=expiry
        }
    }

    suspend fun credentials(context:Context,hashes:List<String>,force:Boolean=false):Map<String,VkTurnCreds> = withContext(Dispatchers.IO){
        mutex.withLock {
            val activeCfg=GraphiteConfig.get(context)
            if(activeCfg.activeTransport.value=="teams"){
                val store=SettingsStore(context)
                val profile=GraphiteTeamsPolicy.profileKey(store.peer.first(),store.connectionPassword.first())
                if(guestProfile!=profile||cached.isEmpty()){
                    require(prepareGuestLocked(context,{},explicit=false)){"Нужен сохранённый профиль с личным ключом доступа"}
                }
                require(hashes.isNotEmpty()&&hashes.all{it in guestAliases}){"Профиль каналов изменился. Повторите запуск."}
                // Initial multi-hash preflight returns the ready group only, without trimming the native plan.
                if(hashes.size>1)return@withLock cached.filterKeys{it in hashes}
                val alias=hashes.single();val index=guestAliases.indexOf(alias)
                val saved=guestAllocations[alias]
                val allocation=if(!force&&saved!=null&&saved.expiresAt>System.currentTimeMillis()+15000)saved else GraphiteTeams.fetch(context,profile,false,index)
                require(activeCfg.activeTransport.value=="teams"&&GraphiteTeamsPolicy.profileKey(store.peer.first(),store.connectionPassword.first())==profile){"Профиль изменился"}
                guestAllocations[alias]=allocation;cached=cached+(alias to allocation.creds)
                activeCfg.preparedCalls.value=guestAllocations.size
                return@withLock mapOf(alias to allocation.creds)
            }
            val link=activeCfg.subscription.value
            if(!force&&cachedLink==link&&System.currentTimeMillis()+            if(!force&&cachedLink==link&&System.currentTimeMillis()+15000<cachedUntil){
                val found=cached.filterKeys{it in hashes}
                if(found.size==hashes.distinct().size)return@withLock found
            }
            val cfg=GraphiteConfig.get(context)
            if(localAdminId.isNotBlank()&&localAdminLink==link&&cfg.activeServerId.value==localAdminId&&cfg.role.value=="admin"&&cfg.vpnSource.value=="admin"){
                require(hashes.isNotEmpty()&&hashes.all{it in localHashes}){"Профиль звонков изменился. Повторите подключение."}
                val creds=localCredentials(context,hashes)
                require(cfg.subscription.value==link&&cfg.activeServerId.value==localAdminId&&cfg.vpnSource.value=="admin"){"Профиль изменился"}
                cachedLink=link;cached=creds;cachedUntil=System.currentTimeMillis()+240000
                return@withLock creds
            }
            val allocation=try{fetch(context,hashes.singleOrNull(),force=force)}catch(e:CancellationException){throw e}catch(e:Exception){
                if(!GraphiteBootstrapPolicy.networkFailure(e)||cfg.role.value!="admin"||cfg.vpnSource.value!="admin")throw e
                val server=ServersStore(context).servers.first().firstOrNull{it.id==cfg.activeServerId.value}?:throw e
                prepareLocalAdminLocked(context,server,{},allowInteractive=false)
                val selected=cached.filterKeys{it in hashes};require(selected.isNotEmpty()){"Сохранённые звонки изменились. Повторите подключение."}
                return@withLock selected
            }
            val (creds,expiry)=allocation
            require(GraphiteConfig.get(context).subscription.value==link){"Подписка изменилась. Повторите подключение."}
            cachedLink=link;cached=creds;cachedUntil=expiry
            val found=creds.filterKeys{it in hashes}
            require(found.isNotEmpty()){"Администратор изменил подписку. Отключите VPN и подключитесь заново."}
            found
        }
    }
}

/** Administrator-only endpoints. Session cookies are sent only to the pinned own VPS. */
object GraphiteServerVkAdmin {
    internal suspend fun request(server:ManagedServer,path:String,form:FormBody?=null):JSONObject=withContext(Dispatchers.IO){
        require(server.adminApiToken.isNotBlank()&&server.adminCertPin.isNotBlank()){"Сначала подключите защищённую админку"}
        val host=if(server.ip.contains(':'))"[${server.ip}]" else server.ip
        val request=Request.Builder().url("https://$host:56002/admin/vk/$path")
            .header("Authorization","Bearer ${server.adminApiToken}")
            .apply{if(form!=null)post(form)}.build()
        GraphiteHttps.brokerClient(server.adminCertPin).newCall(request).awaitGraphiteResponse().use{r->
            val source=r.body.source();require(source.request(262145).let{source.buffer.size<=262144}){"Слишком большой ответ сервера"}
            val body=runCatching{JSONObject(source.readUtf8())}.getOrNull()
            if(!r.isSuccessful&&r.code !in listOf(401,403,404,410)&&(r.code>=500||body?.optString("error") in setOf("VK_ADMIN_LOGIN_REQUIRED","VK_REAUTH_REQUIRED","VK_INTERACTIVE_AUTH_REQUIRED","VK_RATE_LIMITED","VK_BROKER_BUSY")))throw GraphiteCallUnavailable("Обычные звонки VK на сервере временно недоступны")
            require(r.isSuccessful){when(r.code){
                404->"Этот сервер ещё не поддерживает серверный VK. Для WDTT с локальной админкой обновите только управление через «Проверить / другой сервер». Не переустанавливайте работающий VPN."
                409->"VK требует повторный вход или подтверждение. Завершите официальный вход и повторите сохранение."
                429->"VK ограничил частоту запросов. Подождите и повторите."
                else->"Сервер не подтвердил операцию VK: HTTP ${r.code}"
            }}
            body?:error("Неверный ответ сервера")
        }
    }
    data class SessionStatus(val configured:Boolean,val needsReauth:Boolean,val retryAfter:Int)
    suspend fun sessionStatus(server:ManagedServer):SessionStatus {
        val state=request(server,"status")
        return SessionStatus(state.optBoolean("configured"),state.optBoolean("needsReauth"),state.optInt("retryAfter",0))
    }
    suspend fun status(server:ManagedServer):Boolean=sessionStatus(server).configured
    suspend fun saveSession(context:Context,server:ManagedServer){
        // Only an explicit administrator action opens login. Clear stale local
        // cookies before a fresh official login; saved server session is preserved
        // until the broker validates its replacement.
        withContext(Dispatchers.Main){
            kotlinx.coroutines.suspendCancellableCoroutine<Unit>{cont->
                CookieManager.getInstance().removeAllCookies{
                    CookieManager.getInstance().flush()
                    if(cont.isActive)cont.resumeWith(Result.success(Unit))
                }
            }
        }
        VkAuthWebViewManager.loginOnly(context).getOrThrow()
        val form=withContext(Dispatchers.Main){
            val cm=CookieManager.getInstance()
            FormBody.Builder().add("cookies_vk_ru",cm.getCookie("https://login.vk.ru/").orEmpty())
                .add("cookies_vk_com",cm.getCookie("https://login.vk.com/").orEmpty())
                .add("user_agent",WebSettings.getDefaultUserAgent(context)).build()
        }
        request(server,"session",form)
    }
    suspend fun createCalls(server:ManagedServer,count:Int):List<String>{
        if(count<=0)return emptyList()
        val result=request(server,"calls",FormBody.Builder().add("count",count.coerceIn(1,10).toString()).build())
        val hashes=result.getJSONArray("hashes")
        return (0 until hashes.length()).map{hashes.getString(it)}
    }
}


/** Administrator uses a normal revocable device access, never the server's master password. */
object GraphiteAdminVpn {
    private val mutex=Mutex()
    suspend fun prepareStart(context:Context,onProgress:(String)->Unit={})=mutex.withLock {
        if(GraphiteServerTurn.prepareGuestIfSaved(context,onProgress))return@withLock
        val cfg=GraphiteConfig.get(context)
        val store=ServersStore(context)
        store.migrateLegacyServerIfNeeded()
        val servers=store.servers.first()
        val server=servers.firstOrNull{it.id==cfg.activeServerId.value}?:servers.firstOrNull()
            ?:error("Откройте «Админка» и подключите свой сервер")
        require(server.adminApiToken.isNotBlank()&&server.adminCertPin.isNotBlank()){"Сначала подключите защищённую админку"}
        suspend fun primary(){
            onProgress("Связь с админкой ${server.ip}:56002…")
            val access=GraphiteServerVkAdmin.request(server,"vpn/prepare",FormBody.Builder().build())
            val token=access.optString("subscriptionToken")
            require(token.matches(Regex("[0-9a-f]{64}"))){"Сервер не выдал личный доступ администратора"}
            require(cfg.activeServerId.value.isBlank()||cfg.activeServerId.value==server.id){"Выбран другой сервер. Повторите подключение."}
            require(cfg.vpnSource.value=="admin"){"Профиль VPN изменён. Повторите подключение."}
            onProgress("Загрузка личного доступа с ${server.ip}…")
            GraphiteSubscriptions.import(context,GraphiteAdminApi.subscriptionLink(server,token),adminManaged=true).getOrThrow()
            GraphiteServerTurn.prepareStart(context,onProgress)
        }
        if(cfg.transportProvider.value=="auto"){
            try{primary()}catch(e:CancellationException){throw e}catch(e:Exception){
                if(e.message.orEmpty().contains("подтвердить вход VK",ignoreCase=true)||e.message.orEmpty().contains("VK_ADMIN_LOGIN_REQUIRED")||e.message.orEmpty().contains("VK_REAUTH_REQUIRED"))throw GraphiteCallUnavailable("Вход VK на сервере недоступен")
                throw e
            }
        } else GraphiteBootstrapPolicy.networkFallback(primary={primary()},reserve={GraphiteServerTurn.prepareLocalAdmin(contex        } else GraphiteBootstrapPolicy.networkFallback(primary={primary()},reserve={GraphiteServerTurn.prepareLocalAdmin(context,server,onProgress)})
    }
}
