package com.roombuilder.app.export

/**
 * Hebrew names for parts, for the printed materials list. Whole names only: word-by-word translation gets
 * Hebrew wrong (the adjective follows the noun and agrees with it), so a name not known here stays in English.
 * Covers every template part and the names Claude commonly gives; "Shelf 2", "Left side" and
 * "Back panel (2 pieces)" are made from the name they're built on.
 */
object HebrewNames {

    private val NAMES: Map<String, String> = mapOf(
        // carcasses: bookcase, cabinet, wardrobe
        "side" to "דופן",
        "sides" to "דפנות",
        "top" to "תקרה",
        "bottom" to "תחתית",
        "base" to "בסיס",
        "plinth" to "צוקל",
        "plinth front" to "צוקל קדמי",
        "plinth rear rail" to "צוקל אחורי",
        "plinth back" to "צוקל אחורי",
        "kickboard" to "צוקל",
        "kick plate" to "צוקל",
        "toe kick" to "צוקל",
        "divider" to "מחיצה",
        "partition" to "מחיצה",
        "shelf" to "מדף",
        "shelves" to "מדפים",
        "extra shelf" to "מדף נוסף",
        "fixed shelf" to "מדף קבוע",
        "adjustable shelf" to "מדף מתכוונן",
        "hat shelf" to "מדף עליון",
        "top shelf" to "מדף עליון",
        "lower shelf" to "מדף תחתון",
        "bottom shelf" to "מדף תחתון",
        "middle shelf" to "מדף אמצעי",
        "shelf layer" to "שכבת מדף",
        "wall shelf" to "מדף קיר",
        "floating shelf" to "מדף צף",
        "door" to "דלת",
        "doors" to "דלתות",
        "back" to "גב",
        "back panel" to "גב",
        "front" to "חזית",
        "panel" to "לוח",
        "face frame" to "מסגרת חזית",
        "lid" to "מכסה",
        "top panel" to "לוח עליון",
        "bottom panel" to "לוח תחתון",
        "side panel" to "לוח צד",
        "end panel" to "לוח צד",
        "filler" to "פס השלמה",
        "filler strip" to "פס השלמה",
        "cornice" to "כרכוב",
        // drawers
        "drawer front" to "חזית מגירה",
        "drawer side" to "דופן מגירה",
        "drawer sides" to "דפנות מגירה",
        "drawer back" to "גב מגירה",
        "drawer bottom" to "תחתית מגירה",
        "drawer base" to "תחתית מגירה",
        // desks and tables
        "top layer" to "שכבת משטח",
        "tabletop" to "משטח שולחן",
        "table top" to "משטח שולחן",
        "desk top" to "משטח שולחן",
        "desktop" to "משטח שולחן",
        "worktop" to "משטח עבודה",
        "countertop" to "משטח",
        "leg" to "רגל",
        "legs" to "רגליים",
        "leg panel" to "דופן רגל",
        "modesty panel" to "פאנל הסתרה",
        "apron" to "סינר",
        "rail" to "קורה",
        "rear rail" to "קורה אחורית",
        "back rail" to "קורה אחורית",
        "front rail" to "קורה קדמית",
        "side rail" to "קורה צדדית",
        "top rail" to "קורה עליונה",
        "bottom rail" to "קורה תחתונה",
        "middle rail" to "קורה אמצעית",
        "long rail" to "קורה ארוכה",
        "short rail" to "קורה קצרה",
        "cross rail" to "קורה רוחבית",
        "crosspiece" to "קורה רוחבית",
        "stretcher" to "קורת חיזוק",
        "stile" to "קורה אנכית",
        "upright" to "עמוד",
        "post" to "עמוד",
        "frame" to "מסגרת",
        "brace" to "חיזוק",
        "diagonal brace" to "חיזוק אלכסוני",
        "batten" to "פס",
        "cleat" to "פס תמיכה",
        "support" to "תמיכה",
        "joist" to "קורה",
        "beam" to "קורה",
        // seats, benches, beds
        "seat" to "מושב",
        "bench seat" to "מושב ספסל",
        "seat board" to "לוח מושב",
        "backrest" to "משענת גב",
        "back rest" to "משענת גב",
        "armrest" to "משענת יד",
        "arm rest" to "משענת יד",
        "headboard" to "ראש מיטה",
        "footboard" to "לוח רגליים",
        "bed base" to "בסיס מיטה",
        "mattress support" to "בסיס מזרן",
        "mattress base" to "בסיס מזרן",
        "slat" to "רפפה",
        "slats" to "רפפות",
        "guard rail" to "מעקה",
        "safety rail" to "מעקה",
        "ladder" to "סולם",
        "ladder rung" to "שלב סולם",
        "rung" to "שלב",
        // stairs
        "tread" to "שלח",
        "treads" to "שלחים",
        "riser" to "רום",
        "risers" to "רומים",
        "stringer" to "קורת נשיאה",
        "stringers" to "קורות נשיאה",
        "landing" to "פודסט",
        "handrail" to "מאחז יד",
        "baluster" to "עמודון",
        "newel post" to "עמוד ראשי",
        // boxes
        "box side" to "דופן ארגז",
        "box front" to "חזית ארגז",
        "box back" to "גב ארגז",
        "box bottom" to "תחתית ארגז",
    )

    private val PIECES = Regex("""^(.*?)\s*\((\d+)\s+pieces?\)$""", RegexOption.IGNORE_CASE)
    private val NUMBERED = Regex("""^(.*?)\s*#?(\d+)$""")
    private val SIDE_WORD = Regex("""^(left|right)\s+(.+)$""", RegexOption.IGNORE_CASE)

    /** The Hebrew for a part name, or null if it isn't known. */
    fun part(name: String): String? {
        val n = name.trim().replace(Regex("\\s+"), " ")
        NAMES[n.lowercase()]?.let { return it }
        PIECES.matchEntire(n)?.let { m -> part(m.groupValues[1])?.let { return "$it (${m.groupValues[2]} חלקים)" } }
        NUMBERED.matchEntire(n)?.let { m -> if (m.groupValues[1].isNotBlank()) part(m.groupValues[1])?.let { return "$it ${m.groupValues[2]}" } }
        SIDE_WORD.matchEntire(n)?.let { m ->
            // "ימין" and "שמאל" follow the noun and need no agreement ("דופן ימין"); "upper", "inner" and the
            // like would, so they aren't made up from parts
            val base = part(m.groupValues[2]) ?: return null
            return "$base ${if (m.groupValues[1].equals("left", ignoreCase = true)) "שמאל" else "ימין"}"
        }
        return null
    }
}
