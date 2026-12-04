package com.wdtt.client

/** Explicit, opt-in direct routes, not a claim to cover every Russian service.
 * Updated 2026-12-04. Exact domain roots; the existing resolver refreshes their A records.
 * User rules are preserved when the preset is toggled.
 */
object GraphiteRfRules {
    val domains=listOf("gosuslugi.ru","esia.gosuslugi.ru","www.gosuslugi.ru","nalog.gov.ru","lkfl2.nalog.ru","sberbank.ru","online.sberbank.ru","sberbank.com","tbank.ru","www.tbank.ru","tinkoff.ru","alfabank.ru","online.alfabank.ru","vtb.ru","online.vtb.ru","ozon.ru","www.ozon.ru","wildberries.ru","www.wildberries.ru","ya.ru","yandex.ru","www.avito.ru","avito.ru","mos.ru","www.mos.ru","rzd.ru","www.rzd.ru")
    fun isEnabled(raw:String)=domains.all { it in raw.lineSequence().map(String::trim).toSet() }
    fun apply(raw:String,enabled:Boolean):String {
        val lines=raw.lines().map(String::trim).filter(String::isNotBlank)
        return (if(enabled)lines+domains else lines.filterNot { it in domains }).distinct().joinToString("\n")
    }
}
