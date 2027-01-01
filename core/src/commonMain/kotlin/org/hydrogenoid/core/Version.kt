package org.hydrogenoid.core

import kotlin.concurrent.Volatile

object HydrogenoidVersion {
    const val NAME = "0.8.5"

    /** Commit git des sources (« f8d3da2 », « f8d3da2+local » si elles étaient modifiées), donné au démarrage ; vide si inconnu. */
    @Volatile
    var commit: String = ""

    /** Version montrée à l'utilisateur : « 0.8.5 (f8d3da2) ». */
    val label: String get() = if (commit.isEmpty()) NAME else "$NAME ($commit)"
}
