package com.example.medicinebox

import android.content.Context
import java.io.BufferedReader
import java.io.InputStreamReader

data class DrugHit(
    val nameEn: String,
    val nameAr: String,
    val sci: String,
    val maker: String = "",
    val cls: String = "",
    val route: String = "",
    val barcode: String = ""
)

/** بيقرا سجل CSV كامل (ممكن يمتد على أكتر من سطر لو فيه حقل بين تنصيص وجواه سطر جديد). */
internal fun BufferedReader.readCsvRecord(): String? {
    var line = readLine() ?: return null
    while (line.count { it == '"' } % 2 == 1) {
        val next = readLine() ?: break
        line += "\n" + next
    }
    return line
}

/** قراءة CSV بسيطة بتدعم علامات التنصيص والسطور اللي جواها فواصل. */
internal fun parseCsvLine(line: String, delim: Char): List<String> {
    val out = ArrayList<String>()
    val sb = StringBuilder()
    var q = false
    var i = 0
    while (i < line.length) {
        val c = line[i]
        when {
            q && c == '"' && i + 1 < line.length && line[i + 1] == '"' -> { sb.append('"'); i++ }
            c == '"' -> q = !q
            c == delim && !q -> { out.add(sb.toString()); sb.setLength(0) }
            else -> sb.append(c)
        }
        i++
    }
    out.add(sb.toString())
    return out
}

/**
 * قاعدة الأدوية المصرية (ملف assets/egyptian-drugs.csv، بيتحمّل وقت البناء).
 * الأعمدة: commercial_name_en, commercial_name_ar, scientific_name, ...
 * لو الملف مش موجود، البحث والتعرف على العلبة بيتقفلوا بدون ما التطبيق يقع.
 */
object DrugDb {

    private const val FILE = "egyptian-drugs.csv"

    @Volatile private var loaded = false
    @Volatile var available = false
        private set

    private var items: List<DrugHit> = emptyList()
    private var keyEn: Array<String> = emptyArray()
    private var keyAr: Array<String> = emptyArray()
    private var byFirstWord: Map<String, List<Int>> = emptyMap()
    private var byBarcode: Map<String, List<Int>> = emptyMap()

    private fun words(s: String): List<String> =
        s.uppercase().split(Regex("[^A-Z]+")).filter { it.length >= 3 }

    @Synchronized
    fun load(ctx: Context) {
        if (loaded) return
        loaded = true

        runCatching {
            ctx.applicationContext.assets.open(FILE).use { stream ->
                val r = BufferedReader(InputStreamReader(stream, Charsets.UTF_8))
                var header = r.readCsvRecord()?.removePrefix("﻿") ?: return
                val delim = if (header.count { it == ';' } > header.count { it == ',' }) ';' else ','
                val cols = parseCsvLine(header, delim).map { it.trim().lowercase() }

                val iEn = cols.indexOf("commercial_name_en")
                val iAr = cols.indexOf("commercial_name_ar")
                val iSci = cols.indexOf("scientific_name")
                val iMaker = cols.indexOf("manufacturer")
                val iCls = cols.indexOf("drug_class")
                val iRoute = cols.indexOf("route")
                val iBar = cols.indexOf("barcode")
                if (iEn < 0) return

                val list = ArrayList<DrugHit>(32000)
                val seen = HashSet<String>()

                var line = r.readCsvRecord()
                while (line != null) {
                    val f = parseCsvLine(line, delim)
                    val en = f.getOrNull(iEn)?.trim().orEmpty()
                    if (en.isNotEmpty() && seen.add(en.uppercase())) {
                        list.add(
                            DrugHit(
                                en,
                                f.getOrNull(iAr)?.trim().orEmpty(),
                                f.getOrNull(iSci)?.trim().orEmpty(),
                                f.getOrNull(iMaker)?.trim().orEmpty(),
                                f.getOrNull(iCls)?.trim().orEmpty(),
                                f.getOrNull(iRoute)?.trim().orEmpty(),
                                if (iBar >= 0) f.getOrNull(iBar)?.trim().orEmpty() else ""
                            )
                        )
                    }
                    line = r.readCsvRecord()
                }

                items = list
                keyEn = Array(list.size) { list[it].nameEn.lowercase() }
                keyAr = Array(list.size) { list[it].nameAr.lowercase() }

                val m = HashMap<String, MutableList<Int>>()
                list.forEachIndexed { idx, d ->
                    words(d.nameEn).firstOrNull()?.let { m.getOrPut(it) { ArrayList() }.add(idx) }
                }
                byFirstWord = m
                val bm = HashMap<String, MutableList<Int>>()
                list.forEachIndexed { idx, d ->
                    if (d.barcode.isNotEmpty()) bm.getOrPut(d.barcode.trimStart('0')) { ArrayList() }.add(idx)
                }
                byBarcode = bm
                available = list.isNotEmpty()
            }
        }
    }

    /** بحث بالاسم (إنجليزي أو عربي): اللي بيبدأ بالكلمة الأول، وبعده اللي فيها الكلمة. */
    fun search(ctx: Context, query: String, limit: Int = 6): List<DrugHit> {
        load(ctx)
        val q = query.trim().lowercase()
        if (!available || q.length < 2) return emptyList()

        val starts = ArrayList<DrugHit>()
        val contains = ArrayList<DrugHit>()

        for (i in items.indices) {
            val en = keyEn[i]
            val ar = keyAr[i]
            if (en.startsWith(q) || ar.startsWith(q)) starts.add(items[i])
            else if (contains.size < limit && (en.contains(q) || ar.contains(q))) contains.add(items[i])
            if (starts.size >= limit) break
        }

        return (starts + contains).take(limit)
    }

    /** يطابق نص مقروء من علبة بأسماء الأدوية: كل ما كلمات أكتر من الاسم تتلاقي في النص كل ما النتيجة أفضل. */
    fun matchText(ctx: Context, text: String, limit: Int = 6): List<DrugHit> {
        load(ctx)
        if (!available) return emptyList()

        val tokens = words(text).toSet()
        if (tokens.isEmpty()) return emptyList()

        val scored = ArrayList<Pair<Int, DrugHit>>()

        for (t in tokens) {
            byFirstWord[t]?.forEach { idx ->
                val d = items[idx]
                val w = words(d.nameEn)
                val score = w.count { it in tokens } * 10 - w.size
                scored.add(score to d)
            }
        }

        return scored.sortedByDescending { it.first }.map { it.second }
            .distinctBy { it.nameEn.uppercase() }.take(limit)
    }

    /** المادة الفعالة لدواء بالاسم (لو الاسم متطابق مع قاعدة الأدوية). */
    fun ingredientFor(ctx: Context, name: String): String {
        load(ctx)
        if (!available) return ""
        val k = name.trim().lowercase()
        val i = keyEn.indexOf(k).takeIf { it >= 0 } ?: keyAr.indexOf(k)
        return if (i >= 0) items[i].sci else ""
    }

    /** سجل الدواء كامل بالاسم (إنجليزي أو عربي) لو متطابق مع قاعدة الأدوية. */
    fun find(ctx: Context, name: String): DrugHit? {
        load(ctx)
        if (!available) return null
        val k = name.trim().lowercase()
        val i = keyEn.indexOf(k).takeIf { it >= 0 } ?: keyAr.indexOf(k)
        return if (i >= 0) items[i] else null
    }

    /** الأدوية اللي ليها الباركود ده (ممكن أكتر من دواء لنفس الباركود — وقتها المستخدم هو اللي يختار). */
    fun byBarcode(ctx: Context, code: String): List<DrugHit> {
        load(ctx)
        if (!available) return emptyList()
        return byBarcode[code.trim().trimStart('0')]?.map { items[it] }.orEmpty()
    }
}
