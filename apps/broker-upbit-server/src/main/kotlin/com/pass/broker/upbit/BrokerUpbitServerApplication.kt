package com.pass.broker.upbit

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication

@SpringBootApplication
class BrokerUpbitServerApplication

fun main(args: Array<String>) {
    runApplication<BrokerUpbitServerApplication>(*args)
}
