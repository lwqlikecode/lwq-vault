package com.lwq.baoku.feature.vndb

object VndbRoutes {
    const val Entry = "toolbox/vndb"
    const val Search = "toolbox/vndb/search"
    const val Mine = "toolbox/vndb/mine"
    const val Account = "toolbox/vndb/account"
    const val DetailPattern = "toolbox/vndb/detail/{vnId}"
    val immersiveRoutes: Set<String> = setOf(Entry, Search, Mine, Account, DetailPattern)
    private val VnId = Regex("^v[0-9]+$")

    fun detail(vnId: String): String = "toolbox/vndb/detail/$vnId"
    fun isValidVnId(vnId: String): Boolean = VnId.matches(vnId)
}
