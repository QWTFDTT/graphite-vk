package com.wdtt.client
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
object GraphiteUpdateInstaller {
 private fun prefs(c:Context)=c.getSharedPreferences("graphite-update-install",Context.MODE_PRIVATE)
 fun begin(context:Context,file:File):Boolean {
  val directory=File(context.cacheDir,"updates").canonicalFile
  require(file.canonicalFile.parentFile==directory&&file.isFile){"Файл обновления недоступен"}
  GraphiteUpdateSecurity.requireTrustedApk(context,file)
  if(Build.VERSION.SDK_INT>=26&&!context.packageManager.canRequestPackageInstalls()){
   prefs(context).edit().putString("pending",file.absolutePath).apply()
   context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));return false
  }
  prefs(context).edit().remove("pending").apply()
  val uri=FileProvider.getUriForFile(context,"${context.packageName}.fileprovider",file)
  context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION));return true
 }
 fun resumeIfAllowed(context:Context){
  val path=prefs(context).getString("pending",null)?:return
  if(Build.VERSION.SDK_INT>=26&&!context.packageManager.canRequestPackageInstalls())return
  runCatching{begin(context,File(path))}.onFailure{prefs(context).edit().remove("pending").apply();android.widget.Toast.makeText(context,it.message?:"Повторите загрузку обновления",android.widget.Toast.LENGTH_LONG).show()}
 }
}
