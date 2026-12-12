package com.pass.instrument.domain

import com.pass.support.persistence.AuditedEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.math.BigDecimal
import java.time.LocalDate

/** One listed (or delisted) instrument. `version` counts content changes and is the event and search version. */
@Entity
@Table(name = "instrument")
class Instrument(
    @Id @Column(name = "instrument_id") val instrumentId: Long,
    val market: String,
    val exchange: String,
    val symbol: String,
) : AuditedEntity() {
    @Column(name = "std_code") var stdCode: String? = null; protected set
    @Column(name = "name_ko") var nameKo: String = ""; protected set
    @Column(name = "name_en") var nameEn: String? = null; protected set
    @Column(name = "instrument_type") var instrumentType: String = ""; protected set
    @Column(columnDefinition = "char(3)") var currency: String = ""; protected set
    @Column(name = "buy_unit_qty", precision = 30, scale = 8) var buyUnitQty: BigDecimal? = null; protected set
    @Column(name = "sell_unit_qty", precision = 30, scale = 8) var sellUnitQty: BigDecimal? = null; protected set
    var listed: Boolean = true; protected set
    @Column(name = "trading_halted") var tradingHalted: Boolean = false; protected set
    @Column(name = "delisted_on") var delistedOn: LocalDate? = null; protected set
    var source: String = ""; protected set
    /** 19-d C-9: Upbit 유의 종목 and the 주의 kinds, comma separated (null when none). */
    var warning: Boolean = false; protected set
    var cautions: String? = null; protected set
    @Column(name = "content_hash", columnDefinition = "char(64)") var contentHash: String = ""; protected set
    var version: Long = 0; protected set

    /** Writes [data] and returns true, or returns false (and writes nothing) when the content is the same. */
    fun apply(data: InstrumentData, source: String, isNew: Boolean): Boolean {
        val hash = data.contentHash
        if (!isNew && hash == contentHash) return false
        stdCode = data.stdCode
        nameKo = data.nameKo
        nameEn = data.nameEn
        instrumentType = data.type.name
        currency = data.exchange.currency
        buyUnitQty = data.buyUnitQty
        sellUnitQty = data.sellUnitQty
        listed = data.listed
        tradingHalted = data.tradingHalted
        delistedOn = data.delistedOn
        warning = data.warning
        cautions = data.cautions.sorted().joinToString(",").ifEmpty { null }
        this.source = source
        contentHash = hash
        if (!isNew) version += 1
        return true
    }
}
