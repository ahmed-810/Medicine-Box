package com.example.medicinebox

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/** تقرير الجرعات ليوم واحد كملف PDF، وبعدها مشاركته على أي تطبيق (واتساب وغيره). */
object PdfExport {

    private const val W = 595   // A4 بالنقط
    private const val H = 842
    private const val M = 40f

    fun create(context: Context, date: String, items: List<HistoryItem>): Uri {
        val rtl = LangStore.current(context) == AppLang.AR
        val taken = items.count { it.taken }
        val missed = items.size - taken
        val percent = if (items.isEmpty()) 0 else taken * 100 / items.size

        val navy = Color.parseColor("#0D2A5E")
        val gold = Color.parseColor("#B88F3A")
        val grey = Color.parseColor("#5C6784")
        val green = Color.parseColor("#1FA855")
        val red = Color.parseColor("#E5383B")

        fun paint(size: Float, color: Int, bold: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            this.color = color
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }

        val doc = PdfDocument()
        var pageNo = 1
        var page = doc.startPage(PdfDocument.PageInfo.Builder(W, H, pageNo).create())
        var c = page.canvas
        var y = M

        // x لنص حسب الاتجاه: عربي يمين، إنجليزي شمال
        fun text(s: String, p: Paint, yy: Float, col: Int = -1) {
            val x = if (col >= 0) col.toFloat() else if (rtl) W - M else M
            p.textAlign = if (rtl) Paint.Align.RIGHT else Paint.Align.LEFT
            c.drawText(s, x, yy, p)
        }

        // الهيدر
        c.drawRect(0f, 0f, W.toFloat(), 90f, Paint().apply { this.color = navy })
        c.drawRect(0f, 90f, W.toFloat(), 94f, Paint().apply { this.color = gold })
        text("Khafagy", paint(26f, Color.WHITE, true), 44f)
        text(context.tr(R.string.pdf_title), paint(14f, Color.parseColor("#E8D5A1")), 68f)
        y = 128f

        text(context.tr(R.string.pdf_report_for, date), paint(16f, navy, true), y)
        y += 28f

        // ملخّص
        val box = Paint().apply { this.color = Color.parseColor("#F1F4FA") }
        val colW = (W - 2 * M - 20f) / 3f
        val stats = listOf(
            "$percent%" to context.tr(R.string.stat_adherence),
            taken.toString() to context.tr(R.string.history_taken),
            missed.toString() to context.tr(R.string.history_missed)
        )
        stats.forEachIndexed { i, (v, l) ->
            val left = M + i * (colW + 10f)
            c.drawRoundRect(left, y, left + colW, y + 56f, 10f, 10f, box)
            val vp = paint(20f, if (i == 2 && missed > 0) red else navy, true).apply { textAlign = Paint.Align.CENTER }
            val lp = paint(11f, grey).apply { textAlign = Paint.Align.CENTER }
            c.drawText(v, left + colW / 2, y + 28f, vp)
            c.drawText(l, left + colW / 2, y + 46f, lp)
        }
        y += 76f

        // رسم الدالة
        val sorted = items.sortedBy { it.time }
        if (sorted.isNotEmpty()) {
            val cl = M + 24f
            val cr = W - M - 10f
            val ct = y + 6f
            val cb = y + 130f
            val axis = Paint().apply { this.color = Color.parseColor("#C9D0E0"); strokeWidth = 1f }
            val n = sorted.size
            val yMax = n.coerceAtLeast(1)

            fun xAt(i: Int) = if (n == 1) (cl + cr) / 2 else cl + 20f + (cr - cl - 20f) * i / (n - 1)
            fun yAt(v: Int) = cb - (cb - ct) * v / yMax

            for (v in 0..yMax) {
                c.drawLine(cl, yAt(v), cr, yAt(v), axis)
                c.drawText(v.toString(), M, yAt(v) + 4f, paint(9f, grey))
            }

            var req = 0
            var tak = 0
            val pts = sorted.map { req++; if (it.taken) tak++; Triple(it.time, req, tak) }

            val reqLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = grey; strokeWidth = 2f
                pathEffect = android.graphics.DashPathEffect(floatArrayOf(6f, 4f), 0f)
            }
            for (j in 0 until n - 1) {
                c.drawLine(xAt(j), yAt(pts[j].second), xAt(j + 1), yAt(pts[j + 1].second), reqLine)
            }
            val lineP = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 3.5f; strokeCap = Paint.Cap.ROUND }
            for (j in 0 until n - 1) {
                val miss = (pts[j + 1].second - pts[j + 1].third).toFloat() / yMax
                lineP.color = ratioColor(miss)
                c.drawLine(xAt(j), yAt(pts[j].third), xAt(j + 1), yAt(pts[j + 1].third), lineP)
            }
            pts.forEachIndexed { i, t ->
                val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ratioColor((t.second - t.third).toFloat() / yMax) }
                c.drawCircle(xAt(i), yAt(t.third), 4.5f, dot)
                val lp = paint(9f, grey).apply { textAlign = Paint.Align.CENTER }
                c.drawText(t.first, xAt(i), cb + 14f, lp)
            }
            y = cb + 40f
        }

        // الجدول: الجرعة | الحالة | الوقت | الأدوية
        // (الأعمدة متماثلة: عربي بيبدأ من اليمين وإنجليزي من الشمال)
        val cols = if (rtl) listOf(W - M - 8f, W - M - 110f, W - M - 200f, W - M - 270f)
        else listOf(M + 8f, M + 110f, M + 200f, M + 270f)
        val medsWidth = W - 2 * M - 270f - 8f

        MedStore.init(context)
        val reportDay = parseDay(date)

        fun medsFor(dose: Int): String {
            val inSlot = MedStore.forSlot(dose - 1)
            val shown = if (reportDay != null) inSlot.filter { it.isActiveOn(reportDay) } else inSlot
            return shown.joinToString("، ") { it.name }
        }

        fun fit(s: String, p: Paint, maxW: Float): String {
            val n = p.breakText(s, true, maxW, null)
            return if (n < s.length) s.take((n - 1).coerceAtLeast(0)) + "…" else s
        }

        fun header(yy: Float) {
            c.drawRect(M, yy - 16f, W - M, yy + 8f, Paint().apply { this.color = navy })
            val hp = paint(12f, Color.WHITE, true)
            hp.textAlign = if (rtl) Paint.Align.RIGHT else Paint.Align.LEFT
            c.drawText(context.tr(R.string.pdf_col_dose), cols[0], yy, hp)
            c.drawText(context.tr(R.string.pdf_col_status), cols[1], yy, hp)
            c.drawText(context.tr(R.string.pdf_col_time), cols[2], yy, hp)
            c.drawText(context.tr(R.string.pdf_col_med), cols[3], yy, hp)
        }
        header(y)
        y += 28f

        sorted.forEachIndexed { i, h ->
            if (y > H - 60f) {
                doc.finishPage(page)
                pageNo++
                page = doc.startPage(PdfDocument.PageInfo.Builder(W, H, pageNo).create())
                c = page.canvas
                y = M + 20f
                header(y)
                y += 28f
            }
            if (i % 2 == 0) c.drawRect(M, y - 16f, W - M, y + 8f, Paint().apply { color = Color.parseColor("#F7F9FC") })
            val rp = paint(12f, navy)
            val sp = paint(12f, if (h.taken) green else red, true)
            val mp = paint(11f, navy)
            rp.textAlign = if (rtl) Paint.Align.RIGHT else Paint.Align.LEFT
            sp.textAlign = rp.textAlign
            mp.textAlign = rp.textAlign
            c.drawText(context.tr(R.string.dose_n, h.dose.toString()), cols[0], y, rp)
            c.drawText(context.tr(if (h.taken) R.string.history_taken else R.string.history_missed), cols[1], y, sp)
            c.drawText(h.time, cols[2], y, rp)
            c.drawText(fit(medsFor(h.dose), mp, medsWidth), cols[3], y, mp)
            y += 26f
        }

        // ملاحظة: الأسماء حسب ربط الخانات بالأدوية وقت إنشاء التقرير
        val notePaint = paint(9f, grey)
        notePaint.textAlign = if (rtl) Paint.Align.RIGHT else Paint.Align.LEFT
        c.drawText(context.tr(R.string.pdf_meds_note), if (rtl) W - M else M, H - 24f, notePaint)

        doc.finishPage(page)

        val dir = File(context.cacheDir, "reports").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, "Khafagy-$date.pdf")
        file.outputStream().use { doc.writeTo(it) }
        doc.close()

        return FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
    }

    /** تقرير أسبوعي (7) أو شهري (30): ملخّص الالتزام + جدول يوم بيوم + الجرعات الفايتة. */
    fun createRange(context: Context, days: Int, all: List<HistoryItem>): Uri {
        val rtl = LangStore.current(context) == AppLang.AR
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        val cal = java.util.Calendar.getInstance()
        val to = fmt.format(cal.time)
        cal.add(java.util.Calendar.DAY_OF_YEAR, -(days - 1))
        val from = fmt.format(cal.time)

        val items = all.filter { it.date in from..to }.sortedWith(compareBy({ it.date }, { it.time }))
        val taken = items.count { it.taken }
        val missed = items.size - taken
        val percent = if (items.isEmpty()) 0 else taken * 100 / items.size

        val navy = Color.parseColor("#0D2A5E")
        val gold = Color.parseColor("#B88F3A")
        val grey = Color.parseColor("#5C6784")
        val green = Color.parseColor("#1FA855")
        val red = Color.parseColor("#E5383B")

        fun paint(size: Float, color: Int, bold: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            this.color = color
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            textAlign = if (rtl) Paint.Align.RIGHT else Paint.Align.LEFT
        }

        val doc = PdfDocument()
        var pageNo = 1
        var page = doc.startPage(PdfDocument.PageInfo.Builder(W, H, pageNo).create())
        var c = page.canvas
        val x0 = if (rtl) W - M else M

        c.drawRect(0f, 0f, W.toFloat(), 90f, Paint().apply { this.color = navy })
        c.drawRect(0f, 90f, W.toFloat(), 94f, Paint().apply { this.color = gold })
        c.drawText("Khafagy", x0, 44f, paint(26f, Color.WHITE, true))
        c.drawText(context.tr(R.string.pdf_title), x0, 68f, paint(14f, Color.parseColor("#E8D5A1")))
        var y = 128f
        c.drawText(context.tr(R.string.x_report_range, from, to), x0, y, paint(16f, navy, true))
        y += 32f

        val box = Paint().apply { this.color = Color.parseColor("#F1F4FA") }
        val colW = (W - 2 * M - 20f) / 3f
        listOf(
            "$percent%" to context.tr(R.string.stat_adherence),
            taken.toString() to context.tr(R.string.history_taken),
            missed.toString() to context.tr(R.string.history_missed)
        ).forEachIndexed { i, (v, l) ->
            val left = M + i * (colW + 10f)
            c.drawRoundRect(left, y, left + colW, y + 56f, 10f, 10f, box)
            c.drawText(v, left + colW / 2, y + 28f, paint(20f, if (i == 2 && missed > 0) red else navy, true).apply { textAlign = Paint.Align.CENTER })
            c.drawText(l, left + colW / 2, y + 46f, paint(11f, grey).apply { textAlign = Paint.Align.CENTER })
        }
        y += 84f

        fun newPageIfNeeded() {
            if (y > H - 60f) {
                doc.finishPage(page)
                pageNo++
                page = doc.startPage(PdfDocument.PageInfo.Builder(W, H, pageNo).create())
                c = page.canvas
                y = M + 20f
            }
        }

        // جدول يوم بيوم: التاريخ، اتاخد/الكل، النسبة
        val byDay = items.groupBy { it.date }.toSortedMap()
        c.drawText(context.tr(R.string.x_report_daily), x0, y, paint(14f, navy, true))
        y += 24f
        byDay.entries.forEachIndexed { i, (d, list) ->
            newPageIfNeeded()
            val t = list.count { it.taken }
            val pct = if (list.isEmpty()) 0 else t * 100 / list.size
            if (i % 2 == 0) c.drawRect(M, y - 16f, W - M, y + 8f, Paint().apply { color = Color.parseColor("#F7F9FC") })
            c.drawText(d, x0, y, paint(12f, navy))
            val mid = if (rtl) W - M - 140f else M + 140f
            c.drawText("$t / ${list.size}", mid, y, paint(12f, navy))
            val end = if (rtl) W - M - 260f else M + 260f
            c.drawText("$pct%", end, y, paint(12f, if (pct == 100) green else if (pct >= 50) navy else red, true))
            y += 24f
        }
        if (byDay.isEmpty()) {
            c.drawText(context.tr(R.string.history_empty), x0, y, paint(12f, grey))
            y += 24f
        }

        // الجرعات الفايتة
        val missedList = items.filter { !it.taken }
        if (missedList.isNotEmpty()) {
            y += 14f
            newPageIfNeeded()
            c.drawText(context.tr(R.string.x_report_missed), x0, y, paint(14f, red, true))
            y += 24f
            missedList.forEach { h ->
                newPageIfNeeded()
                c.drawText("${h.date}  ${h.time}  •  " + context.tr(R.string.dose_n, h.dose.toString()), x0, y, paint(12f, navy))
                y += 22f
            }
        }

        c.drawText(context.tr(R.string.x_report_note), x0, H - 24f, paint(9f, grey))
        doc.finishPage(page)

        val dir = File(context.cacheDir, "reports").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, "Khafagy-$from-to-$to.pdf")
        file.outputStream().use { doc.writeTo(it) }
        doc.close()
        return FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
    }

    /** تقرير للدكتور: صفحة واحدة فيها بيانات الطوارئ والأدوية والالتزام آخر 30 يوم. */
    fun createDoctorReport(context: Context, all: List<HistoryItem>): Uri {
        val rtl = LangStore.current(context) == AppLang.AR
        MedStore.init(context)
        val navy = Color.parseColor("#0D2A5E")
        val gold = Color.parseColor("#B88F3A")
        val grey = Color.parseColor("#5C6784")
        val red = Color.parseColor("#E5383B")

        fun paint(size: Float, color: Int, bold: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            this.color = color
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            textAlign = if (rtl) Paint.Align.RIGHT else Paint.Align.LEFT
        }
        fun fit(s: String, p: Paint, maxW: Float): String {
            if (p.measureText(s) <= maxW) return s
            var t = s
            while (t.length > 1 && p.measureText("$t…") > maxW) t = t.dropLast(1)
            return "$t…"
        }

        val doc = PdfDocument()
        val page = doc.startPage(PdfDocument.PageInfo.Builder(W, H, 1).create())
        val c = page.canvas
        val x0 = if (rtl) W - M else M
        val maxW = W - 2 * M

        c.drawRect(0f, 0f, W.toFloat(), 90f, Paint().apply { this.color = navy })
        c.drawRect(0f, 90f, W.toFloat(), 94f, Paint().apply { this.color = gold })
        c.drawText("Khafagy", x0, 44f, paint(26f, Color.WHITE, true))
        c.drawText(context.tr(R.string.dr_title), x0, 68f, paint(14f, Color.parseColor("#E8D5A1")))
        var y = 122f

        fun line(label: String, value: String) {
            val v = value.ifBlank { context.tr(R.string.dr_empty) }
            c.drawText(fit("$label: $v", paint(13f, navy), maxW), x0, y, paint(13f, navy))
            y += 22f
        }
        c.drawText(context.tr(R.string.dr_patient), x0, y, paint(15f, gold, true)); y += 24f
        line(context.tr(R.string.dr_name), EmergencyStore.get(context, "name"))
        line(context.tr(R.string.dr_blood), EmergencyStore.get(context, "blood"))
        line(context.tr(R.string.dr_allergies), EmergencyStore.get(context, "allergies"))
        line(context.tr(R.string.dr_conditions), EmergencyStore.get(context, "conditions"))
        y += 10f

        // الالتزام آخر 30 يوم
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        val cal = java.util.Calendar.getInstance()
        val to = fmt.format(cal.time)
        cal.add(java.util.Calendar.DAY_OF_YEAR, -29)
        val from = fmt.format(cal.time)
        val items = all.filter { it.date in from..to }
        val taken = items.count { it.taken }
        val pct = if (items.isEmpty()) 0 else taken * 100 / items.size
        c.drawText(context.tr(R.string.dr_adherence_h), x0, y, paint(15f, gold, true)); y += 24f
        c.drawText(
            if (items.isEmpty()) context.tr(R.string.dr_none)
            else context.tr(R.string.dr_adherence, pct.toString(), taken.toString(), items.size.toString()),
            x0, y, paint(14f, if (pct >= 80 || items.isEmpty()) navy else red, true)
        )
        y += 32f

        // الأدوية
        c.drawText(context.tr(R.string.dr_meds), x0, y, paint(15f, gold, true)); y += 22f
        val meds = MedStore.items.sortedWith(compareBy({ it.slot < 0 }, { it.slot }, { it.name }))
        val maxRows = 15
        meds.take(maxRows).forEachIndexed { i, m ->
            if (i % 2 == 0) c.drawRect(M, y - 15f, W - M, y + 7f, Paint().apply { color = Color.parseColor("#F7F9FC") })
            val time = if (m.slot >= 0) DoseAlarms.slotTime(context, m.slot)?.let { "%02d:%02d".format(it.first, it.second) } ?: "" else ""
            val food = when (m.instruction) { 1 -> context.tr(R.string.dr_before_food); 2 -> context.tr(R.string.dr_after_food); else -> "" }
            val head = (m.name + if (m.dose.isNotBlank()) " " + m.dose else "") +
                (if (m.ingredient.isNotBlank()) " (${m.ingredient})" else "")
            val tail = listOf(time, food).filter { it.isNotBlank() }.joinToString(" • ")
            c.drawText(fit(head, paint(12f, navy), maxW * 0.62f), x0, y, paint(12f, navy))
            val tx = if (rtl) M + maxW * 0.36f else M + maxW * 0.64f
            c.drawText(tail, tx, y, paint(11f, grey).apply { textAlign = if (rtl) Paint.Align.RIGHT else Paint.Align.LEFT })
            y += 22f
        }
        if (meds.isEmpty()) { c.drawText(context.tr(R.string.dr_none), x0, y, paint(12f, grey)); y += 22f }
        if (meds.size > maxRows) c.drawText(context.tr(R.string.dr_more, (meds.size - maxRows).toString()), x0, y, paint(11f, grey))

        // الأعراض الجانبية (7.2): اللي المستخدم سجّله بنفسه آخر 30 يوم
        y = maxOf(y + 30f, 700f).coerceAtMost(H - 120f)
        c.drawText(context.tr(R.string.dr_sym_h), x0, y, paint(15f, gold, true)); y += 22f
        val sym = SymptomStore.summary(context, 30).take(4)
        if (sym.isEmpty()) {
            c.drawText(context.tr(R.string.dr_sym_none), x0, y, paint(12f, grey))
        } else {
            val df = java.text.SimpleDateFormat("MM-dd", java.util.Locale.US)
            sym.forEach { (code, n, last) ->
                val name = context.tr(SymptomStore.labels[code.coerceIn(0, SymptomStore.labels.size - 1)])
                c.drawText(
                    fit(context.tr(R.string.dr_sym_line, name, n.toString(), df.format(java.util.Date(last))), paint(12f, navy), maxW),
                    x0, y, paint(12f, navy)
                )
                y += 20f
            }
        }

        c.drawText(context.tr(R.string.dr_note), x0, H - 24f, paint(9f, grey))
        doc.finishPage(page)

        val dir = File(context.cacheDir, "reports").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, "Khafagy-doctor-report-$to.pdf")
        file.outputStream().use { doc.writeTo(it) }
        doc.close()
        return FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
    }

    /** "yyyy-mm-dd" ← رقم اليوم من 1970، أو null لو التنسيق غريب. */
    private fun parseDay(date: String): Long? {
        val p = date.trim().split("-")
        val y = p.getOrNull(0)?.toIntOrNull() ?: return null
        val mo = p.getOrNull(1)?.toIntOrNull() ?: return null
        val d = p.getOrNull(2)?.toIntOrNull() ?: return null

        val c = java.util.Calendar.getInstance()
        c.clear()
        c.set(y, mo - 1, d, 12, 0, 0)
        return MedStore.epochDay(c.timeInMillis)
    }

    fun share(context: Context, uri: Uri) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, context.tr(R.string.pdf_share)))
    }

    // نفس تدرّج الشاشة: أزرق ← أخضر ← أصفر ← أحمر
    private fun ratioColor(r: Float): Int {
        val stops = intArrayOf(0xFF2F6BFF.toInt(), 0xFF1FA855.toInt(), 0xFFF2B705.toInt(), 0xFFE5383B.toInt())
        val t = r.coerceIn(0f, 1f) * (stops.size - 1)
        val i = t.toInt().coerceAtMost(stops.size - 2)
        val f = t - i
        fun ch(sh: Int) = (((stops[i] shr sh) and 255) * (1 - f) + ((stops[i + 1] shr sh) and 255) * f).toInt()
        return Color.rgb(ch(16), ch(8), ch(0))
    }
}
