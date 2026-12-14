package com.pass.data.flink.infrastructure

import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration
import org.apache.flink.api.common.operators.ProcessingTimeService
import org.apache.flink.api.connector.sink2.Sink
import org.apache.flink.api.connector.sink2.SinkWriter
import org.apache.flink.api.connector.sink2.WriterInitContext

/**
 * Writes JSON rows into one ClickHouse table over HTTP (`INSERT … FORMAT JSONEachRow`, 08 4.3). At least once: the
 * buffer is sent at every checkpoint, every [FLUSH_MILLIS] and at [MAX_ROWS]; a row sent twice after a restart is
 * replaced by ReplacingMergeTree. A failed insert is tried three times, then the task fails and restarts from the
 * last checkpoint (08 10장 "ClickHouse 멈춤": back-pressure, nothing lost).
 */
class ClickHouseSink(private val settings: JobSettings, private val table: String) : Sink<String> {
    override fun createWriter(context: WriterInitContext): SinkWriter<String> =
        Writer(settings, table, System.getenv(JobSettings.PASSWORD_ENV).orEmpty(), context.processingTimeService)

    private class Writer(settings: JobSettings, table: String, private val password: String, private val timers: ProcessingTimeService) :
        SinkWriter<String> {
        private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()
        private val user = settings.clickHouseUser
        private val uri = URI.create(settings.clickHouseUrl.trimEnd('/') + "/?date_time_input_format=best_effort&query=" +
            URLEncoder.encode("INSERT INTO $table FORMAT JSONEachRow", StandardCharsets.UTF_8))
        private val buffer = StringBuilder()
        private var rows = 0

        init { schedule() }

        private fun schedule() {
            timers.registerTimer(timers.currentProcessingTime + FLUSH_MILLIS) { send(); schedule() }
        }

        override fun write(element: String, context: SinkWriter.Context) {
            buffer.append(element).append('\n')
            if (++rows >= MAX_ROWS) send()
        }

        override fun flush(endOfInput: Boolean) = send()

        override fun close() = send()

        private fun send() {
            if (rows == 0) return
            val body = buffer.toString()
            var failure: Exception? = null
            repeat(ATTEMPTS) { attempt ->
                try {
                    val response = client.send(request(body), HttpResponse.BodyHandlers.ofString())
                    if (response.statusCode() == 200) { buffer.setLength(0); rows = 0; return }
                    // ClickHouse's answer names the error code only; row text is never logged.
                    failure = IOException("clickhouse insert failed: HTTP ${response.statusCode()} ${response.body().take(200)}")
                } catch (e: IOException) {
                    failure = e
                }
                Thread.sleep(500L * (attempt + 1))
            }
            throw failure ?: IOException("clickhouse insert failed")
        }

        private fun request(body: String) = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(20))
            .header("X-ClickHouse-User", user).header("X-ClickHouse-Key", password)
            .POST(HttpRequest.BodyPublishers.ofString(body)).build()
    }

    private companion object {
        const val serialVersionUID = 1L
        const val FLUSH_MILLIS = 2_000L
        const val MAX_ROWS = 1_000
        const val ATTEMPTS = 3
    }
}
