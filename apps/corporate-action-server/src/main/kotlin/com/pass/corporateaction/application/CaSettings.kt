package com.pass.corporateaction.application

/** `pass.corporate-action.*` values the services use. [extraSymbols]: symbols watched even when nobody holds them (local tests). */
data class CaSettings(val lookbackDays: Long, val extraSymbols: Map<String, List<String>> = emptyMap())
