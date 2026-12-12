package com.pass.broker.kis

import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest

// Real .env values are never loaded in tests; the internal key is a fixed test value.
@SpringBootTest(properties = ["pass.env.enabled=false", "pass.internal-api.secret=dGVzdC1vbmx5LWludGVybmFsLWtleS0zMi1ieXRlcyE="])
class BrokerKisServerApplicationTests {
    @Test
    fun contextLoads() {
    }
}
