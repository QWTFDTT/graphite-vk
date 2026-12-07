package com.wdtt.client

internal object GraphiteBootstrapPolicy {
 fun allowLocal(role:String,source:String,sameHost:Boolean,samePin:Boolean,hasAccess:Boolean,hashCount:Int,hasVk:Boolean):Boolean =
  role=="admin"&&source=="admin"&&sameHost&&samePin&&hasAccess&&hashCount in 1..10&&hasVk
 fun networkFailure(e:Throwable):Boolean = when(e){
  is javax.net.ssl.SSLException->false
  is java.net.SocketTimeoutException,is java.net.ConnectException,is java.net.NoRouteToHostException,is java.net.UnknownHostException->true
  else->false
 }
 fun powerSize(height:Float,showDetails:Boolean):Float=(height-(if(showDetails)292f else 152f)).coerceIn(48f,200f)
}
