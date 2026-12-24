package com.example.medicinebox

/**
 * ترتيب نص نشرة الدواء قبل العرض والترجمة: عناوين فرعية، نقط، وجمل قصيرة.
 * مفيش أي معلومة طبية بتتضاف أو بتتشال؛ اللي بيتشال هو أرقام ومراجع الأقسام بس.
 */
enum class LeafletKind { HEADING, BULLET, PARA }

/** PARA و BULLET: كل عنصر جملة واحدة أو أكتر، وبتتترجم جملة جملة */
data class LeafletBlock(val kind: LeafletKind, val sentences: List<String>)

object LeafletFormat {

    private val SEE_REF = Regex("""\[\s*[Ss]ee[^\]]*\]""")
    private val NUM_REF = Regex("""\(\s*\d{1,2}\.\d{1,2}(?:\s*[,;]\s*\d{1,2}(?:\.\d{1,2})?)*\s*\)""")
    private val TITLE = Regex(
        """^\s*(?:\d{1,2}(?:\.\d{1,2})?\s+)?(?i:indications (?:and|&) usage|dosage (?:and|&) administration|contraindications|warnings (?:and|&) precautions|warnings|precautions|adverse reactions|drug interactions|overdosage|how supplied|use in specific populations)\s*:?\s+(?=[A-Z0-9•])"""
    )
    private val SUBSECTION = Regex("""(?:^|(?<=[.:)\]]\s)|(?<=\n))\d{1,2}\.\d{1,2}\s+(?=(?!(?:Units?|Million|Mg|Ml|Grams?)\b)[A-Z][A-Za-z])""")
    private val BULLETS = Regex("""\s*[•●▪■◦]\s*""")
    private val SENTENCE = Regex("""(?<=[.!?])\s+(?=[A-Z0-9(])""")
    private val ABBREVIATION = Regex("""\b(e\.g|i\.e|vs|Dr|approx|St|No)\.$""")
    private const val MARK = "\u0001"
    private val CONNECTORS = setOf("and", "or", "of", "in", "with", "for", "to", "the", "a", "an", "on", "by")

    fun blocks(raw: String): List<LeafletBlock> {
        var t = raw.trim()
        val cut = t.endsWith("…")
        // بنعلّم العناوين الفرعية الأول، قبل ما المراجع اللي قبلها تتشال
        t = t.replace(SUBSECTION, MARK)
        t = t.replace(SEE_REF, "").replace(NUM_REF, "")
        t = t.split("\n\n").joinToString("\n\n") { it.replace(TITLE, "") }
        t = t.replace(Regex("""[ \t]{2,}"""), " ").replace(Regex(""" +([.,;:])"""), "$1")

        val out = ArrayList<LeafletBlock>()
        t.split(MARK).forEachIndexed { i, piece -> addPiece(out, piece, i > 0) }

        // لو النص متقصوص، بنشيل الجملة الناقصة (التطبيق بيكتب تنبيه إن النشرة مختصرة)
        if (cut && out.isNotEmpty()) {
            val last = out.removeAt(out.lastIndex)
            val kept = last.sentences.dropLast(1)
            if (kept.isNotEmpty()) out.add(LeafletBlock(last.kind, kept))
        }
        return out
    }

    private fun addPiece(out: MutableList<LeafletBlock>, piece: String, startsWithHeading: Boolean) {
        var body = piece.trim()
        if (body.isEmpty()) return

        if (startsWithHeading) {
            val (head, rest) = splitHeading(body)
            if (head.isNotEmpty()) out.add(LeafletBlock(LeafletKind.HEADING, listOf(head)))
            body = rest
        }

        for (para in body.split(Regex("""\n\s*\n"""))) {
            val parts = para.split(BULLETS)
            parts.forEachIndexed { i, part ->
                val s = sentences(part)
                if (s.isEmpty()) return@forEachIndexed
                if (i > 0) {
                    out.add(LeafletBlock(LeafletKind.BULLET, s))
                } else {
                    // فقرات قصيرة (جملتين) أسهل في القراءة من كتلة واحدة
                    s.chunked(2).forEach { out.add(LeafletBlock(LeafletKind.PARA, it)) }
                }
            }
        }
    }

    /** "Fetal Toxicity Losartan can cause..." => ("Fetal Toxicity", "Losartan can cause...") */
    internal fun splitHeading(text: String): Pair<String, String> {
        val words = text.split(Regex("""\s+"""))
        var n = 0
        while (n < words.size && n < 12) {
            val w = words[n].trim(',', '(', ')', '-', ':')
            val titleWord = w.isEmpty() || w.first().isUpperCase() || w.lowercase() in CONNECTORS
            if (!titleWord || words[n].endsWith('.')) break
            n++
        }
        // آخر كلمة كبيرة هي غالبًا أول كلمة في الجملة
        if (n < words.size && n > 0 && words[n].firstOrNull()?.isLowerCase() == true) n--
        while (n > 0 && words[n - 1].lowercase() in CONNECTORS) n--
        if (n <= 0 || n > 10) return "" to text
        return words.take(n).joinToString(" ") to words.drop(n).joinToString(" ")
    }

    private fun sentences(text: String): List<String> {
        val t = text.replace('\n', ' ').trim()
        if (t.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        for (p in t.split(SENTENCE)) {
            if (out.isNotEmpty() && ABBREVIATION.containsMatchIn(out.last())) out[out.lastIndex] = out.last() + " " + p
            else out.add(p)
        }
        return out.filter { s -> s.any { it.isLetter() } }
    }

    // تبسيط مصطلحات بيترجمها المترجم الآلي غلط أو بشكل غير مفهوم (نفس المعنى بإنجليزي أبسط)
    private val SIMPLE: List<Pair<Regex, String>> = listOf(
        "hypersensitivity reactions?" to "allergic reactions",
        "hypersensitivity" to "allergy",
        "is contraindicated in" to "must not be used in",
        "are contraindicated in" to "must not be used in",
        "is contraindicated" to "must not be used",
        "is indicated for the treatment of" to "is used to treat",
        "is indicated for" to "is used for",
        "are indicated for" to "are used for",
        "adverse reactions" to "side effects",
        "adverse events" to "side effects",
        "discontinued" to "stopped",
        "discontinue" to "stop",
        "concomitant use" to "use at the same time",
        "coadministration" to "use at the same time",
        "co-administration" to "use at the same time",
        "administered" to "given",
        "hepatic impairment" to "liver problems",
        "renal impairment" to "kidney problems",
        "hypotension" to "low blood pressure",
        "hypertension" to "high blood pressure",
        "b\\.i\\.d\\." to "twice daily",
        "t\\.i\\.d\\." to "three times daily"
    ).map { (from, to) -> Regex("\\b$from(?![A-Za-z])", RegexOption.IGNORE_CASE) to to }

    fun forTranslation(sentence: String): String {
        var s = sentence
        val letters = s.count { it.isLetter() }
        // الحروف الكبيرة كلها بتتترجم وحش
        if (letters > 15 && s.count { it.isUpperCase() } > letters * 0.7) {
            s = s.lowercase().replaceFirstChar { it.uppercase() }
        }
        for ((rx, to) in SIMPLE) s = rx.replace(s, to)
        return s.replaceFirstChar { it.uppercase() }
    }

    private val HEADINGS_AR = mapOf(
        "hypertension" to "ارتفاع ضغط الدم",
        "adult hypertension" to "ارتفاع ضغط الدم عند البالغين",
        "pediatric hypertension" to "ارتفاع ضغط الدم عند الأطفال",
        "pregnancy" to "الحمل",
        "lactation" to "الرضاعة",
        "nursing mothers" to "الأمهات المرضعات",
        "labor and delivery" to "الولادة",
        "pediatric use" to "الاستخدام عند الأطفال",
        "geriatric use" to "الاستخدام عند كبار السن",
        "renal impairment" to "مشاكل الكلى",
        "hepatic impairment" to "مشاكل الكبد",
        "fetal toxicity" to "ضرر على الجنين",
        "hypersensitivity reactions" to "الحساسية",
        "adult dosage" to "جرعة البالغين",
        "pediatric dosage" to "جرعة الأطفال",
        "recommended dosage" to "الجرعة الموصى بها",
        "important dosing information" to "معلومات مهمة عن الجرعة",
        "clinical trials experience" to "من التجارب السريرية",
        "postmarketing experience" to "بعد طرح الدواء في السوق"
    )

    fun headingAr(heading: String): String? = HEADINGS_AR[heading.trim().lowercase()]
}
