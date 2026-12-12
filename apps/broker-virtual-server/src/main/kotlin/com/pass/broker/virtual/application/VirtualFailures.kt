package com.pass.broker.virtual.application

/** A request that cannot be handled at all (HTTP error, 09 6.2). Business refusals are REJECTED results instead. */
class VirtualRequestRefused(val status: Int, val code: String) : RuntimeException(code, null, false, false)
