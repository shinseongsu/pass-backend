package com.pass.broker.fake.presentation

import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** Control API for the fake KIS WebSocket (06 12-1). 127.0.0.1 only, like the other fake controls. */
@RestController
@RequestMapping("/internal/v1/admin/fake/ws")
class FakeWsAdminController(private val websocket: FakeKisWebSocket) {
    /** Closes every socket so broker-kis's reconnect and re-subscription can be watched. */
    @PostMapping("/disconnect")
    fun disconnect(): Map<String, Int> = mapOf("closed" to websocket.disconnectAll())

    /** How many PINGPONG answers (pong frames) came back. */
    @GetMapping("/pongs")
    fun pongs(): Map<String, Long> = mapOf("pongs" to websocket.pongs.get())
}
