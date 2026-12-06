package com.wdtt.client

/** Presentation-only filtering; it never mutates stored routing or changes VPN policy. */
fun graphiteRoutingAppDirect(pkg:String,selected:Set<String>,onlySelected:Boolean,transport:Set<String>):Boolean =
    pkg in transport || if(onlySelected)pkg !in selected else pkg in selected

fun graphiteRoutingListVisible(name:String,pkg:String,system:Boolean,query:String,showSystem:Boolean,relevant:Boolean,direct:Boolean,filter:Int):Boolean {
    if(system&&!showSystem&&!relevant)return false
    val search=query.trim()
    if(!name.contains(search,true)&&!pkg.contains(search,true))return false
    return when(filter) { 1->direct; 2->!direct; else->true }
}
