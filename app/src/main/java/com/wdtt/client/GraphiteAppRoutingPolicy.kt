package com.wdtt.client

/** One policy shared by Android raw-TUN, WireGuard and the routing screen. */
data class GraphiteAppRoutePlan(val onlySelected: Boolean, val packages: Set<String>)
data class GraphiteAppRouteSelection(val selected: Set<String>, val forcedVpn: Set<String>)

object GraphiteAppRoutingPolicy {
    fun editedChoice(mode:String,manual:Set<String>,transport:Set<String>,pkg:String):Set<String> {
        val next=choiceDirectPackages(mode,manual,transport).toMutableSet()
        if(pkg !in transport&&!next.add(pkg))next.remove(pkg)
        return next+transport
    }
    fun choiceDirectPackages(mode:String,manual:Set<String>,transport:Set<String>):Set<String> = when(mode) {
        "full" -> transport
        "manual" -> manual + transport
        else -> GraphiteRuApps.packages + transport
    }
    fun choicePlan(mode:String,manual:Set<String>,transport:Set<String>,installed:Set<String>):GraphiteAppRoutePlan =
        GraphiteAppRoutePlan(false,choiceDirectPackages(mode,manual,transport).intersect(installed))

    /** Built-in app policy is immutable. Old whitelist selections are NOT direct exclusions. */
    fun legacyDirectExceptions(selected: Set<String>, wasWhitelist: Boolean): Set<String> =
        if (wasWhitelist) emptySet() else selected

    fun automaticDirectPackages(selected: Set<String>, wasWhitelist: Boolean, transport: Set<String>): Set<String> =
        legacyDirectExceptions(selected, wasWhitelist) + GraphiteRuApps.packages + transport

    fun automaticPlan(selected: Set<String>, wasWhitelist: Boolean, transport: Set<String>, installed: Set<String>): GraphiteAppRoutePlan =
        GraphiteAppRoutePlan(false, automaticDirectPackages(selected, wasWhitelist, transport).intersect(installed))

    fun parse(raw: String): Set<String> = raw.split(',').map(String::trim).filter(String::isNotBlank).toSet()

    fun directPackages(selected: Set<String>, builtInEnabled: Boolean, forcedVpn: Set<String>, transport: Set<String>): Set<String> =
        selected + (if (builtInEnabled) GraphiteRuApps.packages - forcedVpn else emptySet()) + transport

    fun toggle(selected: Set<String>, onlySelected: Boolean, builtInEnabled: Boolean,
               forcedVpn: Set<String>, pkg: String): GraphiteAppRouteSelection {
        val next = selected.toMutableSet()
        val forced = forcedVpn.toMutableSet()
        if (!onlySelected && builtInEnabled && pkg in GraphiteRuApps.packages) {
            val direct = pkg in next || pkg !in forced
            next.remove(pkg)
            if (direct) forced.add(pkg) else forced.remove(pkg)
        } else if (!next.add(pkg)) next.remove(pkg)
        return GraphiteAppRouteSelection(next, forced)
    }

    fun plan(selected: Set<String>, onlySelected: Boolean, builtInEnabled: Boolean,
             forcedVpn: Set<String>, transport: Set<String>, installed: Set<String>): GraphiteAppRoutePlan {
        if (onlySelected) {
            // An explicit "only these via VPN" selection takes priority over the preset.
            val included = (selected - transport).intersect(installed)
            require(included.isNotEmpty()) { "В режиме «Только выбранные» выберите хотя бы одно установленное приложение" }
            return GraphiteAppRoutePlan(true, included)
        }
        return GraphiteAppRoutePlan(false, directPackages(selected, builtInEnabled, forcedVpn, transport).intersect(installed))
    }
}
