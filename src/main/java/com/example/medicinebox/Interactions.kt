package com.example.medicinebox

import android.content.Context
import java.io.BufferedReader
import java.io.InputStreamReader

/** kind: 0 = نفس المادة الفعالة في دواءين، 1 = تداخل من قاعدة بيانات التداخلات */
data class DrugWarning(
    val a: String,
    val b: String,
    val kind: Int,
    val severity: String = "",
    val note: String = ""
)

/**
 * فحص التداخلات بين الأدوية اللي ضافها المستخدم.
 *
 * 1) تكرار المادة الفعالة: بيتحسب من قاعدة الأدوية نفسها (من غير أي بيانات إضافية).
 * 2) التداخلات: بتتقرا من ملف اختياري assets/interactions.csv بالأعمدة
 *    drug_a, drug_b, severity, note  (أسماء المواد الفعالة بالإنجليزي، زي ما بتظهر في قاعدة الأدوية).
 *    لو الملف مش موجود، بنفحص التكرار بس، ومش بنخترع تحذيرات.
 *
 * ده تنبيه مساعد وليس بديلاً عن الطبيب أو الصيدلي، وغياب التحذير لا يعني إن الأدوية آمنة مع بعض.
 */
object Interactions {

    private const val FILE = "interactions.csv"

    @Volatile private var loaded = false
    @Volatile var available = false
        private set

    private val pairs = HashMap<String, Triple<String, String, String>>()

    // كلمات أملاح/أشكال بتتشال من اسم المادة الفعالة عشان المطابقة (HCL, SODIUM...)
    private val SALTS = setOf(
        "HCL", "HYDROCHLORIDE", "SODIUM", "POTASSIUM", "CALCIUM", "MAGNESIUM", "MALEATE", "SULFATE",
        "SULPHATE", "TARTRATE", "SUCCINATE", "BESYLATE", "MESYLATE", "FUMARATE", "ACETATE", "PHOSPHATE",
        "CITRATE", "BROMIDE", "CHLORIDE", "NITRATE", "DIHYDRATE", "MONOHYDRATE", "ANHYDROUS", "HYDROBROMIDE",
        "MG", "MCG", "GM", "ML", "IU"
    )

    // فروق التسمية بين المصريين (INN) والأمريكان (USAN) لنفس المادة
    private val ALIASES = mapOf(
        "ACETAMINOPHEN" to "PARACETAMOL",
        "EPINEPHRINE" to "ADRENALINE",
        "NOREPINEPHRINE" to "NORADRENALINE",
        "ALBUTEROL" to "SALBUTAMOL",
        "MEPERIDINE" to "PETHIDINE",
        "GLYBURIDE" to "GLIBENCLAMIDE",
        "CYCLOSPORINE" to "CICLOSPORIN",
        "PHENOBARBITAL" to "PHENOBARBITONE",
        "RIFAMPIN" to "RIFAMPICIN",
        "ACETYLSALICYLIC ACID" to "ASPIRIN"
    )

    /** يوحّد اسم المادة الفعالة: حروف كبيرة، من غير أملاح وأرقام، وبنفس تسمية القاعدة. */
    fun norm(raw: String): String {
        val words = raw.uppercase().split(Regex("[^A-Z]+")).filter { it.isNotEmpty() && it !in SALTS }
        val joined = words.joinToString(" ")
        return ALIASES[joined] ?: joined
    }

    private fun key(a: String, b: String) = if (a <= b) "$a|$b" else "$b|$a"

    @Synchronized
    fun load(ctx: Context) {
        if (loaded) return
        loaded = true

        runCatching {
            ctx.applicationContext.assets.open(FILE).use { stream ->
                val r = BufferedReader(InputStreamReader(stream, Charsets.UTF_8))
                val header = r.readCsvRecord()?.removePrefix("﻿") ?: return
                val delim = if (header.count { it == ';' } > header.count { it == ',' }) ';' else ','
                val cols = parseCsvLine(header, delim).map { it.trim().lowercase() }

                val ia = cols.indexOf("drug_a")
                val ib = cols.indexOf("drug_b")
                val isv = cols.indexOf("severity")
                val inote = cols.indexOf("note")
                if (ia < 0 || ib < 0) return

                var line = r.readCsvRecord()
                while (line != null) {
                    val f = parseCsvLine(line, delim)
                    val a = norm(f.getOrNull(ia).orEmpty())
                    val b = norm(f.getOrNull(ib).orEmpty())
                    if (a.isNotEmpty() && b.isNotEmpty()) {
                        pairs[key(a, b)] = Triple(
                            f.getOrNull(isv)?.trim().orEmpty(),
                            f.getOrNull(inote)?.trim().orEmpty(),
                            ""
                        )
                    }
                    line = r.readCsvRecord()
                }

                available = pairs.isNotEmpty()
            }
        }
    }

    /**
     * المواد الفعالة لدواء. الاسم العلمي في القاعدة بيبقى زي:
     * CHLORPHENIRAMINE+PARACETAMOL(ACETAMINOPHEN)+PSEUDOEPHEDRINE
     * فبنقسّمه على + ، وكل جزء بناخد منه الاسم الأساسي واللي بين القوسين كمان (الاسم البديل).
     */
    private fun ingredients(ctx: Context, m: Medicine): Set<String> {
        val raw = m.ingredient.ifBlank { DrugDb.ingredientFor(ctx, m.name) }
        val out = HashSet<String>()

        raw.split('+', ',', '/', ';').forEach { part ->
            val main = part.substringBefore('(')
            val alt = if ('(' in part) part.substringAfter('(').substringBefore(')') else ""
            listOf(main, alt).map { norm(it) }.filter { it.length >= 3 }.forEach { out.add(it) }
        }

        return out
    }

    // آخر نتيجة متخزنة: لو القائمة ما اتغيرتش (نفس الأسماء والمادة الفعالة) ما نفحصش تاني
    private var lastKey: List<String>? = null
    private var lastOut: List<DrugWarning> = emptyList()

    @Synchronized
    fun check(ctx: Context, meds: List<Medicine>): List<DrugWarning> {
        val key = meds.map { "${it.name}|${it.ingredient}" }
        if (key == lastKey) return lastOut
        val out = compute(ctx, meds)
        lastKey = key
        lastOut = out
        return out
    }

    private fun compute(ctx: Context, meds: List<Medicine>): List<DrugWarning> {
        load(ctx)
        DrugDb.load(ctx)

        val out = ArrayList<DrugWarning>()
        val ing = meds.map { ingredients(ctx, it) }

        for (i in meds.indices) for (j in i + 1 until meds.size) {
            val common = ing[i].intersect(ing[j])
            if (common.isNotEmpty()) {
                out.add(DrugWarning(meds[i].name, meds[j].name, 0, note = common.joinToString(" + ")))
            }

            for (x in ing[i]) for (y in ing[j]) {
                if (x == y) continue
                pairs[key(x, y)]?.let { (sev, note, _) ->
                    out.add(DrugWarning(meds[i].name, meds[j].name, 1, sev, note))
                }
            }
        }

        return out
    }
}
