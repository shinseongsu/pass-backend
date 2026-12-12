package com.pass.broker.virtual

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication

@SpringBootApplication
class BrokerVirtualApplication

fun main(args: Array<String>) {
    runApplication<BrokerVirtualApplication>(*args)
}
