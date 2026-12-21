package org.hydrogenoid.core.model

/**
 * Automation de vélocité du mode chanson, comme l'`AutomationPath` « velocity » d'Hydrogen
 * (0 à 1,5, 1 par défaut) : x = colonne + part de la colonne déjà jouée, y = facteur.
 * Le moteur natif applique la même courbe (song.h) ; ici pour l'export MIDI et l'interface.
 */
object VelocityAutomation {
    const val MIN = 0f
    const val MAX = 1.5f
    const val DEFAULT = 1f

    /** Points triés par x, un seul par x (le dernier lu l'emporte, comme dans Hydrogen). */
    fun normalize(points: List<Pair<Float, Float>>): List<Pair<Float, Float>> {
        val byX = LinkedHashMap<Float, Float>()
        for ((x, y) in points) if (x.isFinite() && y.isFinite()) byX[x] = y
        return byX.entries.map { it.key to it.value }.sortedBy { it.first }
    }

    /** `AutomationPath::get_value` : 1 sans point, valeur du premier (dernier) point avant (après), linéaire entre deux. */
    fun valueAt(points: List<Pair<Float, Float>>, x: Float): Float {
        if (points.isEmpty()) return DEFAULT
        val p = if (isSortedUnique(points)) points else normalize(points)
        if (x <= p.first().first) return p.first().second
        if (x >= p.last().first) return p.last().second
        var hi = p.indexOfFirst { it.first >= x }
        if (hi <= 0) hi = 1
        val (x1, y1) = p[hi - 1]
        val (x2, y2) = p[hi]
        return y1 + (y2 - y1) * ((x - x1) / (x2 - x1))
    }

    private fun isSortedUnique(points: List<Pair<Float, Float>>): Boolean {
        for (k in 1 until points.size) if (points[k].first <= points[k - 1].first) return false
        return true
    }
}
