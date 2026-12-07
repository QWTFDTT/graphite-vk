package com.wdtt.client

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

internal object GraphiteGuestLimits {
    suspend fun refresh(context:Context):Boolean=withContext(Dispatchers.IO){
        val cfg=GraphiteConfig.get(context);val link=cfg.subscription.value;val uri=Uri.parse(link)
        if(uri.scheme!="https"||uri.path?.matches(Regex("/sub/[a-f0-9]{64}"))!=true){cfg.limitSyncStatus.value="Офлайн-профиль: сохранённые лимиты. Для удалённого изменения нужен адрес управления в доступе.";return@withContext false}
        val store=SettingsStore(context);val peer=store.peer.first();val password=store.connectionPassword.first()
        val pin=Uri.parse("https://local.invalid/?"+uri.encodedFragment.orEmpty()).getQueryParameter("pin").orEmpty()
        require(pin.startsWith("sha256/")){"В профиле нет отпечатка сервера"}
        try{
            val client=GraphiteHttps.client(pin).newBuilder().callTimeout(2500,TimeUnit.MILLISECONDS).readTimeout(2500,TimeUnit.MILLISECONDS).retryOnConnectionFailure(false).build()
            val url=uri.buildUpon().fragment(null).build().toString()
            client.newCall(Request.Builder().url(url).header("Accept","application/json").build()).awaitGraphiteResponse().use{r->
                require(r.code !in listOf(401,403,404,410)){"Доступ отозван, приостановлен или истёк. Проверьте его в админке."}
                if(!r.isSuccessful){cfg.limitSyncStatus.value="Управление временно недоступно: сохранённые лимиты";return@withContext false}
                val source=r.body.source();require(source.request(262145).let{source.buffer.size<=262144}){"Слишком большой ответ управления"}
                val root=JSONObject(source.readUtf8());val item=root.getJSONArray("profiles").getJSONObject(0)
                val incomingPassword=item.getString("password");val incomingPeer=item.getString("peer")
                require(MessageDigest.isEqual(password.toByteArray(),incomingPassword.toByteArray())&&incomingPeer==peer){"Ключ или сервер профиля изменился. Импортируйте доступ заново."}
                val calls=root.getInt("callLimit");val workers=root.getInt("workersPerCall")
                require(calls in 1..10&&workers in 1..8){"Неподдерживаемые лимиты сервера"}
                require(cfg.subscription.value==link&&store.peer.first()==peer&&store.connectionPassword.first()==password){"Профиль изменился во время обновления"}
                cfg.saveSubscription(link,calls,workers);cfg.setGuestChannels(calls);store.saveVkAccountWorkersPerHash(workers)
                cfg.limitSyncStatus.value="Лимиты получены из админки: $calls × $workers = ${calls*workers} потоков. Применяются при запуске VPN."
                true
            }
        }catch(e:CancellationException){throw e}
        catch(e:SSLException){throw IllegalStateException("Отпечаток или сертификат управления не подтверждён. Доступы не изменены.",e)}
        catch(e:java.io.IOException){cfg.limitSyncStatus.value="Нет связи с управлением: используются сохранённые лимиты. Гостевой VPN доступен.";false}
    }
    fun controlLink(raw:String,peer:String):String? {
        if(raw.isBlank())return null
        val u=URI(raw);val p=URI("turn://$peer")
        require(u.scheme=="https"&&u.userInfo==null&&u.host==p.host&&u.path.matches(Regex("/sub/[a-f0-9]{64}"))&&u.rawFragment.orEmpty().contains("pin=")){"Неверный адрес управления офлайн-профиля"}
        return raw
    }
}
