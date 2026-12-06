// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.charge

/**
 * The charging networks the driver can prefer (O205: "betreiber auswahl"; decision 16.11.2026: preferred, others only
 * where none of them is in reach). The operators in the shipped charger list are written in many ways ("EnBW mobility+
 * AG und Co.KG", "EnBW"), so each network is a pattern over the operator's name. Ordered by how many fast chargers of
 * Germany and Denmark they run (assets/navi/fast-chargers.tsv, 16.11.2026).
 */
internal object ChargeNetworks {
    class Network(val id: String, val name: String, private val pattern: Regex) {
        fun runs(operator: String) = pattern.containsMatchIn(operator)
    }

    private fun n(id: String, name: String, rx: String) = Network(id, name, Regex(rx, RegexOption.IGNORE_CASE))

    val ALL = listOf(
        n("enbw", "EnBW", "enbw"), n("shell", "Shell Recharge", "shell"), n("ewe", "EWE Go", "ewe go"),
        n("aral", "Aral pulse", "\\baral\\b|bp europa"), n("allego", "Allego", "allego"), n("pfalzwerke", "Pfalzwerke", "pfalzwerke"),
        n("vattenfall", "Vattenfall InCharge", "vattenfall|incharge"), n("aldi", "ALDI", "aldi"), n("tesla", "Tesla", "tesla"),
        n("ionity", "IONITY", "ionity"), n("eon", "E.ON Drive", "e\\.on"), n("circlek", "Circle K", "circle k"), n("mer", "Mer", "^mer\\b"),
        n("total", "TotalEnergies", "total"), n("clever", "Clever", "clever"), n("comfortcharge", "Comfortcharge", "comfortcharge"),
        n("teag", "TEAG Mobil", "teag"), n("citywatt", "Citywatt", "citywatt"), n("norlys", "Norlys", "norlys"), n("ok", "OK", "^ok\\b"),
        n("fastned", "Fastned", "fastned"), n("jolt", "Jolt", "jolt"), n("electra", "Electra", "electra"), n("jet", "JET", "^jet\\b"),
        n("enercity", "enercity", "enercity"), n("lidl", "Lidl / Kaufland", "lidl|kaufland|schwarz"),
    )

    /** The name to show for a network id, e.g. "TotalEnergies" for "total". */
    fun name(id: String?): String? = id?.let { i -> ALL.firstOrNull { it.id == i }?.name }

    /** The network that runs a charger of [operator], null for the many small ones. */
    fun of(operator: String): String? = if (operator.isBlank()) null else known.getOrPut(operator) { ALL.firstOrNull { it.runs(operator) }?.id ?: NONE }.takeIf { it != NONE }

    /**
     * System I-180: the answer for each operator's name, worked out once - the 21 800 chargers of the list have few
     * names, and 26 patterns for each of them held the screen's thread for seconds.
     */
    private val known = java.util.concurrent.ConcurrentHashMap<String, String>()
    private const val NONE = ""
}
