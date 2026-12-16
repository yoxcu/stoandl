package de.yoxcu.stoandl.store

import de.yoxcu.stoandl.config.StoandlConfig

/**
 * The answer every store method gives before any other work, and before any I/O, while the store may not be
 * used: `store.enabled` off, or on with no store chosen in `store.sources`. Null when it may.
 * (`StoreSources()`, which only lists the table, is the one method that answers regardless.)
 */
fun storeRefusal(cfg: StoandlConfig): String? = when {
    !cfg.storeEnabled -> "disabled:The app store is off. Turn it on in the Store tab, or: " +
        "stoandl daemon set store.sources core,rebble (or one of them) and stoandl daemon set store.enabled true"
    cfg.storeSources.isEmpty() -> "disabled:No store chosen. Set store.sources to core, rebble or both: " +
        "stoandl daemon set store.sources core,rebble"
    else -> null
}
