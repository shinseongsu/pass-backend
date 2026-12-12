package com.pass.instrument

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.context.properties.ConfigurationPropertiesScan
import org.springframework.boot.runApplication

@SpringBootApplication
@ConfigurationPropertiesScan
class InstrumentApplication

fun main(args: Array<String>) {
    runApplication<InstrumentApplication>(*args)
}
