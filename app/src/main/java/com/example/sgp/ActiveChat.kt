package com.example.sgp

/** Which chat is on screen, so its push is not shown on top of itself. */
object ActiveChat {
    @Volatile var key: String? = null
}