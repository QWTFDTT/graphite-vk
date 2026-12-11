package com.wdtt.client

import android.content.Context
import android.net.ConnectivityManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class GraphiteCallUnavailable(message:String):java.io.IOException(message)
internal object GraphiteTransportPolicy {
 fun shouldReserve(policy:String,active:String,workers:Int,online:Boolean,zeroMs:Long,fatal:Boolean)=policy=="auto"&&active=="calls"&&workers<=0&&online&&zeroMs>=12000&&!fatal
 fun reserveAllowed(e:Throwable):Boolean {
  val chain=generateSequence(e as Throwable?){it.cause}.take(16).toList()
  return chain.none{it is javax.net.ssl.SSLException||it is CancellationException}&&chain.any{it is java.io.IOException}
 }
}
/** Selected policy is persistent; effective provider and reserve choice are connection-local. */
internal object GraphiteTransport {
 private val gate=Mutex();private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
 private var monitor:Job?=null
 @Volatile private var preparedAt=0L
 @Volatile private var preparedSignature=""
 private suspend fun signature(context:Context):String {
  val c=GraphiteConfig.get(context);val s=SettingsStore(context)
  return GraphiteTeamsPolicy.profileKey(s.peer.first(),s.connectionPassword.first())+"|"+c.subscription.value+"|"+c.activeServerId.value+"|"+c.vpnSource.value+"|"+c.role.value+"|"+c.transportProvider.value
 }
 private suspend fun remember(context:Context){preparedSignature=signature(context);preparedAt=android.os.SystemClock.elapsedRealtime()}
 fun cancel(){monitor?.cancel();monitor=null;preparedAt=0L}
 private suspend fun reserve(context:Context,progress:(String)->Unit){
  val c=GraphiteConfig.get(context);c.activeTransport.value="teams"
  c.transportStatus.value="Обычные звонки недоступны — резерв TARVIS / VK Teams"
  progress(c.transportStatus.value)
  check(GraphiteServerTurn.prepareGuestIfSaved(context,progress)){"Для резерва нужен сохранённый личный доступ. Импортируйте подписку."}
  remember(context)
 }
 suspend fun prepare(context:Context,progress:(String)->Unit={})=gate.withLock {
  val c=GraphiteConfig.get(context)
  if(android.os.SystemClock.elapsedRealtime()-preparedAt<10000&&preparedSignature==signature(context))return@withLock
  c.activeTransport.value=if(c.transportProvider.value=="teams")"teams" else "calls"
  c.transportStatus.value=if(c.activeTransport.value=="teams")"TARVIS / VK Teams · выбран вручную" else "Обычные звонки VK · основной"
  if(c.activeTransport.value=="teams"){reserve(context,progress);return@withLock}
  if(c.transportProvider.value=="auto"&&c.subscription.value.startsWith("qwdtt://")&&SettingsStore(context).connectionPassword.first().isNotBlank()){
   // An offline capability does not contain a server broker endpoint.
   reserve(context,progress);return@withLock
  }
  try{
   val prepared=withTimeoutOrNull(if(c.transportProvider.value=="auto")GraphiteFastPolicy.primaryBudget(GraphiteStandby.ready(context)) else 150000L){
    if(graphiteUsesAdminVpn(c.role.value,c.vpnSource.value))GraphiteAdminVpn.prepareStart(context,progress)else GraphiteServerTurn.prepareStart(context,progress)
    true
   }?:false
   if(!prepared){if(c.transportProvider.value!="auto")throw IllegalStateException("Обычные звонки не ответили вовремя");reserve(context,progress)}else remember(context)
  }catch(e:CancellationException){throw e}catch(e:Exception){if(c.transportProvider.value!="auto"||!GraphiteTransportPolicy.reserveAllowed(e))throw e;reserve(context,progress)}
 }
 /** One-way reserve, not a reconnect loop. Stops on user Stop, profile change or fatal access verdict. */
 fun watch(context:Context){
  monitor?.cancel();val app=context.applicationContext
  monitor=scope.launch {
   try {
   val c=GraphiteConfig.get(app)
   if(c.transportProvider.value!="auto"||c.activeTransport.value!="calls")return@launch
   val snapshot=signature(app);var zeroSince=android.os.SystemClock.elapsedRealtime()
   while(isActive&&snapshot==signature(app)&&c.activeTransport.value=="calls"){
    delay(1000)
    if(TunnelManager.diagnostics.value.isFatalPasswordVerdict||TunnelManager.lastFatalError.value.orEmpty().lowercase().let{it.contains("неверный пароль")||it.contains("доступ отозван")||it.contains("доступ истёк")})return@launch
    val online=(app.getSystemService(Context.CONNECTIVITY_SERVICE)as ConnectivityManager).activeNetwork!=null
    if(!online||TunnelManager.activeWorkers.value>0){zeroSince=android.os.SystemClock.elapsedRealtime();continue}
    if(!GraphiteTransportPolicy.shouldReserve(c.transportProvider.value,c.activeTransport.value,TunnelManager.activeWorkers.value,online,android.os.SystemClock.elapsedRealtime()-zeroSince,TunnelManager.diagnostics.value.isFatalPasswordVerdict))continue
    // Do not count partial capacity reduction as a provider failure.
    if(TunnelManager.activeWorkers.value>0)return@launch
    TunnelManager.stop(force=true,preserveGraphiteFallback=true)
    ensureActive()
    gate.withLock{check(signature(app)==snapshot){"Профиль изменился"};withTimeout(180000){reserve(app){}}}
    ensureActive();TunnelControl.startFromSavedSettings(app);return@launch
   }
   }catch(e:CancellationException){throw e}catch(e:Exception){GraphiteConfig.get(app).transportStatus.value="Резерв не запущен: "+(e.message?:"проверьте доступ")}
  }
 }
}
