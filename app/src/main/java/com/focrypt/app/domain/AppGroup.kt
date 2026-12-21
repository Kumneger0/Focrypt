package com.focrypt.app.domain

import java.util.UUID

data class AppGroup(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val packages: Set<String> = emptySet(),
)
