package com.pass.broker.kis

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication

@SpringBootApplication
class BrokerKisServerApplication

fun main(args: Array<String>) {
    runApplication<BrokerKisServerApplication>(*args)
}
