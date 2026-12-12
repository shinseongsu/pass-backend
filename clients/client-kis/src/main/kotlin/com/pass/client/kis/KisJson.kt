package com.pass.client.kis

import java.math.BigDecimal
import tools.jackson.databind.JsonNode

@Suppress("DEPRECATION") // KIS token expires_in is numeric; balance fields are strings.
fun JsonNode.text(key: String): String = get(key)?.asText()?.trim().orEmpty()

fun JsonNode.number(key: String): BigDecimal? = text(key).takeIf { it.isNotBlank() }?.toBigDecimalOrNull()
