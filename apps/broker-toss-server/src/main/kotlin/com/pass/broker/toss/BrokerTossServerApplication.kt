package com.pass.broker.toss

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication

@SpringBootApplication
class BrokerTossServerApplication

fun main(args: Array<String>) {
    runApplication<BrokerTossServerApplication>(*args)
}
