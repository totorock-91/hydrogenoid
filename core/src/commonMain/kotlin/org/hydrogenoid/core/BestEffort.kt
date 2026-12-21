package org.hydrogenoid.core

import kotlin.coroutines.cancellation.CancellationException

/**
 * Exécute [block] en ignorant volontairement son échec : fermeture, nettoyage, cache, miroir du
 * journal. Contrairement à `runCatching`, l'annulation d'une coroutine n'est jamais avalée.
 */
inline fun bestEffort(block: () -> Unit) {
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        // Sans conséquence : opération de confort.
    }
}
