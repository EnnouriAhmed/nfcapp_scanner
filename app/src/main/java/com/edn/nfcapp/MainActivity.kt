package com.edn.nfcapp

import android.app.AlertDialog
import android.app.PendingIntent
import android.content.Intent
import android.content.IntentFilter
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.*
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.edn.nfcapp.emv.EmvReader
import com.google.android.material.switchmaterial.SwitchMaterial
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*

class MainActivity : AppCompatActivity() {

    private var nfcAdapter: NfcAdapter? = null

    private lateinit var statusTv: TextView
    private lateinit var categoryTv: TextView
    private lateinit var outputTv: TextView

    private lateinit var riskySwitch: SwitchMaterial

    private lateinit var addButton: Button
    private lateinit var historyButton: Button

    private lateinit var tvTotal: TextView
    private lateinit var tvScheme: TextView
    private lateinit var tvPan: TextView
    private lateinit var tvCardholder: TextView
    private lateinit var tvExpires: TextView
    private lateinit var btnScan: Button

    private var lastScan: JSONObject? = null

    private val prefs by lazy { getSharedPreferences("nfcapp_collection", MODE_PRIVATE) }
    private val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())

    private fun riskyMode(): Boolean = prefs.getBoolean("risky_pan", false)

    private val scanLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != RESULT_OK) return@registerForActivityResult
            val json = result.data?.getStringExtra("scan_json") ?: return@registerForActivityResult
            val scan = JSONObject(json)
            lastScan = scan
            addButton.isEnabled = true

            outputTv.text = scan.toString(2)
            statusTv.text = "Scan termine. Ajouter a la collection ?"

            if (scan.optString("type") == "BANK_CARD") {
                applyCardPreviewFromScan(scan)
                categoryTv.text = "Categorie: Carte bancaire (EMV)"
            } else {
                categoryTv.text = "Catégorie: ${scan.optString("category", "Tag NFC")}"
            }
        }

    private val pendingIntent: PendingIntent by lazy {
        val intent = Intent(this, javaClass).apply { addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP) }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        PendingIntent.getActivity(this, 0, intent, flags)
    }

    private val intentFilters: Array<IntentFilter> by lazy {
        arrayOf(
            IntentFilter(NfcAdapter.ACTION_TECH_DISCOVERED),
            IntentFilter(NfcAdapter.ACTION_TAG_DISCOVERED),
            IntentFilter(NfcAdapter.ACTION_NDEF_DISCOVERED),
        )
    }

    private val techLists: Array<Array<String>> by lazy {
        arrayOf(
            arrayOf(IsoDep::class.java.name),
            arrayOf(Ndef::class.java.name),
            arrayOf(MifareClassic::class.java.name),
            arrayOf(MifareUltralight::class.java.name),
            arrayOf(NfcA::class.java.name),
            arrayOf(NfcB::class.java.name),
            arrayOf(NfcF::class.java.name),
            arrayOf(NfcV::class.java.name),
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusTv = findViewById(R.id.status)
        categoryTv = findViewById(R.id.category)
        outputTv = findViewById(R.id.output)

        riskySwitch = findViewById(R.id.riskySwitch)

        addButton = findViewById(R.id.addButton)
        historyButton = findViewById(R.id.historyButton)

        tvTotal = findViewById(R.id.tvTotal)
        tvScheme = findViewById(R.id.tvScheme)
        tvPan = findViewById(R.id.tvPan)
        tvCardholder = findViewById(R.id.tvCardholder)
        tvExpires = findViewById(R.id.tvExpires)
        btnScan = findViewById(R.id.btnScan)

        addButton.isEnabled = false

        nfcAdapter = NfcAdapter.getDefaultAdapter(this)
        if (nfcAdapter == null) {
            statusTv.text = "NFC non supporte."
            categoryTv.text = "Categorie: -"
            return
        }
        if (nfcAdapter?.isEnabled != true) {
            statusTv.text = "Active le NFC."
            categoryTv.text = "Categorie: -"
            return
        }

        riskySwitch.isChecked = prefs.getBoolean("risky_pan", false)
        riskySwitch.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean("risky_pan", isChecked).apply()
            statusTv.text = if (isChecked) "Mode risque active: PAN complet affiche" else "Mode risque desactive: PAN masque"
            refreshPreviewFromCollection()
        }

        btnScan.setOnClickListener {
            lastScan = null
            addButton.isEnabled = false
            statusTv.text = "Ouverture du scanner..."
            scanLauncher.launch(Intent(this, ScanActivity::class.java))
        }

        findViewById<android.view.View>(R.id.cardPreview).setOnClickListener {
            showCollectionDialog()
        }

        addButton.setOnClickListener {
            val scan = lastScan
            if (scan == null) {
                statusTv.text = "Rien à ajouter."
                return@setOnClickListener
            }
            if (scan.optString("type") == "BANK_CARD") {
                val pan = scan.optString("pan", "")
                if (pan.isNotBlank()) {
                    scan.remove("pan")
                    scan.put("panMasked", maskPan(pan))
                }
            }
            addToCollection(scan)
            statusTv.text = "Ajoute a la collection"
            addButton.isEnabled = false
            updateTotalCards()
            refreshPreviewFromCollection()
        }

        historyButton.setOnClickListener { showCollectionDialog() }

        statusTv.text = "Pret. Appuie sur Scanner une nouvelle carte."
        categoryTv.text = "Categorie: -"
        outputTv.text = "Scanne une carte pour afficher les details."

        updateTotalCards()
        refreshPreviewFromCollection()
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        nfcAdapter?.enableForegroundDispatch(this, pendingIntent, intentFilters, techLists)
    }

    override fun onPause() {
        super.onPause()
        nfcAdapter?.disableForegroundDispatch(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent) {
        val action = intent.action ?: return
        if (
            action != NfcAdapter.ACTION_TECH_DISCOVERED &&
            action != NfcAdapter.ACTION_TAG_DISCOVERED &&
            action != NfcAdapter.ACTION_NDEF_DISCOVERED
        ) return

        val tag: Tag = intent.getParcelableExtra(NfcAdapter.EXTRA_TAG) ?: return
        val techs = tag.techList?.toList().orEmpty()
        val uidHex = tag.id?.toHex() ?: "N/A"

        val isoDep = IsoDep.get(tag)
        if (isoDep != null) {
            try {
                isoDep.connect()
                isoDep.timeout = 3000

                val info = EmvReader.readCard(isoDep)
                val looksLikeEmv = info.ppseOk || info.aids.isNotEmpty() || !info.scheme.isNullOrBlank()

                if (looksLikeEmv) {
                    categoryTv.text = "Categorie: Carte bancaire (EMV)"
                    statusTv.text = "CB detectee. Scan termine."
                    addButton.isEnabled = true

                    val scan = JSONObject().apply {
                        put("type", "BANK_CARD")
                        put("uid", uidHex)
                        put("time", dateFmt.format(Date()))
                        put("scheme", info.scheme ?: "Inconnu")
                        put("aids", JSONArray(info.aids))
                        if (!info.pan.isNullOrBlank()) put("pan", info.pan)
                        if (!info.expiry.isNullOrBlank()) put("expiry", info.expiry)
                        if (!info.cardholderName.isNullOrBlank()) put("cardholderName", info.cardholderName)
                        put("techs", JSONArray(techs))
                    }

                    lastScan = scan
                    applyCardPreviewFromScan(scan)
                    outputTv.text = scan.toString(2)
                    statusTv.text = "Scan termine. Ajouter a la collection ?"
                    return
                }

            } catch (_: Exception) {
            } finally {
                try { isoDep.close() } catch (_: Exception) {}
            }
        }
    }

    private fun applyCardPreviewFromScan(scan: JSONObject) {
        val scheme = scan.optString("scheme", "Inconnu")
        val expiryRaw = scan.optString("expiry", "")
        val name = scan.optString("cardholderName", "")

        val panFull = scan.optString("pan", "")
        val panMasked = scan.optString("panMasked", "")
        val panDisplay = when {
            panFull.isNotBlank() && riskyMode() -> formatPanGroups(panFull)
            panFull.isNotBlank() -> formatPanGroups(maskPan(panFull))
            panMasked.isNotBlank() -> formatPanGroups(panMasked)
            else -> "XXXX XXXX XXXX XXXX"
        }

        tvScheme.text = scheme.uppercase(Locale.getDefault())
        tvPan.text = panDisplay
        tvCardholder.text = if (name.isNotBlank()) name.uppercase(Locale.getDefault()) else "-"
        tvExpires.text = formatExpiry(expiryRaw)
    }

    private fun refreshPreviewFromCollection() {
        val arr = loadCollection()
        for (i in arr.length() - 1 downTo 0) {
            val o = arr.getJSONObject(i)
            if (o.optString("type") == "BANK_CARD") {
                applyCardPreviewFromScan(o)
                return
            }
        }
        tvScheme.text = "-"
        tvPan.text = "XXXX XXXX XXXX XXXX"
        tvCardholder.text = "-"
        tvExpires.text = "-"
    }

    private fun updateTotalCards() {
        val arr = loadCollection()
        var count = 0
        for (i in 0 until arr.length()) {
            if (arr.getJSONObject(i).optString("type") == "BANK_CARD") count++
        }
        tvTotal.text = count.toString()
    }

    private fun showCollectionDialog() {
        val arr = loadCollection()
        if (arr.length() == 0) {
            AlertDialog.Builder(this)
                .setTitle("Collection")
                .setMessage("Aucune carte/tag enregistré.")
                .setPositiveButton("OK", null)
                .show()
            return
        }

        val items = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val time = o.optString("time", "?")
            val uid = o.optString("uid", "N/A")
            val type = o.optString("type", "TAG")
            val label = when (type) {
                "BANK_CARD" -> "CB ${o.optString("scheme", "Inconnu")}"
                else -> o.optString("category", "Tag")
            }
            items.add("$label - UID $uid - $time")
        }

        AlertDialog.Builder(this)
            .setTitle("Collection (${items.size})")
            .setItems(items.toTypedArray()) { _, which ->
                val o = arr.getJSONObject(which)
                outputTv.text = o.toString(2)
                statusTv.text = "Affichage élément #${which + 1}"
                if (o.optString("type") == "BANK_CARD") applyCardPreviewFromScan(o)
            }
            .setNegativeButton("Fermer", null)
            .setNeutralButton("Vider") { _, _ ->
                prefs.edit().remove("items").apply()
                statusTv.text = "Collection videe."
                outputTv.text = "Details..."
                addButton.isEnabled = false
                lastScan = null
                updateTotalCards()
                refreshPreviewFromCollection()
            }
            .show()
    }

    private fun loadCollection(): JSONArray {
        val raw = prefs.getString("items", null) ?: return JSONArray()
        return try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
    }

    private fun addToCollection(item: JSONObject) {
        val arr = loadCollection()

        val uid = item.optString("uid", "")
        val type = item.optString("type", "")
        val key = when (type) {
            "BANK_CARD" -> item.optString("scheme", "")
            else -> item.optString("category", "")
        }

        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val ouid = o.optString("uid", "")
            val otype = o.optString("type", "")
            val okey = when (otype) {
                "BANK_CARD" -> o.optString("scheme", "")
                else -> o.optString("category", "")
            }
            if (ouid == uid && otype == type && okey == key) return
        }

        arr.put(item)
        prefs.edit().putString("items", arr.toString()).apply()
    }

    private fun maskPan(pan: String): String {
        if (pan.length < 10) return pan
        return pan.take(6) + "******" + pan.takeLast(4)
    }

    private fun formatExpiry(expiryHexOrRaw: String): String {
        val digits = expiryHexOrRaw.filter { it.isDigit() }
        if (digits.length >= 4) {
            val yy = digits.substring(0, 2)
            val mm = digits.substring(2, 4)
            val month = mm.toIntOrNull()
            if (month != null && month in 1..12) return "$mm/$yy"
        }
        return if (expiryHexOrRaw.isNotBlank()) expiryHexOrRaw else "-"
    }

    private fun formatPanGroups(pan: String): String {
        val clean = pan.replace(" ", "")
        if (clean.length < 12) return clean
        val groups = clean.chunked(4)
        return groups.joinToString(" ")
    }

    private fun ByteArray.toHex(): String {
        val sb = StringBuilder(size * 2)
        for (b in this) sb.append(String.format("%02X", b))
        return sb.toString()
    }
}
