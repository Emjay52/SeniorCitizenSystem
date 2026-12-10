package com.valencia.seniorbenefit.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import androidx.lifecycle.Observer
import com.valencia.seniorbenefit.data.Option
import com.valencia.seniorbenefit.data.Report
import com.valencia.seniorbenefit.data.Repository
import com.valencia.seniorbenefit.data.Result
import com.valencia.seniorbenefit.data.json
import java.io.ByteArrayOutputStream
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ReportsFragment : BoxFragment() {
    private val types = listOf(
        Option("registrations", "Senior Citizen Registration"), Option("beneficiaries", "Beneficiary List"),
        Option("approved", "Approved Applications"), Option("pending", "Pending Applications"),
        Option("rejected", "Rejected Applications"), Option("distribution", "Financial Assistance Distribution"),
        Option("transactions", "Financial Transaction History"), Option("discounts", "Discount Management Records")
    )
    private var type = types[0]
    private val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    private var from = today.substring(0, 4) + "-01-01"
    private var to = today
    private var report: Report? = null
    private var reportTitle = ""

    override fun build() {
        val context = requireContext()
        val search = EditText(context).apply { hint = "Search inside report (optional)"; inputType = InputType.TYPE_CLASS_TEXT }
        var typeButton: Button? = null
        var fromButton: Button? = null
        var toButton: Button? = null
        typeButton = box.button("Report: ${type.label}") {
            pickOption(context, "Report", types) { type = it; typeButton?.text = "Report: ${it.label}" }
        }
        fromButton = box.button("From: $from") { pickDate(context, from) { from = it; fromButton?.text = "From: $it" } }
        toButton = box.button("To: $to") { pickDate(context, to) { to = it; toButton?.text = "To: $it" } }
        box.addView(search)
        box.button("Generate report") {
            report = null
            reportTitle = "${type.label} ($from to $to)"
            vm.load("admin/report", json("type" to type.value, "from" to from, "to" to to, "search" to search.text))
        }
        val summary = box.text("", 18f, true)
        val pdf = box.button("Save as PDF") { save("application/pdf", "report.pdf", 1) }
        val print = box.button("Print") { printReport() }
        val csv = box.button("Export CSV (spreadsheet)") { save("text/csv", "report.csv", 2) }
        val preview = box.text("", 15f)
        fun enable(on: Boolean) { pdf.isEnabled = on; print.isEnabled = on; csv.isEnabled = on }
        enable(report != null)

        vm.loaded.observe(viewLifecycleOwner, Observer { result ->
            if (result is Result.Success) {
                val r = Repository.gson.fromJson(result.data, Report::class.java)
                report = r
                summary.text = "$reportTitle\n${r.summary}"
                preview.text = r.rows.take(50).joinToString("\n\n") { row ->
                    r.columns.indices.joinToString("\n") { "${r.columns[it]}: ${row[it]}" }
                } + if (r.rows.size > 50) "\n\nSave or print to see all rows." else ""
                enable(true)
            } else if (result is Result.Failure) {
                enable(false)
                requireActivity().handle(result)
            }
        })
    }

    private fun save(mime: String, name: String, request: Int) {
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType(mime).putExtra(Intent.EXTRA_TITLE, name), request)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (resultCode != Activity.RESULT_OK) return
        val r = report ?: run { requireContext().alert("Generate the report again, then save."); return }
        try {
            val bytes = if (requestCode == 1) pdfBytes(reportTitle, r) else csvText(r).toByteArray(Charsets.UTF_8)
            requireContext().contentResolver.openOutputStream(uri)!!.use { it.write(bytes) }
            requireContext().toast("Saved.")
        } catch (e: IOException) {
            requireContext().alert("Could not save the file.")
        }
    }

    private fun printReport() {
        val r = report ?: return
        val bytes = pdfBytes(reportTitle, r)
        val manager = requireActivity().getSystemService(Context.PRINT_SERVICE) as PrintManager
        manager.print(reportTitle, object : PrintDocumentAdapter() {
            override fun onLayout(old: PrintAttributes?, new: PrintAttributes, signal: CancellationSignal,
                                  callback: LayoutResultCallback, extras: Bundle?) {
                if (signal.isCanceled) callback.onLayoutCancelled()
                else callback.onLayoutFinished(PrintDocumentInfo.Builder("report.pdf")
                    .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).build(), old != new)
            }
            override fun onWrite(pages: Array<out PageRange>, destination: ParcelFileDescriptor,
                                 signal: CancellationSignal, callback: WriteResultCallback) {
                try {
                    FileOutputStream(destination.fileDescriptor).use { it.write(bytes) }
                    callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                } catch (e: IOException) {
                    callback.onWriteFailed(e.message)
                }
            }
        }, PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.ISO_A4.asLandscape()).build())
    }

    private fun csvText(r: Report): String {
        fun cell(v: String): String {
            // Stop spreadsheet apps from running text as a formula.
            val safe = if (v.isNotEmpty() && v[0] in "=+-@") "'$v" else v
            return "\"" + safe.replace("\"", "\"\"") + "\""
        }
        return "﻿" + (listOf(r.columns) + r.rows).joinToString("\r\n") { row -> row.joinToString(",") { cell(it) } }
    }

    /** A4 landscape table with wrapped cells and repeated headers. */
    private fun pdfBytes(title: String, r: Report): ByteArray {
        val document = PdfDocument()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val margin = 30f
        val width = (842f - margin * 2) / r.columns.size
        var number = 0
        var y = 0f
        var page: PdfDocument.Page? = null

        fun wrap(text: String): List<String> {
            val lines = ArrayList<String>()
            var rest = text.replace('\n', ' ')
            while (rest.isNotEmpty() && lines.size < 6) {
                var n = maxOf(1, paint.breakText(rest, true, width - 4, null))
                if (n < rest.length) rest.lastIndexOf(' ', n).let { if (it > 0) n = it }
                lines.add(rest.substring(0, n))
                rest = rest.substring(n).trim()
            }
            return lines
        }
        fun drawRow(row: List<String>, bold: Boolean) {
            paint.textSize = 9f
            paint.isFakeBoldText = bold
            val cells = row.map { wrap(it) }
            cells.forEachIndexed { i, lines ->
                lines.forEachIndexed { j, line -> page!!.canvas.drawText(line, margin + i * width, y + j * 11, paint) }
            }
            y += (cells.map { it.size }.maxOrNull() ?: 1).coerceAtLeast(1) * 11 + 5
        }
        fun newPage() {
            page?.let { document.finishPage(it) }
            page = document.startPage(PdfDocument.PageInfo.Builder(842, 595, ++number).create())
            paint.textSize = 14f
            paint.isFakeBoldText = true
            page!!.canvas.drawText(title, margin, margin + 6, paint)
            paint.textSize = 9f
            paint.isFakeBoldText = false
            page!!.canvas.drawText("${r.summary} | Page $number", margin, margin + 22, paint)
            y = margin + 44
            drawRow(r.columns, true)
        }

        newPage()
        r.rows.forEach {
            if (y > 595 - margin - 66) newPage()
            drawRow(it, false)
        }
        page?.let { document.finishPage(it) }
        val out = ByteArrayOutputStream()
        document.writeTo(out)
        document.close()
        return out.toByteArray()
    }
}
