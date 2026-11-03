package com.groovebox.midi

internal data class DesktopMidiPort(
    val baseId: String,
    val name: String,
    val canInput: Boolean,
    val canOutput: Boolean
)

/**
 * Give duplicate device names a direction suffix. The output-capable endpoint
 * keeps the bare id, so existing output routing survives the addition of an
 * input-only endpoint with the same name (the IAC Driver case).
 */
internal fun assignDesktopMidiIds(ports: List<DesktopMidiPort>): List<String> {
    val groups = LinkedHashMap<String, MutableList<Int>>()
    ports.forEachIndexed { i, port ->
        groups.getOrPut(port.baseId) { mutableListOf() }.add(i)
    }

    val ids = MutableList(ports.size) { "" }
    groups.forEach { (base, indices) ->
        if (indices.size == 1) {
            ids[indices[0]] = base
            return@forEach
        }

        val ordered = indices.sortedWith(
            compareByDescending<Int> { ports[it].canOutput }
                .thenByDescending { ports[it].canInput }
        )
        val used = mutableSetOf<String>()
        ordered.forEachIndexed { rank, index ->
            val port = ports[index]
            val tag = when {
                port.canInput && port.canOutput -> "io"
                port.canInput -> "in"
                else -> "out"
            }
            var id = if (rank == 0) base else "$base|$tag"
            var n = 2
            while (!used.add(id)) {
                id = "$base|$tag$n"
                n++
            }
            ids[index] = id
        }
    }
    return ids
}
