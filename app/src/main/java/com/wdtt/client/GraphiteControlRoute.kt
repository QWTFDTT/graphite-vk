package com.wdtt.client

import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import javax.net.SocketFactory

/** Deployment-specific opaque TCP route. TLS still terminates at the pinned own VPS.
 * The relay has no TLS private key and cannot read subscriptions or administrator tokens.
 * Only control HTTPS is routed: VPN/TURN traffic and the peer IP remain unchanged.
 */
internal object GraphiteControlRoute {
    @Volatile var enabled=true
    fun destination(host:String,port:Int):InetSocketAddress? =
        if(enabled&&host=="195.82.146.67"&&port==56002)InetSocketAddress("31.76.39.127",56102) else null
    val socketFactory:SocketFactory=object:SocketFactory(){
        override fun createSocket():Socket=object:Socket(){
            override fun connect(endpoint:SocketAddress?,timeout:Int){
                val address=endpoint as? InetSocketAddress
                val mapped=address?.let{destination(it.hostString,it.port)?:it.address?.hostAddress?.let{h->destination(h,it.port)}}
                super.connect(mapped?:endpoint,timeout)
            }
        }
        override fun createSocket(host:String,port:Int):Socket=createSocket().apply{connect(InetSocketAddress(host,port))}
        override fun createSocket(host:String,port:Int,local:InetAddress,localPort:Int):Socket=createSocket().apply{bind(InetSocketAddress(local,localPort));connect(InetSocketAddress(host,port))}
        override fun createSocket(host:InetAddress,port:Int):Socket=createSocket(host.hostAddress?:error("No address"),port)
        override fun createSocket(host:InetAddress,port:Int,local:InetAddress,localPort:Int):Socket=createSocket(host.hostAddress?:error("No address"),port,local,localPort)
    }
}
