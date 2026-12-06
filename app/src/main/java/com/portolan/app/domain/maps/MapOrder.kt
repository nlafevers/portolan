package com.portolan.app.domain.maps

/**
 * The user's map order: the order of the map list, top first, which is also the stacking order
 * where sheets overlap (the top of the list is drawn on top). Stored as keys (each PDF's SHA-256)
 * in `Settings.mapOrder`. Pure, no Android.
 */
object MapOrder {

    /**
     * [items] in the stored [order]. Items whose key is not in [order] (maps added since the
     * last reorder) come first, keeping their order in [items]; keys in [order] that match no
     * item (deleted maps) are ignored.
     */
    fun <T> arrange(items: List<T>, order: List<String>, key: (T) -> String): List<T> {
        val rank = HashMap<String, Int>(order.size)
        order.forEachIndexed { i, k -> rank.putIfAbsent(k, i) }
        val (unranked, ranked) = items.partition { key(it) !in rank }
        return unranked + ranked.sortedBy { rank.getValue(key(it)) }
    }

    /** [list] with the item at [from] moved to index [to]; unchanged when either is out of range. */
    fun <T> move(list: List<T>, from: Int, to: Int): List<T> {
        if (from !in list.indices || to !in list.indices || from == to) return list
        return list.toMutableList().apply { add(to, removeAt(from)) }
    }
}
