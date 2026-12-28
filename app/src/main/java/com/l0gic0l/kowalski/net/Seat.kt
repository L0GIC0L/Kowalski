package com.l0gic0l.kowalski.net

import com.l0gic0l.kowalski.game.Ask
import com.l0gic0l.kowalski.game.Show
import java.io.File
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/** A place at a show, the host's or a guest's. The screens need not know which. */
interface Seat {
    val me: String
    val hosting: Boolean
    /** Null until the host has let the person in. */
    val show: StateFlow<Show?>
    /** What is wrong with the connection; null while all is well. */
    val trouble: StateFlow<String?>
    /** True once there is no way back into the show. */
    val over: StateFlow<Boolean>
    /** Cheers of others, as emoji. */
    val cheers: SharedFlow<String>
    /** The host's clock, in ms. */
    fun now(): Long
    fun ask(ask: Ask)
    /** Fetches the file [name] from the host. */
    suspend fun get(name: String, to: File, onPart: (Float) -> Unit = {})
    /** Hands the file [name] to the host. */
    suspend fun put(name: String, file: File, onPart: (Float) -> Unit = {})
    fun close()
}
