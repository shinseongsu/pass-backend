package com.pass.instrument.presentation

import com.pass.instrument.application.CalendarService
import com.pass.instrument.application.HolidayFile
import com.pass.instrument.application.ImportService
import com.pass.instrument.application.InstrumentService
import com.pass.instrument.application.port.SearchSetup
import com.pass.instrument.domain.CalendarMarket
import com.pass.support.logging.field
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.LocalDate
import kotlin.system.exitProcess
import org.slf4j.LoggerFactory
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.stereotype.Component

/**
 * On start: make sure the search index exists, and fill missing calendar days of this and next year with the weekday
 * guess (holidays stay to be typed in). With `--pass.command=...` it runs one local command instead and exits.
 */
@Component
class StartupAndCommands(
    private val instruments: InstrumentService,
    private val calendar: CalendarService,
    private val imports: ImportService,
    private val searchSetup: SearchSetup,
    private val clock: Clock,
) : ApplicationRunner {
    private val log = LoggerFactory.getLogger("instrument")

    override fun run(args: ApplicationArguments) {
        val command = args.getOptionValues("pass.command")?.firstOrNull()
        if (command == null) return startup()
        val code = try {
            when (command) {
                "import-instruments" -> {
                    val file = Path.of(option(args, "file"))
                    val report = Files.newBufferedReader(file).use { imports.importCsv(it) }
                    println("추가 ${report.added}, 변경 ${report.changed}, 그대로 ${report.unchanged}, 거절 ${report.rejected.size}")
                    report.rejected.take(50).forEach { println("  - $it") }
                }
                "import-holidays" -> {
                    val result = Files.newBufferedReader(Path.of(option(args, "file"))).use { HolidayFile.read(it) }
                    // All or nothing: a file with any bad line changes nothing.
                    require(result.rejected.isEmpty()) {
                        "잘못된 줄 ${result.rejected.size}개, 아무것도 넣지 않았습니다\n" + result.rejected.take(50).joinToString("\n") { "  - $it" }
                    }
                    val changed = calendar.importDays(result.entries)
                    println("읽은 날 ${result.entries.size}, 바뀐 날 $changed, 그대로 ${result.entries.size - changed}")
                }
                "generate-calendar" -> {
                    val market = CalendarMarket.of(option(args, "market")) ?: throw IllegalArgumentException("--market is DOMESTIC or US")
                    println("추가한 날: ${calendar.generate(market, option(args, "year").toInt())}")
                }
                "reindex-search" -> { searchSetup.ensure(); println("다시 색인한 종목: ${instruments.reindex()}") }
                else -> throw IllegalArgumentException("unknown command: $command (import-instruments, import-holidays, generate-calendar, reindex-search)")
            }
            0
        } catch (failure: IllegalArgumentException) {
            System.err.println("실패: ${failure.message}")
            1
        } catch (failure: java.io.IOException) {
            System.err.println("실패: 파일을 읽지 못했습니다 (${failure.javaClass.simpleName}: ${failure.message})")
            1
        }
        exitProcess(code)
    }

    private fun startup() {
        searchSetup.ensure()
        val year = LocalDate.now(clock).year
        for (market in CalendarMarket.entries) for (y in listOf(year, year + 1)) {
            val added = calendar.generate(market, y)
            if (added > 0) log.atInfo().field("event", "instrument.calendar.generated").field("result", "ok").field("market", market.name)
                .field("year", y).field("count", added).log("instrument.calendar.generated")
        }
    }

    private fun option(args: ApplicationArguments, name: String): String =
        args.getOptionValues(name)?.firstOrNull()?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("--$name is required")
}
