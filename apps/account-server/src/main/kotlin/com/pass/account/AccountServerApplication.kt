package com.pass.account

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication

// backend/.env is loaded by support-logging (PassEnvironmentPostProcessor), limited to pass.env.allowed.
@SpringBootApplication
class AccountServerApplication

fun main(args: Array<String>) {
    runApplication<AccountServerApplication>(*args)
}
