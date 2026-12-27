package io.github.jazztong.cocam.cloud

/** OpenAI lists its best models first. The small and quick ones are called Luna, whatever their number. */
internal fun <T> List<T>.quickestFirst(name: (T) -> String) = sortedBy { "luna" !in name(it).lowercase() }
