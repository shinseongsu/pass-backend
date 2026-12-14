package com.pass.insight.application

import com.pass.support.logging.field
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/**
 * Log events of 07 C11 (`insight.*`) with IDs, sources, codes and counts only. Never the DART key, the User-Agent or a
 * filing's text.
 */
@Component
class InsightLog {
    private val log = LoggerFactory.getLogger("insight")

    fun info(event: String, vararg fields: Pair<String, Any?>) = write(false, event, fields)

    fun warn(event: String, vararg fields: Pair<String, Any?>) = write(true, event, fields)

    private fun write(warn: Boolean, event: String, fields: Array<out Pair<String, Any?>>) {
        var builder = (if (warn) log.atWarn() else log.atInfo()).field("event", event)
        fields.forEach { (key, value) -> if (value != null) builder = builder.field(key, value) }
        builder.log(event)
    }
}

/** A request that cannot be answered (HTTP status, code, plain sentence for the screen). */
class InsightFailure(val status: Int, val code: String, override val message: String) : RuntimeException(message, null, false, false)

/** `pass.insight.*` as the services see it. */
data class InsightSettings(
    val dartLookbackDays: Long = 7,
    val dartMaxPages: Int = 30,
    val companyCallsPerRun: Int = 50,
    val edgarLookbackDays: Long = 30,
    val edgarCompaniesPerRun: Int = 100,
    val searchCacheSeconds: Long = 300,
    val rankingCacheSeconds: Long = 30,
    /**
     * Sources whose collected text is shown to users. DART stays out until the user decides (07 E 사용자 결정 3: DART 원문은
     * 개인 로컬 저장만, 재배포 안 함): its filings show title, company, day and the DART link; the text is only searched.
     */
    val textShownSources: Set<String> = setOf("EDGAR"),
    /** 사용자 결정 07 E-6: Mongo 원문 1년. Search rows and graph documents go with it. */
    val keepDays: Long = 365,
)
