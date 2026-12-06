package phd.nikhil.secondbell.market

/** The last traded price before each lesson starts, in cents. Both exchanges begin from it. */
const val LESSON_REFERENCE_PRICE = 10_000

/**
 * The fixed orders of one lesson, in arrival order. Both exchanges receive the same list, so any
 * difference between their results comes from the rule alone. The two lessons differ only in
 * whether buyers come back after the sell wave.
 *
 * - At 0 ms bids `Bid1` to `Bid9` (IDs 101 to 109) and asks `Ask1` to `Ask3` (IDs 201 to 203) rest.
 * - From 1000 ms sellers `S1` to `S8` (IDs 1 to 8) each sell 200 shares at market, 400 ms apart.
 * - Only if [buyersReturn], buyers `B1` to `B5` (IDs 301 to 305) bid again from 4200 ms, 600 ms
 *   apart.
 */
fun lessonOrders(buyersReturn: Boolean): List<OrderIntent> = buildList {
    addAll(seedBids)
    addAll(seedAsks)
    addAll(sellWave)
    if (buyersReturn) addAll(returningBuyers)
}

/** Limit price to quantity, best bid first. */
private val seedBids = listOf(
    10_000 to 200,
    9_980 to 200,
    9_950 to 200,
    9_900 to 200,
    9_800 to 200,
    9_600 to 200,
    9_400 to 200,
    9_200 to 300,
    9_000 to 2_000,
).mapIndexed { index, (limit, qty) ->
    OrderIntent(
        id = 101 + index,
        trader = "Bid${index + 1}",
        side = Side.BUY,
        qty = qty,
        limit = limit,
        atMs = 0,
    )
}

private val seedAsks = listOf(10_020, 10_050, 10_100).mapIndexed { index, limit ->
    OrderIntent(
        id = 201 + index,
        trader = "Ask${index + 1}",
        side = Side.SELL,
        qty = 300,
        limit = limit,
        atMs = 0,
    )
}

private val sellWave = (1..8).map { n ->
    OrderIntent(
        id = n,
        trader = "S$n",
        side = Side.SELL,
        qty = 200,
        limit = null,
        atMs = 1_000L + 400L * (n - 1),
    )
}

/** Limit price to quantity, in arrival order. */
private val returningBuyers = listOf(
    9_950 to 300,
    9_900 to 300,
    9_880 to 200,
    9_850 to 200,
    9_800 to 200,
).mapIndexed { index, (limit, qty) ->
    OrderIntent(
        id = 301 + index,
        trader = "B${index + 1}",
        side = Side.BUY,
        qty = qty,
        limit = limit,
        atMs = 4_200L + 600L * index,
    )
}
