package com.example.medicinebox

/** عرض شكل الدواء وتصنيفه بشكل مقروء (عربي أو إنجليزي) بدل رموز قاعدة البيانات زي ORAL.SOLID */
object DrugLabels {

    private val ROUTE_AR = mapOf(
        "ORAL.SOLID" to "بالفم (أقراص أو كبسول)",
        "ORAL.LIQUID" to "بالفم (شرب)",
        "EFF" to "فوار أو أكياس",
        "TOPICAL" to "على الجلد",
        "INJECTION" to "حقن",
        "SPRAY" to "بخاخ",
        "EYE" to "للعين",
        "EAR" to "للأذن",
        "VAGINAL" to "مهبلي",
        "MOUTH" to "للفم",
        "RECTAL" to "شرجي",
        "SOAP" to "صابون"
    )
    private val ROUTE_EN = mapOf(
        "ORAL.SOLID" to "Oral (tablets or capsules)",
        "ORAL.LIQUID" to "Oral (liquid)",
        "EFF" to "Effervescent or sachets"
    )

    private val CLASS_AR = mapOf(
        "SKIN CARE" to "العناية بالبشرة", "HAIR CARE" to "العناية بالشعر", "MULTIVITAMIN" to "فيتامينات متعددة",
        "MULTIVITAMINS" to "فيتامينات متعددة", "ANTINEOPLASTIC" to "علاج الأورام", "IRON SUPPLEMENT" to "مكمل حديد",
        "PSYCHIATRIC" to "أدوية نفسية", "ANTIPSYCHOTICS" to "مضادات الذهان", "ANTIDEPRESSANTS" to "مضادات الاكتئاب",
        "ANTIBIOTIC" to "مضاد حيوي", "PEPTIC ULCER" to "قرحة المعدة", "PROTON PUMP INHIBITOR" to "مثبط مضخة البروتون",
        "MASSAGE CREAM" to "كريم مساج", "DIETARY SUPPLEMENT" to "مكمل غذائي", "NSAID" to "مسكن ومضاد التهاب غير ستيرويدي",
        "ANTIHYPERLIPIDEMIC" to "خافض الدهون", "STATINS" to "ستاتين", "CALCIUM SUPPLEMENT" to "مكمل كالسيوم",
        "SUN BLOCK" to "واقي شمس", "ORAL CARE" to "العناية بالفم", "ANTI-HISTAMINE" to "مضاد هيستامين",
        "ANTI-ALLERGY" to "مضاد حساسية", "ANTI-EPILEPTIC" to "مضاد الصرع", "ANTI-RHEUMATIC" to "مضاد الروماتيزم",
        "OSTEOARTHRITIS" to "خشونة المفاصل", "GLUCOCORTICOID" to "كورتيزون", "VITAMIN D" to "فيتامين د",
        "WEIGHT LOSS" to "تخسيس", "STERILE SOLUTION" to "محلول معقم", "COUGH PRODUCTS" to "أدوية الكحة",
        "COLD PRODUCTS" to "أدوية البرد", "ANTI-ACNE" to "علاج حب الشباب", "ANTIFUNGALS" to "مضاد فطريات",
        "VAGINAL CARE" to "العناية المهبلية", "ANTIEMETIC" to "مضاد القيء", "ANTIOXIDANT" to "مضاد أكسدة",
        "ANTIHYPERTENSIVE" to "علاج ضغط الدم", "ANTIDIABETIC" to "علاج السكر", "ANTIVIRAL" to "مضاد فيروسات",
        "ANTICOAGULANT" to "مضاد تجلط", "DIURETIC" to "مدر للبول", "BRONCHODILATOR" to "موسع للشعب الهوائية",
        "MUSCLE RELAXANT" to "باسط للعضلات", "ANALGESIC" to "مسكن", "LAXATIVE" to "ملين"
    )

    fun route(raw: String, arabic: Boolean): String {
        val r = raw.trim().uppercase()
        if (r.isEmpty() || r == "." || r == "UNKNOWN") return ""
        return (if (arabic) ROUTE_AR[r] else ROUTE_EN[r]) ?: pretty(r)
    }

    /** التصنيف متسجل كمستويات مفصولة بنقطة. اللي مش في القاموس بيفضل بالإنجليزي */
    fun drugClass(raw: String, arabic: Boolean): String =
        raw.split('.').map { it.trim().uppercase() }.filter { it.isNotEmpty() }
            .map { part -> (if (arabic) CLASS_AR[part] else null) ?: pretty(part) }
            .distinct()
            .joinToString(if (arabic) "، " else ", ")

    private fun pretty(s: String) = s.lowercase().replace('.', ' ').replaceFirstChar { it.uppercase() }
}
