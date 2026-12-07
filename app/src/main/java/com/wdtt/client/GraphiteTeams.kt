package com.wdtt.client

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom

/** No VPS request: the native helper only contacts fixed VK Teams/OK HTTPS services. */
internal object GraphiteTeams {
    data class Allocation(val creds:VkTurnCreds,val expiresAt:Long)
    private fun storageKey(context:Context,profile:String):String=synchronized(this){
        val prefs=context.getSharedPreferences("graphite-teams-keys",Context.MODE_PRIVATE)
        val secure=SecureStringStore(context)
        val saved=prefs.getString(profile,null)
        if(saved!=null)return@synchronized secure.decrypt(saved)?:error("Не удалось открыть защищённое хранилище VK Teams. Данные не сброшены.")
        val key=ByteArray(32).also{SecureRandom().nextBytes(it)}
        val encoded=Base64.encodeToString(key,Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        check(prefs.edit().putString(profile,secure.encrypt(encoded)).commit()){"Не удалось сохранить ключ VK Teams"}
        encoded
    }
    suspend fun fetch(context:Context,profile:String,explicit:Boolean,groupIndex:Int=0):Allocation=withContext(Dispatchers.IO){
        require(groupIndex in 0..9)
        require(profile.matches(Regex("[a-f0-9]{64}")))
        val root=File(context.noBackupFilesDir,"graphite-teams").apply{mkdirs();setReadable(false,false);setWritable(false,false);setExecutable(false,false);setReadable(true,true);setWritable(true,true);setExecutable(true,true)}
        val out=File.createTempFile("result-",".json",root)
        val err=File.createTempFile("status-",".txt",root)
        val binary=File(context.applicationInfo.nativeLibraryDir,"libclient.so")
        val process=ProcessBuilder(binary.absolutePath,"-graphite-teams-helper",File(root,"$profile.enc").absolutePath,if(explicit)"explicit" else "background",groupIndex.toString())
            .directory(context.filesDir).redirectOutput(out).redirectError(err).apply{environment()["LD_LIBRARY_PATH"]=context.applicationInfo.nativeLibraryDir}.start()
        try{
            process.outputStream.bufferedWriter().use{it.write(storageKey(context,profile));it.newLine()}
            withTimeout(85000L){while(process.isAlive){ensureActive();require(out.length()<=262144&&err.length()<=262144){"Слишком большой ответ VK Teams"};delay(100)}}
            require(out.length() in 1..262144){"VK Teams: вспомогательный процесс не вернул ответ"}
            val json=JSONObject(out.readText())
            require(process.exitValue()==0&&json.optBoolean("ok")){GraphiteTeamsPolicy.failure(json.optString("code"),json.optString("stage"))}
            val user=json.getString("u");val pass=json.getString("p");val list=json.getJSONArray("urls")
            require(user.length in 1..4096&&pass.length in 1..8192&&list.length() in 1..32){"VK Teams вернул неверные параметры"}
            val urls=(0 until list.length()).map{list.getString(it)}
            require(urls.all{it.length<=2048&&(it.startsWith("turn:")||it.startsWith("turns:"))}){"VK Teams вернул неверный адрес TURN"}
            val expiry=json.getLong("expiresAt")
            require(GraphiteTeamsPolicy.validExpiry(expiry,System.currentTimeMillis())){"Истёк срок гостевого доступа VK Teams"}
            Allocation(VkTurnCreds(user,pass,urls),expiry)
        }catch(e:kotlinx.coroutines.TimeoutCancellationException){throw IllegalStateException("VK Teams не завершил подготовку за 85 секунд. Запрос к IP VPS не выполнялся.",e)}
        catch(e:CancellationException){throw e}
        finally{if(process.isAlive)process.destroyForcibly();out.delete();err.delete()}
    }
}
