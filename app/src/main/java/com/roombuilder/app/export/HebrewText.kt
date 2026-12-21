package com.roombuilder.app.export

/**
 * Hebrew for the notes, hardware and woods the templates write, for the printed materials list. Text is
 * translated a sentence at a time, with its sizes taken out first: "Fixed 300 mm below the top." is looked up
 * as "Fixed {0} below the top" and comes back as "קבוע 300 מ״מ מתחת לתקרה." A sentence not known here makes
 * the whole text unknown (null); Claude translates those (see engine/Translator).
 */
object HebrewText {

    /** Sentences, hardware names and specs, with each size (a number, maybe "4×40", maybe with its unit) as {n}. */
    private val SENTENCES: Map<String, String> = mapOf(
        // ---- part notes ----
        "Edge band front edge" to "קנט בחזית",
        "Edge band front" to "קנט בחזית",
        "Edge band front and ends" to "קנט בחזית ובקצוות",
        "Edge band all edges" to "קנט בכל הצדדים",
        "Edge band all {0} edges" to "קנט בכל {0} הצדדים",
        "Drill {0} shelf-pin holes every {1}" to "לקדוח חורים של {0} לפיני מדף כל {1}",
        "Drill shelf-pin holes both faces" to "לקדוח חורים לפיני מדף בשני הצדדים",
        "Shelf-pin holes inside" to "חורים לפיני מדף מבפנים",
        "Fits between the sides" to "נכנס בין הדפנות",
        "Fits between the sides, top face at {0}" to "נכנס בין הדפנות, הפאה העליונה בגובה {0}",
        "Under the bottom, flush with the front" to "מתחת לתחתית, בקו החזית",
        "Under the bottom at the back" to "מתחת לתחתית, מאחור",
        "Between bottom and top" to "בין התחתית לתקרה",
        "Between the sides" to "בין הדפנות",
        "Between the sides, on the plinth" to "בין הדפנות, על הצוקל",
        "Adjustable" to "מתכוונן",
        "Adjustable, {0} play, set back {1}" to "מתכוונן, מרווח של {0}, נסוג {1} מהחזית",
        "Screw into sides, top, bottom – it squares the unit" to "להבריג לדפנות, לתקרה ולתחתית – זה מיישר את הגוף",
        "Screw into sides, top, bottom, dividers – it squares the unit" to "להבריג לדפנות, לתקרה, לתחתית ולמחיצות – זה מיישר את הגוף",
        "Screw on every {0}" to "להבריג כל {0}",
        "Set back {0} for toe space" to "נסוג {0} למקום לרגליים",
        "Full overlay" to "חפיפה מלאה",
        "Full overlay, {0} gaps" to "חפיפה מלאה, מרווחים של {0}",
        "{0} hinge cups {1} from edge" to "קדחי צירים של {0} במרחק {1} מהשפה",
        "Fixed {0} below the top" to "קבוע {0} מתחת לתקרה",
        "Glue and screw two layers for a stiff {0} top" to "להדביק ולהבריג שתי שכבות למשטח קשיח בעובי {0}",
        "Flush with the back of the top, {0} in from the front" to "בקו הגב של המשטח, {0} פנימה מהחזית",
        "Between the legs, {0} back from the front edge" to "בין הרגליים, {0} אחורה משפת החזית",
        "Between the legs at the back, under the top" to "בין הרגליים מאחור, מתחת למשטח",
        "Square ends" to "קצוות ישרים",
        "Wide face to the front" to "הפאה הרחבה לחזית",
        "{0} at the top, {1} at {2} from the floor, screwed to the outside of the legs" to
            "{0} למעלה, {1} בגובה {2} מהרצפה, מוברגות לצד החיצוני של הרגליים",
        "Between the long rails at each end" to "בין הקורות הארוכות, בכל קצה",
        "Two layers glued and screwed = {0} top, {1} overhang" to "שתי שכבות מודבקות ומוברגות = משטח בעובי {0}, בליטה של {1}",
        "Notch {0} at each corner around the legs" to "לחרוץ {0} בכל פינה סביב הרגליים",
        "Glue pairs face to face = {0} thick shelves" to "להדביק זוגות פנים אל פנים = מדפים בעובי {0}",
        "Too big for one sheet: cut {0} pieces ({1} along the length × {2} across) and join them over a shelf, divider or batten" to
            "גדול מלוח אחד: לחתוך {0} חלקים ({1} לאורך, {2} לרוחב) ולחבר אותם על מדף, מחיצה או פס",
        // a sloped part's angles (Claude's plans)
        "Slopes at {0}° from level: plumb cuts are at {1}° to its edge, level cuts at {2}°" to
            "שיפוע של {0}° מהאופק: חיתוכים אנכיים ב־{1}° לשפה, חיתוכים אופקיים ב־{2}°",

        // ---- hardware ----
        "Iron-on edge banding" to "קנט להדבקה במגהץ",
        "Wood screws" to "ברגי עץ",
        "Shelf pins" to "פיני מדף",
        "Wood glue" to "דבק נגרים",
        "Back panel screws" to "ברגים לגב",
        "Anti-tip wall brackets + plugs/screws" to "זוויות עיגון לקיר נגד נפילה + דיבלים וברגים",
        "Wall fixing brackets + plugs/screws" to "זוויות לקיבוע לקיר + דיבלים וברגים",
        "Concealed hinges, full overlay, soft-close" to "צירים נסתרים, חפיפה מלאה, טריקה שקטה",
        "Handles or knobs" to "ידיות או כפתורים",
        "Handles" to "ידיות",
        "Hinge screws" to "ברגים לצירים",
        "Wardrobe rail (oval)" to "מוט תלייה לארון (אובלי)",
        "Rail end supports" to "תושבות למוט התלייה",
        "Steel corner brackets" to "זוויות פלדה",
        "Cable grommet" to "מעבר כבלים",
        "Levelling feet or felt pads" to "רגליות פילוס או מדבקות לבד",
        "Structural screws" to "ברגים קונסטרוקטיביים",
        "Hidden floating-shelf brackets (rod type)" to "תושבות נסתרות למדף צף (מוטות)",
        "Wall plugs + screws" to "דיבלים + ברגים",
        // specs
        "{0}" to "{0}",
        "{0} wide, in metres" to "ברוחב {0}, במטרים",
        "{0}, countersunk (or {1} confirmat)" to "{0}, ראש שקוע (או קונפירמט {1})",
        "{0} countersunk" to "{0}, ראש שקוע",
        "{0}, every {1}" to "{0}, כל {1}",
        "PVA, {0}" to "PVA, {0}",
        "Pick plugs to suit your wall (masonry or plasterboard)" to "לבחור דיבלים לפי הקיר (בנוי או גבס)",
        "{0} cup, {1}°, with mounting plates" to "קדח {0}, {1}°, עם פלטות הרכבה",
        "{0} cup, {1}°" to "קדח {0}, {1}°",
        "{0} (if not supplied)" to "{0} (אם לא מגיעים עם הצירים)",
        "To suit your wall" to "לפי סוג הקיר",
        "Cut to {0} each" to "לחתוך ל־{0} כל אחד",
        "Fix {0} below hat shelf, centred front-to-back" to "לקבע {0} מתחת למדף העליון, באמצע העומק",
        "Essential for a unit this tall" to "חובה ביחידה גבוהה כזו",
        "{0}, with {1} screws" to "{0}, עם ברגים {1}",
        "{0} (top layers) + {1} (frame)" to "{0} (שכבות המשטח) + {1} (מסגרת)",
        "{0}, rear centre" to "{0}, במרכז מאחור",
        "{0} (frame joints, {1} per joint)" to "{0} (חיבורי המסגרת, {1} לכל חיבור)",
        "{0} (top layers and shelf)" to "{0} (שכבות המשטח והמדף)",
        "Rods ≥ {0} long, {1} Ø" to "מוטות באורך {0} לפחות, קוטר {1}",
        "Masonry: {0} plugs, {1} screws" to "קיר בנוי: דיבלים {0}, ברגים {1}",
        "Plasterboard: fix into studs" to "גבס: לקבע לניצבים",
    ).mapKeys { it.key.lowercase() }

    /** The app's own woods. */
    private val WOODS: Map<String, String> = mapOf(
        "plywood" to "דיקט",
        "mdf" to "MDF",
        "oak-veneered mdf" to "MDF בפורניר אלון",
        "walnut-veneered plywood" to "דיקט בפורניר אגוז",
        "white melamine chipboard" to "סיבית מצופה מלמין לבן",
        "pine furniture board" to "לוח רהיטים מאורן",
        "solid oak worktop" to "משטח אלון מלא",
        "pine timber" to "עץ אורן",
        "pine" to "אורן",
        "oak" to "אלון",
        "beech" to "אשור",
        "birch plywood" to "דיקט ליבנה",
        "chipboard" to "סיבית",
        "melamine" to "מלמין",
        "osb" to "OSB",
    )

    private val UNITS = mapOf("mm" to "מ״מ", "cm" to "ס״מ", "m" to "מ׳", "ml" to "מ״ל")

    // a size: 300, 3.5×16, 45 × 70, with its unit if it has one
    private val SIZE = Regex("""(\d+(?:\.\d+)?(?:\s?×\s?\d+(?:\.\d+)?)*)(?:\s?(mm|cm|ml|m)\b)?""")
    private val SENTENCE_END = Regex("""(?<=[.!?])\s+(?=[A-Z0-9])""")

    /** The Hebrew for [text] (a note, a hardware name or spec), or null if any sentence of it isn't known. */
    fun text(text: String): String? {
        val t = text.trim()
        if (t.isEmpty()) return ""
        return t.split(SENTENCE_END).map { s ->
            val stop = s.endsWith(".")
            val body = s.removeSuffix(".").trim()
            val sizes = mutableListOf<String>()
            val key = SIZE.replace(body) { m ->
                val unit = m.groupValues[2]
                sizes += m.groupValues[1] + if (unit.isNotEmpty()) " ${UNITS.getValue(unit)}" else ""
                "{${sizes.size - 1}}"
            }
            val he = SENTENCES[key.lowercase()] ?: return null
            sizes.foldIndexed(he) { i, acc, v -> acc.replace("{$i}", v) } + if (stop) "." else ""
        }.joinToString(" ")
    }

    private val TOO_BIG = Regex("""^(P\d+) (.+) \(([\d.]+×[\d.]+)\) is bigger than a ([\d.]+×[\d.]+) (.+) sheet – split it and join, or buy a larger sheet\.$""")
    private val TOO_LONG = Regex("""^(P\d+) (.+) \(([\d.]+) mm\) is longer than your ([\d.]+) mm timber – buy longer lengths\.$""")

    /** The Hebrew for a cut-plan problem (a part too big for its sheet or timber), or null. */
    fun problem(text: String): String? {
        TOO_BIG.matchEntire(text)?.let { m ->
            val (p, name, size, sheet, wood) = m.destructured
            val n = HebrewNames.part(name) ?: return null
            return "$p $n ($size מ״מ) גדול מלוח ${wood(wood) ?: wood} של $sheet מ״מ – לחלק אותו ולחבר, או לקנות לוח גדול יותר."
        }
        TOO_LONG.matchEntire(text)?.let { m ->
            val (p, name, len, stock) = m.destructured
            val n = HebrewNames.part(name) ?: return null
            return "$p $n ($len מ״מ) ארוך מהקורות שלך באורך $stock מ״מ – לקנות קורות ארוכות יותר."
        }
        return null
    }

    /** The Hebrew for a wood's name, if it's one of the app's own. */
    fun wood(name: String): String? = WOODS[name.trim().lowercase()]
}
