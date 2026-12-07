package com.wdtt.client

import android.content.Context
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.Session
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

internal object GraphiteBackupCrypto {
 private val header="GRAPHITE-USERS-BACKUP-1\n".toByteArray(Charsets.US_ASCII)
 const val LIMIT=8*1024*1024
 fun encrypted(bytes:ByteArray)=bytes.size>=header.size&&bytes.copyOfRange(0,header.size).contentEquals(header)
 private fun key(password:CharArray,salt:ByteArray):ByteArray {val spec=PBEKeySpec(password,salt,210000,256);return try{SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded}finally{spec.clearPassword()}}
 fun seal(data:ByteArray,password:CharArray):ByteArray {
  require(data.size<=LIMIT&&password.size>=10){"Пароль копии должен содержать не менее 10 символов"}
  val salt=ByteArray(16).also{SecureRandom().nextBytes(it)};val iv=ByteArray(12).also{SecureRandom().nextBytes(it)};val raw=key(password,salt)
  return try{val c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.ENCRYPT_MODE,SecretKeySpec(raw,"AES"),GCMParameterSpec(128,iv));c.updateAAD(header);header+salt+iv+c.doFinal(data)}finally{raw.fill(0)}
 }
 fun open(bytes:ByteArray,password:CharArray):ByteArray {
  require(bytes.size<=LIMIT+128){"Слишком большой файл копии"}
  if(!encrypted(bytes)){require(bytes.firstOrNull()?.toInt()==123){"Неизвестный формат копии"};return bytes.copyOf()}
  require(bytes.size>=header.size+44){"Копия повреждена"};val n=header.size;val salt=bytes.copyOfRange(n,n+16);val iv=bytes.copyOfRange(n+16,n+28);val raw=key(password,salt)
  return try{val c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.DECRYPT_MODE,SecretKeySpec(raw,"AES"),GCMParameterSpec(128,iv));c.updateAAD(header);c.doFinal(bytes,n+28,bytes.size-n-28)}catch(e:java.security.GeneralSecurityException){throw IllegalArgumentException("Неверный пароль или повреждённая копия. На сервере ничего не изменено.",e)}finally{raw.fill(0)}
 }
}

internal object GraphiteUserBackup {
 private fun quote(s:String)="'"+s.replace("'","'\"'\"'")+"'"
 private fun get(s:Session,path:String):ByteArray {
  val c=s.openChannel("sftp")as ChannelSftp
  try{c.connect(15000);return c.get(path).use{input->val out=ByteArrayOutputStream();val b=ByteArray(8192);while(true){val n=input.read(b);if(n<0)break;require(out.size()+n<=GraphiteBackupCrypto.LIMIT){"Слишком большой файл копии"};out.write(b,0,n)};out.toByteArray()}}finally{c.disconnect()}
 }
 private suspend fun <T> stage(context:Context,server:ManagedServer,block:suspend(Session,String,()->Unit)->T):T=withContext(Dispatchers.IO){
  val s=GraphiteAdminBridge.session(context,server);val path="/tmp/graphite-users-"+java.util.UUID.randomUUID();var detached=false
  try{
   require(GraphiteAdminBridge.exec(s,"id -u")=="0"){"Для резервной копии пользователей нужен сохранённый root SSH"}
   GraphiteAdminBridge.exec(s,"umask 077; mkdir -m 700 "+quote(path))
   GraphiteSshUpload.asset(context,s,"graphite_users_backup.py","$path/worker.py")
   block(s,path){detached=true}
  }finally{if(!detached)runCatching{GraphiteAdminBridge.exec(s,"rm -rf -- "+quote(path),10000)};s.disconnect()}
 }
 suspend fun export(context:Context,server:ManagedServer):ByteArray=stage(context,server){s,p,_->
  GraphiteAdminBridge.exec(s,"python3 "+quote("$p/worker.py")+" export");get(s,"$p/export.json")
 }
 suspend fun preview(context:Context,server:ManagedServer,data:ByteArray):JSONObject=stage(context,server){s,p,_->
  require(data.size<=GraphiteBackupCrypto.LIMIT);GraphiteSshUpload.bytes(s,data,"$p/payload.json")
  JSONObject(GraphiteAdminBridge.exec(s,"python3 "+quote("$p/worker.py")+" preview"))
 }
 suspend fun restore(context:Context,server:ManagedServer,data:ByteArray):JSONObject=stage(context,server){s,p,detach->
  require(data.size<=GraphiteBackupCrypto.LIMIT);GraphiteSshUpload.bytes(s,data,"$p/payload.json")
  GraphiteAdminBridge.exec(s,"python3 "+quote("$p/worker.py")+" preview")
  detach() // An ambiguous SSH result must never delete an independently running transaction.
  try{GraphiteAdminBridge.exec(s,"python3 "+quote("$p/worker.py")+" start")}catch(e:Exception){throw IllegalStateException("Связь оборвалась при запуске восстановления. Проверьте службы и список пользователей перед повтором.",e)}
  // Detached server transaction survives cancellation/SSH loss. Never remove its stage mid-write.
  var polling=s;val extra=mutableListOf<Session>();val end=android.os.SystemClock.elapsedRealtime()+150000
  try{
   while(android.os.SystemClock.elapsedRealtime()<end){
    delay(1000);currentCoroutineContext().ensureActive()
    val result=try{get(polling,"$p/result.json")}catch(e:com.jcraft.jsch.SftpException){if(e.id!=ChannelSftp.SSH_FX_NO_SUCH_FILE){runCatching{GraphiteAdminBridge.session(context,server)}.getOrNull()?.let{polling=it;extra+=it}};null}catch(e:Exception){runCatching{GraphiteAdminBridge.session(context,server)}.getOrNull()?.let{polling=it;extra+=it};null}
    if(result!=null){val json=JSONObject(String(result,Charsets.UTF_8));runCatching{GraphiteAdminBridge.exec(polling,"rm -rf -- "+quote(p),10000)};check(json.optBoolean("ok")){if(json.optBoolean("manual_recovery_required"))"Автооткат не подтверждён. Проверьте службы VPS через SSH; резерв сохранён в /etc/wdtt/graphite-restore-backups." else "Восстановление не применено. Прежняя база сохранена."};return@stage json}
   }
   error("Ответ потерян. Операция завершается на VPS самостоятельно. Обновите список пользователей; не запускайте повторно до проверки служб.")
  }finally{extra.forEach{it.disconnect()}}
 }
}
