package com.pass.broker.fake

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication

@SpringBootApplication
class BrokerFakeServerApplication

fun main(args: Array<String>) {
    runApplication<BrokerFakeServerApplication>(*args)
}
