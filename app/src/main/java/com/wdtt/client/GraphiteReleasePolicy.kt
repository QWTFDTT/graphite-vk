package com.wdtt.client
import java.net.URI
fun isTrustedGraphiteApkUrl(value:String?):Boolean {
 if(value.isNullOrBlank())return false
 return runCatching {val u=URI(value);u.scheme=="https"&&u.host=="github.com"&&u.userInfo==null&&u.port in listOf(-1,443)&&u.path.startsWith("/QWTFDTT/graphite-vk/releases/download/",ignoreCase=true)&&u.path.endsWith(".apk",ignoreCase=true)&&u.normalize().path==u.path}.getOrDefault(false)
}
fun chooseInstallableGraphiteRelease(releases:List<AppReleaseInfo>,includePrerelease:Boolean):AppReleaseInfo? {
 var best:AppReleaseInfo?=null
 for(release in releases){
  if(release.source!=RemoteVersionSource.Release||!isTrustedGraphiteApkUrl(release.downloadUrl))continue
  if(!includePrerelease&&(release.isPrerelease||release.versionTag.contains('-')))continue
  if(best==null||isNewerVersion(best.versionTag,release.versionTag,true))best=release
 }
 return best
}
