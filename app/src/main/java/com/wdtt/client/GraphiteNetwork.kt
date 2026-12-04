package com.wdtt.client

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException

/** A cancelled operation cancels the underlying socket, not just its UI coroutine. */
internal suspend fun Call.awaitGraphiteResponse():Response=suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { cancel() }
    enqueue(object:Callback {
        override fun onFailure(call:Call,e:IOException) {
            if(cont.isActive)cont.resumeWith(Result.failure(e))
        }
        override fun onResponse(call:Call,response:Response) {
            cont.resume(response,onCancellation={ _,value,_ -> value.close() })
        }
    })
}
