package com.edn.nfcapp

import android.app.PendingIntent
import android.content.Intent
import android.content.IntentFilter
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.IsoDep
import android.nfc.tech.Ndef
import android.nfc.tech.*
import android.os.Build
import android.os.Bundle
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.edn.nfcapp.emv.EmvReader
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*

class ScanActivity : AppCompatActivity() {

    private var nfcAdapter: NfcAdapter? = null

    private lateinit var hintTv: TextView
    private lateinit var statusChipTv: TextView

    private val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())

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
        setContentView(R.layout.activity_scan)

        findViewById<android.view.View>(R.id.backBtn).setOnClickListener { finish() }
        findViewById<android.view.View>(R.id.cancel).setOnClickListener { finish() }

        hintTv = findViewById(R.id.scanHint)
        statusChipTv = findViewById(R.id.nfcChip)

        nfcAdapter = NfcAdapter.getDefaultAdapter(this)

        if (nfcAdapter == null) {
            hintTv.text = "NFC non supporte sur cet appareil."
            statusChipTv.text = "NFC indisponible"
            return
        }

        if (nfcAdapter?.isEnabled != true) {
            hintTv.text = "Active le NFC puis reviens ici."
            statusChipTv.text = "NFC desactive"
            return
        }

        statusChipTv.text = "Capteur NFC actif"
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

                    returnResult(scan)
                    return
                }

            } catch (_: Exception) {
            } finally {
                try { isoDep.close() } catch (_: Exception) {}
            }
        }

        val category = when {
            isoDep != null -> "Transport/Acces (IsoDep non-EMV)"
            techs.contains(Ndef::class.java.name) -> "Badge NFC (NDEF)"
            techs.contains(MifareClassic::class.java.name) -> "Transport/Accès (MIFARE Classic)"
            techs.contains(MifareUltralight::class.java.name) -> "Transport/Accès (MIFARE Ultralight)"
            techs.contains(NfcF::class.java.name) -> "Transport (NFC-F / FeliCa probable)"
            techs.contains(NfcA::class.java.name) || techs.contains(NfcB::class.java.name) -> "Tag NFC (NFC-A/B)"
            else -> "Tag NFC (Inconnu)"
        }

        val scan = JSONObject().apply {
            put("type", "TAG")
            put("uid", uidHex)
            put("time", dateFmt.format(Date()))
            put("category", category)
            put("techs", JSONArray(techs))
        }

        val ndef = Ndef.get(tag)
        if (ndef != null) {
            try {
                ndef.connect()
                val msg = ndef.cachedNdefMessage
                val payload = msg?.toByteArray()?.toHex() ?: "N/A"
                scan.put("ndefHex", payload)
            } catch (_: Exception) {
            } finally {
                try { ndef.close() } catch (_: Exception) {}
            }
        }

        returnResult(scan)
    }

    private fun returnResult(scan: JSONObject) {
        val data = Intent().apply {
            putExtra("scan_json", scan.toString())
        }
        setResult(RESULT_OK, data)
        finish()
    }

    private fun ByteArray.toHex(): String {
        val sb = StringBuilder(size * 2)
        for (b in this) sb.append(String.format("%02X", b))
        return sb.toString()
    }
}
