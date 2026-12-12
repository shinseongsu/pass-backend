package com.pass.auth.presentation

import com.pass.auth.application.OperatorAdminService
import kotlin.system.exitProcess
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component

/**
 * Server-side commands with no API on purpose (09 16장, 02 14장 결정 3). Run on the server machine with
 * `pnpm auth:command <name> ...` (scripts/server-command.mjs), which starts auth-server without its web port.
 * The password is typed into the terminal and never echoed; the OTP link is printed once for the operator's app.
 */
@Component
@ConditionalOnProperty("pass.command")
class LocalCommands(private val admin: OperatorAdminService) : ApplicationRunner {
    override fun run(args: ApplicationArguments) {
        val command = args.getOptionValues("pass.command")?.firstOrNull()
        val code = try {
            when (command) {
                "create-operator" -> createOperator(option(args, "login-id"), option(args, "name"))
                "unlock-operator" -> admin.unlockOperator(option(args, "login-id")).also { println("잠금을 풀었습니다.") }
                "unlock-user" -> admin.unlockUser(option(args, "email")).also { println("잠금을 풀었습니다.") }
                else -> throw IllegalArgumentException("unknown command: $command (create-operator, unlock-operator, unlock-user)")
            }
            0
        } catch (failure: IllegalArgumentException) {
            System.err.println("실패: ${failure.message}")
            1
        }
        exitProcess(code)
    }

    private fun createOperator(loginId: String, name: String) {
        val password = readSecret("비밀번호 (12자 이상): ")
        require(password == readSecret("비밀번호 다시: ")) { "the two passwords differ" }
        val created = admin.create(loginId, name, password)
        println()
        println("운영자를 만들었습니다: $loginId")
        println("휴대폰 OTP 앱(Google Authenticator 등)에 아래 링크나 비밀값을 등록하세요. 다시 보여 주지 않습니다.")
        println(created.otpUri)
        println("비밀값: ${created.otpSecret}")
    }

    private fun option(args: ApplicationArguments, name: String): String =
        args.getOptionValues(name)?.firstOrNull()?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("--$name is required")

    private fun readSecret(prompt: String): String {
        val console = System.console() ?: throw IllegalArgumentException("run this in a terminal (the password is not echoed)")
        return String(console.readPassword(prompt) ?: CharArray(0))
    }
}
