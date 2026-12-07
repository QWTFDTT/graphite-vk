package com.wdtt.client

import java.net.URI
import java.net.URLEncoder

/** A personal, revocable VPN capability, never an SSH password or administrator token. */
internal object GraphiteOfflineProfile {
    fun create(host:String,password:String,label:String,workers:Int,calls:Int=1,control:String=""):String {
        require(host.isNotBlank()&&host.length<=253&&!host.any{it.isWhitespace()||it in "/\\@?#"}) { "Неверный адрес сервера" }
        val cleanHost=host.trim('[',']');val authority=if(cleanHost.contains(':'))"[$cleanHost]" else cleanHost
        val address=URI("turn://$authority:56000")
        require(!address.host.isNullOrBlank()&&address.userInfo==null)
        require(password.length in 1..1024&&!password.any{it=='\u0000'||it=='\r'||it=='\n'})
        fun enc(value:String)=URLEncoder.encode(value,"UTF-8")
        return "qwdtt://config?peer="+enc("$authority:56000")+"&pass="+enc(password)+"&name="+enc(label.take(80).ifBlank{"Graphite"})+"&workers="+workers.coerceIn(1,8)+"&calls="+calls.coerceIn(1,10)+"&hashes=graphite_teams_guest_v1&provider=teams"+(if(control.isBlank())"" else "&control="+enc(control))
    }
}
