package de.yoxcu.stoandl.store

import io.rebble.libpebblecommon.metadata.WatchType

/**
 * Which builds a watch runs, by libpebble3's own variant table (`WatchType.getCompatibleAppVariants`): a Time 2
 * (emery) runs emery, basalt, diorite and aplite builds, so an app with only an aplite build fits it. The
 * search filters on [boardsFor] and every row's fit is [fits].
 */
object StoreCompat {
    /** The boards whose builds [w] runs, best first; empty for no watch (no filter). */
    fun boardsFor(w: WatchType?): List<String> = w?.getCompatibleAppVariants()?.map { it.codename }.orEmpty()

    /** Whether [w] runs one of [binaries]; null (unknown) without a watch or when the store didn't list builds. */
    fun fits(w: WatchType?, binaries: List<String>): Boolean? =
        if (w == null || binaries.isEmpty()) null else w.getBestVariant(binaries) != null
}
