package com.pass

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication
import io.github.cdimascio.dotenv.Dotenv
import java.nio.file.Path

@SpringBootApplication
class PassApplication

fun main(args: Array<String>) {
    val projectRoot = Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize()
    val dotenv = Dotenv.configure().directory(projectRoot.toString()).filename(".env")
        .ignoreIfMissing().ignoreIfMalformed().load()
    dotenv.entries().forEach { entry ->
        if (System.getenv(entry.key) == null) System.setProperty(entry.key, entry.value)
    }
    runApplication<PassApplication>(*args)
}
