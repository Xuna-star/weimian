package com.cleo.cleos.ui.records

import com.cleo.cleos.data.SereinPanel.Entry
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.security.MessageDigest

internal data class MoodItem(val entry: Entry, val key: String, val zone: Int, val hue: Int)

internal fun moodItem(entry: Entry, today: LocalDate): MoodItem {
    val date = runCatching { LocalDate.parse(entry.date.take(10)) }.getOrNull()
    val age = date?.let { ChronoUnit.DAYS.between(it, today) } ?: Long.MAX_VALUE
    val zone = when { age < 3 -> 0; age < 7 -> 1; age < 30 -> 2; else -> 3 }
    val hue = when (entry.badge) {
        "亲昵", "调皮", "柔软" -> 0
        "想念", "疏离", "防备" -> 1
        else -> 2
    }
    val identity = listOf(entry.id, entry.updatedAt, entry.date, entry.title, entry.body).joinToString("\u0000")
    val key = java.math.BigInteger(1, MessageDigest.getInstance("SHA-256").digest(identity.toByteArray())).toString(16)
    return MoodItem(entry, key, zone, hue)
}

internal fun moodDate(value: String): String {
    val m = Regex("^\\d{4}-(\\d{2})-(\\d{2})[ T](\\d{2}):(\\d{2})").find(value) ?: return value
    val (month, day, hour, minute) = m.destructured
    return "${month}月${day}日${hour}时${minute}分"
}

// Fill each physical zone first. Only use overflow positions after all four zones have had their turn.
internal fun moodSlots(items: List<MoodItem>, stars: Set<String>, filtered: Boolean): List<MoodItem?> {
    val shelf = MutableList<MoodItem?>(48) { null }
    val zones = listOf(listOf(5,4,6,3,7,2,8,1,9,0,10), (11..22).toList(), (23..36).toList(), (37..47).toList())
    val spill = mutableListOf<MoodItem>()
    for (item in items.take(48)) {
        val group = if (filtered || item.key in stars) 0 else item.zone
        val slot = zones[group].firstOrNull { shelf[it] == null }
        if (slot == null) spill += item else shelf[slot] = item
    }
    val free = zones.flatten().filter { shelf[it] == null }
    spill.forEachIndexed { i, item -> shelf[free[i]] = item }
    return shelf
}

internal fun moodHit(title: String?, stamp: Int): Int? {
    val fields = title?.split(':') ?: return null
    if (fields.size != 3 || fields[0] != "bottle" || fields[1].toIntOrNull() != stamp) return null
    return fields[2].toIntOrNull()?.takeIf { it in 0..47 }
}
