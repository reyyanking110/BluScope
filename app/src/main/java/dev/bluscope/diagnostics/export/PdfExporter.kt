package dev.bluscope.diagnostics.export

import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import dev.bluscope.diagnostics.core.model.Severity
import java.io.IOException
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * PDF report renderer built on the platform [PdfDocument] API.
 *
 * A platform renderer was chosen over a PDF library for three reasons that matter here:
 * it adds no dependency to an APK that must stay small, it cannot be pulled in from an
 * artifact repository that CI may not reach, and it renders identically on every device
 * because the text layout is done by this class rather than by a font engine.
 *
 * Layout is deliberately simple and paginated by hand: header on every page, a page-number
 * footer, and section blocks that never split across a page boundary. Long content flows
 * onto additional pages.
 */
class PdfExporter {

    private object Layout {
        const val PAGE_WIDTH = 595 // A4 at 72 dpi
        const val PAGE_HEIGHT = 842
        const val MARGIN = 40f
        const val LINE_HEIGHT = 14f
        const val BODY_SIZE = 9f
        const val HEADING_SIZE = 13f
        const val TITLE_SIZE = 18f
        const val FOOTER_SIZE = 8f
    }

    /**
     * @throws IOException if the document cannot be written.
     */
    @Throws(IOException::class)
    fun export(data: ReportData, output: OutputStream) {
        val document = PdfDocument()
        val writer = PageWriter(document, data)
        try {
            writer.writeAll()
            document.writeTo(output)
        } finally {
            document.close()
        }
    }

    /**
     * Cursor-based paginator. Keeping this as a class (rather than passing a page and a
     * y-coordinate around) means the "does this fit? then new page" decision lives in one
     * method — [lineChecked] — and cannot be forgotten at a call site.
     */
    private class PageWriter(
        private val document: PdfDocument,
        private val data: ReportData,
    ) {
        private val body = Paint().apply {
            isAntiAlias = true
            textSize = Layout.BODY_SIZE
            color = 0xFF111827.toInt()
        }
        private val bold = Paint().apply {
            isAntiAlias = true
            textSize = Layout.BODY_SIZE
            color = 0xFF111827.toInt()
            isFakeBoldText = true
        }
        private val muted = Paint().apply {
            isAntiAlias = true
            textSize = Layout.BODY_SIZE
            color = 0xFF4B5563.toInt()
        }
        private val title = Paint().apply {
            isAntiAlias = true
            textSize = Layout.TITLE_SIZE
            color = 0xFF1D4ED8.toInt()
            isFakeBoldText = true
        }
        private val heading = Paint().apply {
            isAntiAlias = true
            textSize = Layout.HEADING_SIZE
            color = 0xFF111827.toInt()
            isFakeBoldText = true
        }
        private val footer = Paint().apply {
            isAntiAlias = true
            textSize = Layout.FOOTER_SIZE
            color = 0xFF6B7280.toInt()
        }
        private val critical = Paint().apply {
            isAntiAlias = true
            textSize = Layout.BODY_SIZE
            color = 0xFFB91C1C.toInt()
            isFakeBoldText = true
        }
        private val warning = Paint().apply {
            isAntiAlias = true
            textSize = Layout.BODY_SIZE
            color = 0xFFB45309.toInt()
            isFakeBoldText = true
        }

        private var page: PdfDocument.Page? = null
        private var pageNumber = 0
        private var y = 0f

        fun writeAll() {
            newPage()
            drawTitleBlock()
            drawCapabilities()
            drawBattery()
            drawDeviceInformation()
            drawTelemetry()
            drawLinkMetrics()
            drawBms()
            drawFindings()
            drawCaveats()
            finishPage()
        }

        // --- page plumbing ---------------------------------------------------------

        private fun newPage() {
            finishPage()
            pageNumber++
            val info = PdfDocument.PageInfo.Builder(Layout.PAGE_WIDTH, Layout.PAGE_HEIGHT, pageNumber).create()
            page = document.startPage(info)
            y = Layout.MARGIN

            // Running header on every page after the first keeps printed sheets identifiable.
            if (pageNumber > 1) {
                page!!.canvas.drawText(
                    "BlueScope — ${data.deviceName ?: data.address}",
                    Layout.MARGIN,
                    y,
                    muted,
                )
                y += Layout.LINE_HEIGHT
            }
        }

        private fun finishPage() {
            val current = page ?: return
            current.canvas.drawText(
                "Page $pageNumber",
                Layout.MARGIN,
                Layout.PAGE_HEIGHT - Layout.MARGIN / 2,
                footer,
            )
            document.finishPage(current)
            page = null
        }

        /** Ensures [height] fits before drawing; returns after possibly starting a page. */
        private fun reserve(height: Float) {
            if (y + height > Layout.PAGE_HEIGHT - Layout.MARGIN) newPage()
        }

        private fun line(text: String, paint: Paint = body, indent: Float = 0f) {
            reserve(Layout.LINE_HEIGHT)
            page!!.canvas.drawText(text, Layout.MARGIN + indent, y, paint)
            y += Layout.LINE_HEIGHT
        }

        /** Wraps at [width] characters, which is adequate for the body font and A4 width. */
        private fun paragraph(text: String, paint: Paint = body, indent: Float = 0f, width: Int = 95) {
            wrap(text, width).forEach { line(it, paint, indent) }
        }

        private fun gap(amount: Float = Layout.LINE_HEIGHT / 2) {
            y += amount
        }

        private fun sectionHeading(text: String) {
            reserve(Layout.LINE_HEIGHT * 2)
            gap(Layout.LINE_HEIGHT / 2)
            line(text, heading)
        }

        // --- sections --------------------------------------------------------------

        private fun drawTitleBlock() {
            line("BlueScope diagnostic report", title)
            y += 6f
            line("Device: ${data.deviceName ?: "Unnamed device"}", bold)
            line("Address: ${data.address}")
            line("Transports: ${data.transports.joinToString(", ").ifEmpty { "unknown" }}")
            val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US)
                .format(Date(data.generatedAtMillis))
            line("Generated: $stamp", muted)
            gap()
        }

        private fun drawCapabilities() {
            if (data.capabilities.isEmpty()) return
            sectionHeading("Capabilities")
            data.capabilities.forEach { capability ->
                line("${capability.label}: ${capability.state}", bold)
                paragraph(capability.detail, muted, indent = 10f)
                paragraph("Evidence: ${capability.evidence}", muted, indent = 10f)
            }
        }

        private fun drawBattery() {
            val battery = data.battery ?: return
            sectionHeading("Battery")
            if (battery.levelPercent != null) {
                line("Level: ${fmt(battery.levelPercent, 1)} %")
            } else {
                line("Level: not reported by this device", muted)
                battery.levelNote?.let { paragraph(it, muted, indent = 10f) }
            }
            battery.voltageVolts?.let { line("Voltage: ${fmt(it, 3)} V") }
            battery.currentAmps?.let { line("Current: ${fmt(it, 3)} A") }
            battery.temperatureCelsius?.let { line("Temperature: ${fmt(it, 1)} °C") }
            battery.designCapacityMah?.let { line("Design capacity: ${fmt(it, 0)} mAh") }
            battery.charging?.let { line("Charging: ${if (it) "yes" else "no"}") }
            battery.caseLevelPercent?.let { level ->
                line("Case level: ${fmt(level, 1)} % (${battery.caseVendor ?: "vendor"})")
                battery.caseSource?.let { paragraph(it, muted, indent = 10f) }
            }
            line(
                "Only values actually exposed by the device are listed; nothing is inferred " +
                    "from the battery percentage.",
                muted,
            )
        }

        private fun drawDeviceInformation() {
            val info = data.deviceInformation ?: return
            sectionHeading("Device information")
            val rows = listOfNotNull(
                info.manufacturer?.let { "Manufacturer" to it },
                info.model?.let { "Model" to it },
                info.serial?.let { "Serial" to it },
                info.hardware?.let { "Hardware" to it },
                info.firmware?.let { "Firmware" to it },
                info.software?.let { "Software" to it },
                info.systemId?.let { "System ID" to it },
                info.pnpId?.let { "PnP ID" to it },
            )
            if (rows.isEmpty()) {
                line("The device exposes no readable Device Information characteristics.", muted)
            } else {
                rows.forEach { (label, value) -> line("$label: $value") }
            }
        }

        private fun drawTelemetry() {
            if (data.telemetry.isEmpty()) return
            sectionHeading("Telemetry")
            data.telemetry.forEach { row ->
                val rendered = row.textValue ?: row.value?.let { fmt(it, 3) } ?: "—"
                val unit = if (row.unit.isNotEmpty() && row.textValue == null) " ${row.unit}" else ""
                line("${row.metric}: $rendered$unit (${row.provenance})")
                row.note?.let { paragraph(it, muted, indent = 10f) }
            }
        }

        private fun drawLinkMetrics() {
            sectionHeading("Link metrics")
            with(data.linkMetrics) {
                line("Quality: $quality")
                filteredRssiDbm?.let { line("Filtered RSSI: ${fmt(it, 1)} dBm") }
                rawRssiDbm?.let { line("Raw RSSI: $it dBm") }
                jitterDb?.let { line("Jitter (1σ): ${fmt(it, 2)} dB") }
                trendDbPerMinute?.let { line("Trend: ${fmt(it, 2)} dB/min") }
                estimatedDistanceMetres?.let { line("Estimated distance: ${fmt(it, 2)} m (estimate)") }
                packetLossPercent?.let { line("Packet loss: ${fmt(it, 1)} %") }
                advertisingIntervalMillis?.let { line("Advertising interval: $it ms") }
                connectionIntervalMillis?.let { line("Connection interval: ${fmt(it, 2)} ms") }
                theoreticalThroughputKbps?.let {
                    line("Throughput ceiling: ${fmt(it, 1)} kbit/s (theoretical)")
                }
                mtu?.let { line("MTU: $it bytes") }
            }
        }

        private fun drawBms() {
            val bms = data.bms ?: return
            sectionHeading("Battery management system")
            line("Protocol: ${bms.protocol}", bold)
            line("Support: ${bms.support}", muted)
            bms.packVoltageVolts?.let { line("Pack voltage: ${fmt(it, 2)} V") }
            bms.packCurrentAmps?.let { line("Pack current: ${fmt(it, 2)} A") }
            bms.stateOfChargePercent?.let { line("State of charge: ${fmt(it, 1)} %") }
            bms.designCapacityAh?.let { line("Design capacity: ${fmt(it, 2)} Ah") }
            bms.cycleCount?.let { line("Cycle count: $it") }
            if (bms.cellVoltagesVolts.isNotEmpty()) {
                line("Cells (${bms.cellVoltagesVolts.size}):")
                bms.cellVoltagesVolts.forEachIndexed { index, volts ->
                    line("Cell ${index + 1}: ${fmt(volts, 3)} V", body, indent = 10f)
                }
            }
            bms.temperaturesCelsius.forEachIndexed { index, celsius ->
                line("Temperature ${index + 1}: ${fmt(celsius, 1)} °C", body, indent = 10f)
            }
            bms.notes.forEach { paragraph(it, muted, indent = 10f) }
        }

        private fun drawFindings() {
            if (data.findings.isEmpty()) return
            sectionHeading("Findings")
            data.findings.forEachIndexed { index, finding ->
                val paint = when (finding.severity) {
                    Severity.CRITICAL.label -> critical
                    Severity.WARNING.label -> warning
                    else -> bold
                }
                line("${index + 1}. [${finding.severity}] ${finding.title}", paint)
                paragraph(finding.detail, body, indent = 14f)
                finding.evidence.forEach { (key, value) ->
                    paragraph("· $key: $value", muted, indent = 18f)
                }
                finding.remediation?.let { paragraph("→ $it", muted, indent = 14f) }
                gap(4f)
            }
        }

        private fun drawCaveats() {
            sectionHeading("Caveats")
            data.caveats.forEach { paragraph("• $it", muted) }
        }

        // --- helpers ---------------------------------------------------------------

        private fun fmt(value: Double, decimals: Int): String =
            String.format(Locale.US, "%.${decimals}f", value)

        /** Greedy word wrap. Long unbroken tokens are hard-split so they cannot overflow. */
        private fun wrap(text: String, width: Int): List<String> {
            if (text.isEmpty()) return listOf("")
            val lines = mutableListOf<String>()
            val current = StringBuilder()
            text.split(' ').forEach { word ->
                var candidate = word
                while (candidate.length > width) {
                    if (current.isNotEmpty()) {
                        lines += current.toString()
                        current.clear()
                    }
                    lines += candidate.substring(0, width)
                    candidate = candidate.substring(width)
                }
                if (current.isEmpty()) {
                    current.append(candidate)
                } else if (current.length + 1 + candidate.length <= width) {
                    current.append(' ').append(candidate)
                } else {
                    lines += current.toString()
                    current.clear()
                    current.append(candidate)
                }
            }
            if (current.isNotEmpty()) lines += current.toString()
            return lines
        }
    }

    companion object {
        const val FILE_EXTENSION = "pdf"
        const val MIME_TYPE = "application/pdf"
    }
}
