package com.pass.data.flink.application

import com.pass.data.flink.domain.Delay
import com.pass.data.flink.domain.Fill
import com.pass.data.flink.domain.OrderEvent
import com.pass.data.flink.domain.Quote
import com.pass.data.flink.infrastructure.EventParser
import com.pass.data.flink.infrastructure.RawRecord
import org.apache.flink.api.common.functions.OpenContext
import org.apache.flink.api.common.functions.RichFlatMapFunction
import org.apache.flink.metrics.Counter
import org.apache.flink.util.Collector

/**
 * Reads Kafka records into job records (08 7.2). A record that cannot be read, or is another event type of the same
 * topic, is skipped and counted (`skippedRecords`, 08 11.9 `data.flink.record.deserialize_failed`); its text is never
 * logged. Explicit classes, not lambdas: Flink reads the record types from the class signature.
 */
abstract class Parse<T> : RichFlatMapFunction<RawRecord, T>() {
    @Transient private var skipped: Counter? = null

    override fun open(openContext: OpenContext) {
        skipped = runtimeContext.metricGroup.counter("skippedRecords")
    }

    override fun flatMap(record: RawRecord, out: Collector<T>) {
        read(record)?.let(out::collect) ?: skipped?.inc()
    }

    protected abstract fun read(record: RawRecord): T?
}

class ParseQuotes : Parse<Quote>() {
    override fun read(record: RawRecord) = EventParser.quote(record.value, System.currentTimeMillis())
}

class ParseOrders : Parse<OrderEvent>() {
    override fun read(record: RawRecord) = EventParser.order(record.value)
}

class ParseFills : Parse<Fill>() {
    override fun read(record: RawRecord) = EventParser.fill(record.value)
}

class ParseDelays : Parse<Delay>() {
    override fun read(record: RawRecord) = EventParser.delay(record.topic, record.value, record.timestamp)
}
