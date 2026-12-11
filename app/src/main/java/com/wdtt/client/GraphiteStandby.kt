package com.wdtt.client

import android.content.Context
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

internal object GraphiteFastPolicy {
 fun clock(elapsedMs:Long):String {val seconds=elapsedMs.coerceAtLeast(0)/1000;return java.lang.String.format(java.util.Locale.US,"%02d:%02d:%02d",seconds/3600,seconds/60%60,seconds%60)}
 fun primaryBudget(ready:Boolean)=if(ready)8000L else 15000L
 fun guestAliases(count:Int):List<String> {require(count in 1..10);return (0 until count).map{if(it==0)"graphite_teams_guest_v1" else "graphite_teams_guest_${it+1}_v1"}}
 fun fresh(expiresAt:Long,now:Long)=expiresAt>now+60000
}

/** One encrypted provider-state reservation per personal profile; no shared password/call pool. */
internal object GraphiteStandby {
 private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
 private var job:Job?=null
 @Volatile private var profile=""
 @Volatile private var allocation:GraphiteTeams.Allocation?=null
 private var attemptedProfile=""
 private var attemptedAt=0L
 val status=MutableStateFlow("Личный резерв — ожидание профиля")
 private suspend fun identity(context:Context):String {val s=SettingsStore(context);val peer=s.peer.first();val key=s.connectionPassword.first();return if(peer.isBlank()||key.isBlank())"" else GraphiteTeamsPolicy.profileKey(peer,key)}
 suspend fun ready(context:Context):Boolean {val id=identity(context);return id.isNotBlank()&&id==profile&&allocation?.let{GraphiteFastPolicy.fresh(it.expiresAt,System.currentTimeMillis())}==true}
 fun take(expectedProfile:String):GraphiteTeams.Allocation? {
  val saved=allocation
  return if(profile==expectedProfile&&saved!=null&&GraphiteFastPolicy.fresh(saved.expiresAt,System.currentTimeMillis()))saved else null
 }
 fun request(context:Context){synchronized(this){
  if(job?.isActive==true)return
  val app=context.applicationContext
  job=scope.launch {
   val id=identity(app)
   if(id.isBlank()){status.value="Личный резерв — добавьте доступ";return@launch}
   if(profile==id&&allocation?.let{GraphiteFastPolicy.fresh(it.expiresAt,System.currentTimeMillis())}==true){status.value="Личный резерв готов · быстрый старт";return@launch}
   val now=android.os.SystemClock.elapsedRealtime()
   if(attemptedProfile==id&&now-attemptedAt<300000)return@launch
   attemptedProfile=id;attemptedAt=now;status.value="Подготовка личного резерва…"
   try{
    // Background never acknowledges/replays uncertain writes from an earlier operation.
    val value=GraphiteTeams.fetch(app,id,false,0)
    if(identity(app)!=id)return@launch
    allocation=value;profile=id;status.value="Личный резерв готов · быстрый старт"
   }catch(e:CancellationException){throw e}catch(_:Exception){status.value="Резерв подготовится при подключении"}
  }
 }}
}
