package com.example.phototogpx

import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import com.example.phototogpx.databinding.ActivityMainBinding
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import java.util.Locale

data class GeoPoint(val name: String, val lat: Double, val lon: Double, val raw: String)

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    private val pickImageLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let { processImageUri(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnPickImage.setOnClickListener {
            pickImageLauncher.launch("image/*")
        }

        binding.btnSaveGpx.setOnClickListener {
            val points = parseCoordinates(binding.etRawText.text.toString())
            if (points.isEmpty()) {
                Toast.makeText(this, "Координаты не найдены", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val gpx = buildGpx(points, binding.cbLoopRoute.isChecked)
            saveToDownloads(gpx)
        }

        binding.btnShareGpx.setOnClickListener {
            val points = parseCoordinates(binding.etRawText.text.toString())
            if (points.isEmpty()) {
                Toast.makeText(this, "Координаты не найдены", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val gpx = buildGpx(points, binding.cbLoopRoute.isChecked)
            shareGpxFile(gpx)
        }
    }

    private fun processImageUri(uri: Uri) {
        binding.ivPreview.setImageURI(uri)
        binding.tvStatus.text = "Распознавание текста (офлайн)..."

        val image = InputImage.fromFilePath(this, uri)
        recognizer.process(image)
            .addOnSuccessListener { visionText ->
                val text = visionText.text
                binding.etRawText.setText(text)
                val found = parseCoordinates(text)
                binding.tvStatus.text = "Найдено точек: ${found.size}"
            }
            .addOnFailureListener { e ->
                binding.tvStatus.text = "Ошибка OCR: ${e.message}"
            }
    }

    /**
     * Парсит форматы:
     * 1) DDM: N 53° 56.933', E 058° 42.005'
     * 2) DD:  53.948883, 58.700083
     */
    private fun parseCoordinates(input: String): List<GeoPoint> {
        val result = mutableListOf<GeoPoint>()
        val clean = input.replace(',', '.').replace('’', '\'').replace('”', '"')

        val ddmRegex = Regex(
            """([NS])\s*(\d{1,2})\s*[°º]?\s*(\d{1,2}(?:\.\d+)?)\s*[']?\s*([EW])\s*(\d{1,3})\s*[°º]?\s*(\d{1,2}(?:\.\d+)?)\s*[']?""",
            RegexOption.IGNORE_CASE
        )

        ddmRegex.findAll(clean).forEachIndexed { idx, match ->
            val latSign = if (match.groupValues[1].uppercase() == "S") -1 else 1
            val latDeg = match.groupValues[2].toDouble()
            val latMin = match.groupValues[3].toDouble()
            val lat = latSign * (latDeg + latMin / 60.0)

            val lonSign = if (match.groupValues[4].uppercase() == "W") -1 else 1
            val lonDeg = match.groupValues[5].toDouble()
            val lonMin = match.groupValues[6].toDouble()
            val lon = lonSign * (lonDeg + lonMin / 60.0)

            result.add(GeoPoint("Точка ${idx + 1}", lat, lon, match.value))
        }

        if (result.isNotEmpty()) return result

        val ddRegex = Regex("""(-?\d{1,2}\.\d{3,})\s*[;\s]+\s*(-?\d{1,3}\.\d{3,})""")
        ddRegex.findAll(input).forEachIndexed { idx, match ->
            val lat = match.groupValues[1].toDoubleOrNull()
            val lon = match.groupValues[2].toDoubleOrNull()
            if (lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0) {
                result.add(GeoPoint("Точка ${idx + 1}", lat, lon, match.value))
            }
        }

        return result
    }

    private fun buildGpx(points: List<GeoPoint>, loopRoute: Boolean): String {
        val sb = StringBuilder()
        sb.appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        sb.appendLine("""<gpx version="1.1" creator="PhotoToGPX">""")

        points.forEach { p ->
            val latStr = String.format(Locale.US, "%.6f", p.lat)
            val lonStr = String.format(Locale.US, "%.6f", p.lon)
            sb.appendLine("""  <wpt lat="$latStr" lon="$lonStr"><name>${p.name}</name></wpt>""")
        }

        if (loopRoute && points.size >= 2) {
            sb.appendLine("""  <rte><name>Кольцевой маршрут</name>""")
            val routeList = points + points.first()
            routeList.forEachIndexed { i, p ->
                val latStr = String.format(Locale.US, "%.6f", p.lat)
                val lonStr = String.format(Locale.US, "%.6f", p.lon)
                sb.appendLine("""    <rtept lat="$latStr" lon="$lonStr"><name>${i + 1}. ${p.name}</name></rtept>""")
            }
            sb.appendLine("""  </rte>""")
        }

        sb.appendLine("""</gpx>""")
        return sb.toString()
    }

    private fun saveToDownloads(gpxContent: String) {
        val fileName = "points_${System.currentTimeMillis()}.gpx"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/gpx+xml")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            uri?.let {
                contentResolver.openOutputStream(it)?.use { out ->
                    out.write(gpxContent.toByteArray(Charsets.UTF_8))
                }
                Toast.makeText(this, "Сохранено в Загрузки: $fileName", Toast.LENGTH_LONG).show()
            }
        } else {
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val file = File(dir, fileName)
            file.writeText(gpxContent, Charsets.UTF_8)
            Toast.makeText(this, "Сохранено: ${file.absolutePath}", Toast.LENGTH_LONG).show()
        }
    }

    private fun shareGpxFile(gpxContent: String) {
        val cacheFile = File(cacheDir, "route.gpx")
        cacheFile.writeText(gpxContent, Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", cacheFile)

        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/gpx+xml"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "Открыть GPX в навигаторе"))
    }
}
