package com.custom.vpnobratnotv

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Color
import android.os.Bundle
import android.os.IBinder
import android.view.Gravity
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import de.blinkt.openvpn.api.IOpenVPNAPIService
import kotlinx.coroutines.*
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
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

    private var vpnService: IOpenVPNAPIService? = null
    private lateinit var listContainer: LinearLayout
    private lateinit var statusText: TextView
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val targetUrl = "https://vpnobratno.info"
    private var pendingNode: VpnNode? = null

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(className: ComponentName, service: IBinder) {
            vpnService = IOpenVPNAPIService.Stub.asInterface(service)
            statusText.text = "OpenVPN подключен. Выберите сервер:"
        }

        override fun onServiceDisconnected(className: ComponentName) {
            vpnService = null
        }
    }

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

        val btnDisconnect = Button(this).apply {
            text = "Отключить VPN"
            isFocusable = true
            setOnClickListener {
                try { vpnService?.disconnect() } catch (_: Exception) {}
                statusText.text = "VPN отключен"
            }
        }

        header.addView(statusText)
        header.addView(btnRefresh)
        header.addView(btnDisconnect)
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
        bindOpenVpnService()
        loadServers()
    }

    private fun bindOpenVpnService() {
        val intent = Intent(IOpenVPNAPIService::class.java.name).apply {
            setPackage("de.blinkt.openvpn")
        }
        bindService(intent, connection, Context.BIND_AUTO_CREATE)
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
            statusText.text = "Найдено UDP-серверов: ${servers.size} (отсортировано по скорости):"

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

                    setOnClickListener { startConnectionFlow(node) }
                }
                listContainer.addView(btn)
                if (index == 0) btn.requestFocus()
            }
        }
    }

    private fun startConnectionFlow(node: VpnNode) {
        val service = vpnService
        if (service == null) {
            statusText.text = "Служба OpenVPN не найдена. Перезапустите приложение."
            bindOpenVpnService()
            return
        }

        try {
            val prepIntent = service.prepare(packageName)
            if (prepIntent != null) {
                pendingNode = node
                @Suppress("DEPRECATION")
                startActivityForResult(prepIntent, 70)
                return
            }
        } catch (e: Exception) {
            statusText.text = "Ошибка проверки прав: ${e.message}"
            return
        }

        connectToNode(node)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 70 && resultCode == RESULT_OK) {
            pendingNode?.let { connectToNode(it) }
            pendingNode = null
        } else if (requestCode == 70) {
            statusText.text = "Доступ к OpenVPN отклонён пользователем."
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

    private fun connectToNode(node: VpnNode) {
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
                vpnService?.startVPN(configText)
statusText.text = "Подключено: ${node.city} (${node.speedText}, ${node.uptime})"
} catch (e: Exception) {
statusText.text = "Ошибка запуска OpenVPN: ${e.message}"
}
}
}
override fun onDestroy() {
super.onDestroy()
unbindService(connection)
scope.cancel()
}
}
