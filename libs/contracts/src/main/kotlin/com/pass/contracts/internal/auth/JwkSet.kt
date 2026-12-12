package com.pass.contracts.internal.auth

// GET /internal/v1/auth/jwks (02-입구-인증-관리.md 6.2): auth-server's public keys for access tokens.
data class JwkSet(val keys: List<Jwk>)

/** An Ed25519 public key (RFC 8037): `x` is the raw 32-byte key in base64url without padding. */
data class Jwk(
    val kty: String = "OKP",
    val crv: String = "Ed25519",
    val kid: String,
    val x: String,
    val alg: String = "EdDSA",
    val use: String = "sig",
)
