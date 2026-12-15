package com.custom.vpnobratnotv

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import kotlinx.coroutines.*
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.io.File
import java.net.URL

data class VpnNode(
    val city: String,
    val uptime: String,
    val speedMbps: Int,
    val speedText: String,
    val protoLabel: String,
    val ovpnUrl: String
)

class MainActivity : AppCompatActivity() {

    private lateinit var listContainer: LinearLayout
    private lateinit var statusText: TextView
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val targetUrl = "https://vpnobratno.info"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#121212"))
            setPadding(48, 36, 48, 36)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        statusText = TextView(this).apply {
            text = "Инициализация..."
            textSize = 18f
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val btnRefresh = Button(this).apply {
            text = "Обновить список"
            isFocusable = true
            setOnClickListener { loadServers() }
        }

        val btnOpenVpn = Button(this).apply {
            text = "Открыть OpenVPN"
            isFocusable = true
            setOnClickListener {
                val launch = packageManager.getLaunchIntentForPackage("de.blinkt.openvpn")
                if (launch != null) startActivity(launch)
            }
        }

        header.addView(statusText)
        header.addView(btnRefresh)
        header.addView(btnOpenVpn)
        root.addView(header)

        val scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ).apply { topMargin = 24 }
        }

        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scrollView.addView(listContainer)
        root.addView(scrollView)

        setContentView(root)
        loadServers()
    }

    private fun loadServers() {
        statusText.text = "Загрузка UDP-серверов с сайта..."
        listContainer.removeAllViews()

        scope.launch {
            val servers = withContext(Dispatchers.IO) { parseUdpServers() }
            if (servers.isEmpty()) {
                statusText.text = "UDP-серверы не найдены. Нажмите «Обновить список»."
                return@launch
            }
            statusText.text = "Найдено UDP-серверов: ${servers.size} (выберите для запуска):"

            servers.forEachIndexed { index, node ->
                val btn = Button(this@MainActivity).apply {
                    text = "${index + 1}. ${node.city} [${node.protoLabel}]  |  ${node.speedText}  |  ${node.uptime}"
                    textSize = 17f
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    setPadding(32, 24, 32, 24)
                    isFocusable = true
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = 12 }

                    setOnClickListener { downloadAndLaunch(node) }
                }
                listContainer.addView(btn)
                if (index == 0) btn.requestFocus()
            }
        }
    }

    private fun parseUdpServers(): List<VpnNode> {
        val result = mutableListOf<VpnNode>()
        try {
            val doc = Jsoup.connect(targetUrl)
                .userAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
                .timeout(15000)
                .get()

            val allButtons: List<Element> = doc.select("a, button").toList()
            val udpLinks = allButtons.filter { el ->
                val t = el.text().trim()
                t.equals("UDP", ignoreCase = true) || t.equals("IP UDP", ignoreCase = true)
            }

            val processedCards = mutableSetOf<Element>()

            for (link in udpLinks) {
                var card: Element? = link.parent()
                while (card != null && !card.text().contains("Скорость")) {
                    card = card.parent()
                }
                if (card == null || processedCards.contains(card)) continue
                processedCards.add(card)

                val cardButtons: List<Element> = card.select("a, button").toList()
                val cardUdpButtons = cardButtons.filter { el ->
                    val t = el.text().trim()
                    t.equals("UDP", ignoreCase = true) || t.equals("IP UDP", ignoreCase = true)
                }
                val chosenBtn = cardUdpButtons.firstOrNull { it.text().trim().equals("UDP", true) }
                    ?: cardUdpButtons.firstOrNull()
                    ?: continue

                val ovpnUrl = extractUrl(chosenBtn)
                if (ovpnUrl.isEmpty()) continue

                val cardText = card.text()

                val city = card.selectFirst("b, strong, h1, h2, h3, h4")?.text()?.trim()
                    ?: cardText.substringBefore("Регион:").trim().take(30)

                val uptimeMatch = Regex("""В сети[^.]*\.""").find(cardText)
                val uptime = uptimeMatch?.value?.trim() ?: "Время неизвестно"

                val speedMatch = Regex("""Скорость\s*(\d+)\s*Мб/с""").find(cardText)
                val speedMbps = speedMatch?.groupValues?.get(1)?.toIntOrNull() ?: 0
                val speedText = if (speedMbps > 0) "$speedMbps Мб/с" else "Скорость н/д"

                result.add(
                    VpnNode(
                        city = city,
                        uptime = uptime,
                        speedMbps = speedMbps,
                        speedText = speedText,
                        protoLabel = chosenBtn.text().trim(),
                        ovpnUrl = ovpnUrl
                    )
                )
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }

        return result.sortedByDescending { it.speedMbps }
    }

    private fun extractUrl(el: Element): String {
        val absHref = el.absUrl("href")
        if (absHref.isNotEmpty() && !absHref.endsWith("#")) return absHref

        val onclick = el.attr("onclick")
        val match = Regex("""['"](https?://[^'"]+|/[^'"]+\.ovpn[^'"]*)['"]""").find(onclick)
        if (match != null) {
            val raw = match.groupValues[1]
            return if (raw.startsWith("http")) raw else "https://vpnobratno.info$raw"
        }
        return ""
    }

    private fun downloadAndLaunch(node: VpnNode) {
        statusText.text = "Скачивание ${node.city} [${node.protoLabel}]..."
        scope.launch {
            val configText = withContext(Dispatchers.IO) {
                try {
                    URL(node.ovpnUrl).readText()
                } catch (e: Exception) {
                    null
                }
            }

            if (configText.isNullOrBlank() || !configText.contains("remote ")) {
                statusText.text = "Файл недоступен на сайте (${node.city}). Выберите другой."
                return@launch
            }

            try {
                val outFile = File(cacheDir, "VPN_Obratno_Active.ovpn")
                outFile.writeText(configText)

                val uri = FileProvider.getUriForFile(
                    this@MainActivity,
                    "com.custom.vpnobratnotv.fileprovider",
                    outFile
                )

                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/x-openvpn-profile")
                    setPackage("de.blinkt.openvpn")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(intent)
                statusText.text = "Передано в OpenVPN: ${node.city}"
            } catch (e: Exception) {
                statusText.text = "Ошибка передачи файла: ${e.message}"
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }
}
