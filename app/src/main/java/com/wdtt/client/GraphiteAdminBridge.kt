package com.wdtt.client

import android.content.Context
import com.jcraft.jsch.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID

class GraphiteHostTrust(val fingerprint:String):Exception("Подтвердите SSH-ключ сервера")
data class GraphiteServerState(val installed:Boolean,val active:Boolean,val compatible:Boolean,val safeUpgrade:Boolean,val nativeAdmin:Boolean,val arch:String,val token:String,val pin:String,val mainPassword:String,val serverVk:Boolean=false)

object GraphiteAdminBridge {
    private fun quote(s:String)="'"+s.replace("'","'\"'\"'")+"'"
    private fun randomSecret():String {val b=ByteArray(32);SecureRandom().nextBytes(b);return b.joinToString(""){"%02x".format(it)}}
    internal fun session(context:Context,server:ManagedServer):Session {
        val port=server.sshPort.toIntOrNull()?:22
        require(server.ip.isNotBlank()&&port in 1..65535){"Проверьте адрес и SSH-порт"}
        val cfg=GraphiteConfig.get(context);val saved=cfg.sshPin(server.ip,port);var offered:String?=null
        val jsch=JSch()
        jsch.setHostKeyRepository(object:HostKeyRepository {
            override fun check(host:String?,key:ByteArray?):Int {
                if(key==null)return HostKeyRepository.NOT_INCLUDED
                val actual="SHA256:"+android.util.Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(key),android.util.Base64.NO_WRAP).trimEnd('=')
                if(saved==null){offered=actual;return HostKeyRepository.NOT_INCLUDED}
                return if(MessageDigest.isEqual(saved.toByteArray(),actual.toByteArray()))HostKeyRepository.OK else HostKeyRepository.CHANGED
            }
            override fun add(hostkey:HostKey?,ui:UserInfo?){}
            override fun remove(host:String?,type:String?){}
            override fun remove(host:String?,type:String?,key:ByteArray?){}
            override fun getKnownHostsRepositoryID()="Graphite SSH fingerprints"
            override fun getHostKey():Array<HostKey> = emptyArray()
            override fun getHostKey(host:String?,type:String?):Array<HostKey> = emptyArray()
        })
        if(server.sshUseKey)jsch.addIdentity("graphite",server.sshPrivateKey.toByteArray(),null,server.sshKeyPassphrase.takeIf{it.isNotBlank()}?.toByteArray())
        val s=jsch.getSession(server.sshLogin.ifBlank{"root"},server.ip,port)
        if(!server.sshUseKey)s.setPassword(server.sshPassword)
        if(port==22&&server.adminApiToken.isNotBlank()&&server.adminCertPin.isNotBlank()&&GraphiteControlRoute.destination(server.ip,56002)!=null){
            // End-to-end pinned HTTPS CONNECT to this VPS; SSH host-key verification remains unchanged.
            s.setSocketFactory(object:com.jcraft.jsch.SocketFactory {
                override fun createSocket(host:String,port:Int):java.net.Socket {
                    val raw=GraphiteControlRoute.socketFactory.createSocket()
                    try{
                        raw.connect(java.net.InetSocketAddress(host,56002),10000)
                        val tls=GraphiteHttps.client(server.adminCertPin).sslSocketFactory.createSocket(raw,host,56002,true)as javax.net.ssl.SSLSocket
                        tls.soTimeout=15000;tls.startHandshake()
                        val request="CONNECT /admin/ssh HTTP/1.1\r\nHost: $host:56002\r\nAuthorization: Bearer ${server.adminApiToken}\r\nContent-Length: 0\r\n\r\n"
                        tls.outputStream.write(request.toByteArray(Charsets.US_ASCII));tls.outputStream.flush()
                        val header=java.io.ByteArrayOutputStream()
                        while(true){val v=tls.inputStream.read();check(v>=0&&header.size()<8192){"SSH-мост не ответил"};header.write(v);val bytes=header.toByteArray();if(bytes.size>=4&&bytes.takeLast(4)==listOf<Byte>(13,10,13,10))break}
                        val status=header.toString("US-ASCII").lineSequence().first()
                        if(listOf(" 404 "," 405 "," 501 ").any{it in status}){tls.close();return java.net.Socket().apply{connect(java.net.InetSocketAddress(host,port),15000)}}
                        check(status.let{it.startsWith("HTTP/1.1 200 ")||it.startsWith("HTTP/1.0 200 ")}){"Обновите управление VPS: защищённый SSH-мост недоступен"}
                        tls.soTimeout=0;return tls
                    }catch(e:Exception){raw.close();throw e}
                }
                override fun getInputStream(socket:java.net.Socket)=socket.getInputStream()
                override fun getOutputStream(socket:java.net.Socket)=socket.getOutputStream()
            })
        }
        s.setConfig("StrictHostKeyChecking","yes");s.setConfig("PreferredAuthentications",if(server.sshUseKey)"publickey" else "password,keyboard-interactive")
        s.serverAliveInterval=10000;s.serverAliveCountMax=3
        try{s.connect(20000)}catch(e:Exception){s.disconnect();if(offered!=null)throw GraphiteHostTrust(offered!!);throw IllegalStateException(GraphiteRepairPolicy.sshError(generateSequence(e as Throwable?){it.cause}.joinToString(" "){it.message.orEmpty()},saved!=null))}
        return s
    }
    internal fun exec(session:Session,command:String,timeoutMs:Long=30000):String {
        val c=session.openChannel("exec") as ChannelExec
        val out=ByteArrayOutputStream();val err=ByteArrayOutputStream()
        c.setCommand(command);c.setInputStream(null);c.outputStream=out;c.setErrStream(err)
        try {
            c.connect(15000);val end=System.currentTimeMillis()+timeoutMs
            while(!c.isClosed){if(System.currentTimeMillis()>end)error("Операция SSH превысила время ожидания");if(out.size()+err.size()>1048576)error("Слишком большой ответ сервера");Thread.sleep(80)}
            require(c.exitStatus==0){"Команда сервера завершилась с ошибкой ${c.exitStatus}. Настройки не импортированы."}
            return out.toString("UTF-8").trim()
        }finally{c.disconnect()}
    }
    suspend fun inspect(context:Context,server:ManagedServer):GraphiteServerState=withContext(Dispatchers.IO) {
        val s=session(context,server)
        try {
            val script="""
set -eu
installed=false; active=false; compatible=false; native=false; safe=false; servervk=false
if [ -f /usr/local/lib/graphite-control/server.py ] && [ -f /usr/local/lib/graphite-control/graphite_vk.py ]; then grep -q 'server-vk-v1' /usr/local/lib/graphite-control/server.py && servervk=true || true; fi
[ ! -f /usr/local/bin/wdtt-server ] || installed=true
systemctl is-active --quiet wdtt.service && active=true || true
[ ! -S /run/wdtt/admin.sock ] || native=true
if [ -f /usr/local/bin/wdtt-server ]; then
 grep -aq 'graphite-subscription-v1' /usr/local/bin/wdtt-server && compatible=true || true
 if grep -aq 'admin-token-file' /usr/local/bin/wdtt-server && [ ! -d /etc/systemd/system/wdtt.service.d ]; then safe=true; fi
fi
if systemctl is-active --quiet graphite-control.service; then compatible=true; fi
${'$'}compatible && safe=true || true
${'$'}native && safe=true || true
root=/etc/wdtt
if systemctl is-active --quiet graphite-control.service; then root=/etc/graphite-control; fi
token=''; pin=''; main=''
[ ! -f "${'$'}root/admin.token" ] || token=${'$'}(base64 -w0 "${'$'}root/admin.token")
if [ -f "${'$'}root/admin.crt" ]; then pin=sha256/${'$'}(openssl x509 -in "${'$'}root/admin.crt" -outform DER | openssl dgst -sha256 -binary | base64 -w0); fi
if [ -f /etc/wdtt/main.password ]; then main=${'$'}(base64 -w0 /etc/wdtt/main.password)
elif [ -f /etc/wdtt/passwords.json ] && command -v python3 >/dev/null; then main=${'$'}(python3 -c 'import json,base64;print(base64.b64encode(json.load(open("/etc/wdtt/passwords.json")).get("main_password","").encode()).decode())'); fi
printf '{"installed":%s,"active":%s,"compatible":%s,"safe_upgrade":%s,"native":%s,"arch":"%s","token_b64":"%s","pin":"%s","main_b64":"%s","server_vk":%s}' "${'$'}installed" "${'$'}active" "${'$'}compatible" "${'$'}safe" "${'$'}native" "${'$'}(uname -m)" "${'$'}token" "${'$'}pin" "${'$'}main" "${'$'}servervk"
""".trimIndent()
            val o=JSONObject(exec(s,"bash -c ${quote(script)}"))
            GraphiteServerState(o.optBoolean("installed"),o.optBoolean("active"),o.optBoolean("compatible"),o.optBoolean("safe_upgrade"),o.optBoolean("native"),o.optString("arch"),String(android.util.Base64.decode(o.optString("token_b64"),android.util.Base64.DEFAULT)).trim(),o.optString("pin"),String(android.util.Base64.decode(o.optString("main_b64"),android.util.Base64.DEFAULT)).trim(),o.optBoolean("server_vk"))
        }finally{s.disconnect()}
    }
    suspend fun diagnostics(context:Context,server:ManagedServer):String=withContext(Dispatchers.IO){
        val s=session(context,server)
        try{
            val script="""
import json,subprocess,ssl,urllib.request,urllib.error

def run(args):
 try:return subprocess.run(args,stdout=subprocess.PIPE,stderr=subprocess.DEVNULL,text=True,timeout=5).stdout.strip()
 except Exception:return "unavailable"
services={u:run(['systemctl','is-active',u]) for u in ['wdtt.service','graphite-control.service']}
listen=run(['ss','-H','-ltn','sport = :56002'])
ctx=ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT);ctx.check_hostname=False;ctx.verify_mode=ssl.CERT_NONE
# This unauthenticated localhost diagnostic sends no token or cookie.
try:
 with urllib.request.urlopen('https://127.0.0.1:56002/admin/vk/status',context=ctx,timeout=5) as r:code=r.status
except urllib.error.HTTPError as e:code=e.code
except Exception:code=0
space=run(['df','-Pk','/var/lib']).splitlines()
try:free=int(space[-1].split()[3])
except Exception:free=-1
print(json.dumps({'vpn':services['wdtt.service'],'control':services['graphite-control.service'],'listening':bool(listen),'local_http':code,'free_kib':free}))
""".trimIndent()
            val o=JSONObject(exec(s,"python3 -c "+quote(script),40000))
            val vpn=if(o.optString("vpn")=="active")"запущен" else "не запущен"
            val http=o.optInt("local_http")
            "Проверен выбранный сервер ${server.ip} по SSH.\nVPN: $vpn.\nАдминка слушает 56002: ${if(o.optBoolean("listening"))"да" else "нет"}.\nЛокальный HTTPS: ${if(http>0)"HTTP $http" else "не отвечает"}.\nСвободно в /var/lib: ${o.optLong("free_kib")/1024} МБ.\n"+
            if(http in listOf(200,401,403))"Локально админка отвечает. Если с телефона остаётся тайм-аут 56002, проверяйте внешний доступ: сеть телефона и правила VPS. Пароли и ключи этой проверкой не менялись."
            else "На VPS нужно проверить службу и порт админки. Эта диагностика ничего не переустанавливала и не меняла."
        }finally{s.disconnect()}
    }
    suspend fun updateManagement(context:Context,server:ManagedServer,onProgress:(String)->Unit):ManagedServer = withContext(Dispatchers.IO) {
        val before=inspect(context,server)
        require(before.nativeAdmin){"Установка не имеет локальной админки WDTT; автоматическая замена управления остановлена"}
        installControl(context,server,onProgress)
    }
    private suspend fun installControl(context:Context,server:ManagedServer,onProgress:(String)->Unit):ManagedServer {
        val s=session(context,server);val stage="/tmp/graphite-control-"+UUID.randomUUID().toString()
        try {
            require(exec(s,"id -u")=="0"){"Для подключения админки нужен root"}
            exec(s,"umask 077; mkdir -m 700 ${quote(stage)}")
            onProgress("Подключение админки без перезапуска VPN…")
            for(name in listOf("graphite_gateway.py","graphite_vk.py","install_graphite_control.sh")) {
                GraphiteSshUpload.asset(context,s,name,"$stage/$name")
            }
            exec(s,"bash ${quote("$stage/install_graphite_control.sh")} ${quote("$stage/graphite_gateway.py")}",120000)
            val current=inspect(context,server)
            require(current.compatible&&current.pin.isNotBlank()&&current.token.isNotBlank()){"Админка не подтвердила готовность"}
            return server.copy(adminApiToken=current.token,adminCertPin=current.pin,adminPassword=current.mainPassword)
        }finally{runCatching{exec(s,"rm -rf -- ${quote(stage)}",10000)};s.disconnect()}
    }
    suspend fun install(context:Context,server:ManagedServer,upgradeConfirmed:Boolean,onProgress:(String)->Unit):ManagedServer=withContext(Dispatchers.IO) {
        val before=inspect(context,server)
        if(before.nativeAdmin)return@withContext installControl(context,server,onProgress)
        require(!before.installed||before.safeUpgrade){"Нестандартный WDTT: требуется отдельная миграция. Работающий VPN не изменён."}
        require(!before.installed||upgradeConfirmed){"Для обновления существующего WDTT нужно отдельное подтверждение"}
        require(before.arch in listOf("x86_64","aarch64","arm64")){"Поддерживаются VPS x86-64 и ARM64"}
        val s=session(context,server);val stage="/tmp/graphite-"+UUID.randomUUID().toString()
        try {
            require(exec(s,"id -u")=="0"){"Для автоматической установки нужен root. Пароль не передаётся в sudo."}
            exec(s,"umask 077; mkdir -m 700 ${quote(stage)}")
            val token=before.token.ifBlank{randomSecret()};val pass=before.mainPassword.ifBlank{randomSecret()}
            val script=context.assets.open("deploy.sh").bufferedReader().use{it.readText()}
                .replace("/tmp/wdtt-admin.token","$stage/admin.token").replace("/tmp/wdtt-main.password","$stage/main.password")
                .replace("/tmp/wdtt-bot.token","$stage/bot.token").replace("/tmp/wdtt-server","$stage/server")
            onProgress("Загрузка защищённого установщика…")
            fun upload(bytes:ByteArray,name:String){GraphiteSshUpload.bytes(s,bytes,"$stage/$name")}
            upload(script.toByteArray(),"deploy.sh");upload(token.toByteArray(),"admin.token");upload(pass.toByteArray(),"main.password");upload(ByteArray(0),"bot.token")
            val asset=if(before.arch=="x86_64")"server" else "server-arm64"
            GraphiteSshUpload.asset(context,s,asset,"$stage/server",448)
            onProgress(if(before.installed)"Резервная копия и обновление сервера…" else "Установка сервера и защищённой админки…")
            val cmd="""
set -eu
backup=/root/graphite-backup-${UUID.randomUUID()}
mkdir -m 700 "${'$'}backup"
[ ! -d /etc/wdtt ] || cp -a /etc/wdtt "${'$'}backup/wdtt"
[ ! -f /usr/local/bin/wdtt-server ] || cp -a /usr/local/bin/wdtt-server "${'$'}backup/wdtt-server"
[ ! -f /etc/systemd/system/wdtt.service ] || cp -a /etc/systemd/system/wdtt.service "${'$'}backup/wdtt.service"
command -v iptables-save >/dev/null 2>&1 && iptables-save > "${'$'}backup/iptables.rules" || true
if env WDTT_SSH_PORT=${server.sshPort.toIntOrNull()?:22} WDTT_DTLS_PORT=${server.dtlsPort} WDTT_WG_PORT=${server.wgPort} bash ${quote("$stage/deploy.sh")} > ${quote("$stage/install.log")} 2>&1; then
 systemctl is-active --quiet wdtt.service
 printf GRAPHITE_INSTALL_OK
else
 [ ! -f "${'$'}backup/wdtt-server" ] || cp -a "${'$'}backup/wdtt-server" /usr/local/bin/wdtt-server
 [ ! -f "${'$'}backup/wdtt.service" ] || cp -a "${'$'}backup/wdtt.service" /etc/systemd/system/wdtt.service
 [ ! -d "${'$'}backup/wdtt" ] || cp -a "${'$'}backup/wdtt/." /etc/wdtt/
 systemctl daemon-reload
 [ ! -f "${'$'}backup/wdtt.service" ] || systemctl restart wdtt.service
 echo 'GRAPHITE_INSTALL_FAILED'; exit 1
fi
""".trimIndent()
            require(exec(s,"bash -c ${quote(cmd)}",900000).contains("GRAPHITE_INSTALL_OK")){"Установка не подтверждена"}
            onProgress("Установка серверного VK и личных подписок…")
            val managed=installControl(context,server,onProgress)
            val current=inspect(context,managed)
            require(current.compatible&&current.active&&current.serverVk&&current.pin.isNotBlank()){ "Новая версия не подтвердила готовность" }
            managed.copy(adminPassword=pass)
        }finally{runCatching{exec(s,"rm -rf -- ${quote(stage)}",10000)};s.disconnect()}
    }
}
