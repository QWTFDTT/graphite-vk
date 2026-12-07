package com.wdtt.client

import android.content.Context
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.Session
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID

/** Staging-only receiver: no SFTP subsystem and no live VPN file replacement. */
internal object GraphiteSshUploadPolicy {
    fun command(destination:String,sha256:String,mode:Int,id:String):String {
        require(destination.matches(Regex("/(?:tmp/graphite-[A-Za-z0-9-]+|var/lib/graphite-updates/[a-f0-9-]{36})/[A-Za-z0-9._-]+"))) { "Небезопасный путь загрузки" }
        require(destination.substringAfterLast('/') !in setOf(".",".."))
        require(sha256.matches(Regex("[a-f0-9]{64}")))
        require(mode==384||mode==448)
        require(id.matches(Regex("[a-f0-9-]{36}")))
        val part=destination+".part-"+id
        val permissions=if(mode==448)"700" else "600"
        return "set -eu; umask 077; command -v sha256sum >/dev/null 2>&1 || { printf GRAPHITE_UPLOAD_NO_SHA256; exit 69; }; cat > '$part' || { printf GRAPHITE_UPLOAD_WRITE_FAILED; exit 74; }; printf '%s  %s\\n' '$sha256' '$part' | sha256sum -c - >/dev/null || { printf GRAPHITE_UPLOAD_BAD_HASH; exit 65; }; chmod $permissions '$part'; mv -f -- '$part' '$destination'; printf GRAPHITE_UPLOAD_OK"
    }
}

internal object GraphiteSshUpload {
    private fun digest(open:()->InputStream):String {
        val md=MessageDigest.getInstance("SHA-256")
        open().use{input->val b=ByteArray(65536);while(true){val n=input.read(b);if(n<0)break;md.update(b,0,n)}}
        return md.digest().joinToString(""){"%02x".format(it)}
    }
    fun asset(context:Context,session:Session,asset:String,destination:String,mode:Int=384) {
        val open={context.assets.open(asset)}
        upload(session,open,destination,mode,digest(open))
    }
    fun bytes(session:Session,bytes:ByteArray,destination:String,mode:Int=384) {
        val open={bytes.inputStream()}
        upload(session,open,destination,mode,digest(open))
    }
    private fun upload(session:Session,open:()->InputStream,destination:String,mode:Int,sha:String) {
        require(session.isConnected){"SSH-соединение закрыто. Повторите проверку сервера."}
        val c=session.openChannel("exec") as ChannelExec
        val out=ByteArrayOutputStream();val err=ByteArrayOutputStream()
        try {
            open().use{input->
                c.setCommand(GraphiteSshUploadPolicy.command(destination,sha,mode,UUID.randomUUID().toString()))
                c.setInputStream(input,true);c.outputStream=out;c.setErrStream(err)
                c.connect(20000)
                val deadline=System.nanoTime()+180000000000L
                while(!c.isClosed){
                    check(session.isConnected){"SSH-соединение прервано. Серверный VPN не заменён."}
                    check(System.nanoTime()<deadline){"Передача по SSH превысила 3 минуты. Проверьте сеть и повторите. Серверный VPN не заменён."}
                    check(out.size()+err.size()<65536){"Некорректный ответ SSH при передаче файла"}
                    Thread.sleep(80)
                }
                GraphiteRepairPolicy.transferFailure(c.exitStatus,out.toString("UTF-8"),err.toString("UTF-8"))?.let{error(it)}
            }
        } catch(e:InterruptedException){Thread.currentThread().interrupt();throw e}
        catch(e:IllegalStateException){throw e}
        catch(e:Exception){throw IllegalStateException("SSH не завершил передачу файла. Серверный VPN не заменён. Проверьте соединение и повторите.",e)}
        finally{c.disconnect()}
    }
}
