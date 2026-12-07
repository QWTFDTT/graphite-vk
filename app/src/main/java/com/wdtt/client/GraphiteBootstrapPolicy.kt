package com.wdtt.client

internal object GraphiteBootstrapPolicy {
 fun allowLocal(role:String,source:String,sameHost:Boolean,samePin:Boolean,hasAccess:Boolean,hashCount:Int,canAuthenticateVk:Boolean):Boolean =
  role=="admin"&&source=="admin"&&sameHost&&samePin&&hasAccess&&hashCount in 1..10&&canAuthenticateVk
 fun networkFailure(e:Throwable):Boolean {
  val causes=generateSequence(e as Throwable?){it.cause}.take(16).toList()
  if(causes.any{it is javax.net.ssl.SSLException||it is java.util.concurrent.CancellationException})return false
  return causes.any{it is java.net.SocketTimeoutException||it is java.net.ConnectException||it is java.net.NoRouteToHostException||it is java.net.UnknownHostException}
 }
 suspend fun <T> networkFallback(primary:suspend()->T,reserve:suspend()->T):T {
  try{return primary()}catch(e:java.util.concurrent.CancellationException){throw e}catch(e:Exception){if(!networkFailure(e))throw e;return reserve()}
 }
 fun powerSize(height:Float,showDetails:Boolean):Float=(height-(if(showDetails)292f else 152f)).coerceIn(48f,200f)
}
