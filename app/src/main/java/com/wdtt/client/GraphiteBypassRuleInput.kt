package com.wdtt.client

import java.net.URI

/** Preserve CIDR masks; stripping /8 silently turned a network into one /32 host. */
object GraphiteBypassRuleInput {
    fun normalize(raw: String): String {
        var value = raw.trim()
        if (value.startsWith("http://", true) || value.startsWith("https://", true)) {
            return runCatching { URI(value).host?.trim()?.trimEnd('.').orEmpty() }.getOrDefault("")
        }
        if ('/' in value && !value.substringBefore('/').matches(Regex("[0-9.*]+"))) {
            value = value.substringBefore('/').trim()
        }
        return value.trimEnd('.')
    }
}
