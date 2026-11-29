package com.medlenx.lab.data.repo

import java.util.Locale

/** Exact, case-insensitive lookup of the bundled manufacturer alias table. */
object CompanyAliases {
    fun canonical(name: String?, aliases: Map<String, String>): String = name.orEmpty().trim().let {
        aliases[it.lowercase(Locale.ROOT)] ?: it
    }
}
