package cz.prazicka.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import cz.prazicka.BuildConfig
import cz.prazicka.protocol.Proto
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class AppSettings(
    val host: String = "",
    val port: Int = Proto.PORT,
    val useSimulator: Boolean = BuildConfig.IS_TEST,
    val soundPrompts: Boolean = true,
    val soundLink: Boolean = true,
    val recordManual: Boolean = true,
    val checkUpdatesOnStart: Boolean = true,
    val lastUpdateCheck: Long = 0L,
    val hiddenCurves: Set<String> = setOf("air"),
    val lastFoundAt: Long = 0L,
    val lastManualSp: Double = 200.0,
    /** Výdrž předehřevu u ručního pražení (min), 0 = bez předehřevu. */
    val lastManualPreheatMin: Int = 5,
    /** "dark", "light", "system". */
    val theme: String = "dark",
    /** Velikost rozhraní v procentech (90–120). */
    val uiScale: Int = 100,
    /** Chlazení po vysypání při ručním pražení (%), míchač a chladicí ventilátor. */
    val manualCooler: Int = 60,
    val manualCoolfan: Int = 100,
    /** Pás na spodním okraji obrazovky (dp) – aby ovládání nebylo až u hrany displeje. */
    val bottomBand: Int = 16,
    /** Tlačítko 2. crack – jde vypnout, když se 2. crack nepoužívá. */
    /**
     * Tlačítka událostí skrytá na obrazovce Pražení (Nastavení → Tlačítka událostí). Jde skrýt obrat,
     * Maillard, konec Maillarda, 1. crack, konec 1. cracku a 2. crack; vsypání, vysypání, poznámka a smazání zůstávají.
     */
    val hiddenEvents: Set<String> = emptySet(),
    /**
     * Plyn po vsypání (verze 0.2): „pid“ = jako automat těsně před vsypáním (poslední výstup PID),
     * „fixed“ = pevná hodnota [gasAfterChargePct]. Logika je v [cz.prazicka.AppViewModel.gasAfterCharge].
     */
    val gasAfterCharge: String = "pid",
    /** Rychlost bubnu a odtahu (%), na kterou aplikace měniče rozjede před zapálením (Zapálit i Spustit pražení). */
    val igniteDrumPct: Int = 80,
    val igniteExhaustPct: Int = 80,
    val gasAfterChargePct: Int = 50,
)

/** Nastavení aplikace. Token se ukládá zvlášť, šifrovaný klíčem v Android Keystore. */
class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("nastaveni", Context.MODE_PRIVATE)
    private val tokenStore = TokenStore(context)

    private val _settings = MutableStateFlow(read())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private fun read() = AppSettings(
        host = prefs.getString("host", "") ?: "",
        port = prefs.getInt("port", Proto.PORT),
        useSimulator = prefs.getBoolean("use_simulator", BuildConfig.IS_TEST) && BuildConfig.IS_TEST,
        soundPrompts = prefs.getBoolean("sound_prompts", true),
        soundLink = prefs.getBoolean("sound_link", true),
        recordManual = prefs.getBoolean("record_manual", true),
        checkUpdatesOnStart = prefs.getBoolean("check_updates", true),
        lastUpdateCheck = prefs.getLong("last_update_check", 0L),
        hiddenCurves = prefs.getStringSet("hidden_curves", setOf("air")) ?: setOf("air"),
        lastFoundAt = prefs.getLong("last_found_at", 0L),
        lastManualSp = prefs.getFloat("last_manual_sp", 200f).toDouble(),
        lastManualPreheatMin = prefs.getInt("last_manual_preheat_min", 5),
        theme = prefs.getString("theme", "dark") ?: "dark",
        uiScale = prefs.getInt("ui_scale", 100).coerceIn(90, 120),
        manualCooler = prefs.getInt("manual_cooler", 60),
        manualCoolfan = prefs.getInt("manual_coolfan", 100),
        bottomBand = prefs.getInt("bottom_band", 16),
        // dřívější volba „Používat 2. crack“ se převezme, dokud si obsluha nevybere tlačítka sama
        hiddenEvents = prefs.getStringSet("hidden_events", null)
            ?: if (prefs.getBoolean("use_second_crack", true)) emptySet() else setOf("sc_start"),
        gasAfterCharge = prefs.getString("gas_after_charge", "pid") ?: "pid",
        igniteDrumPct = prefs.getInt("ignite_drum_pct", 80),
        igniteExhaustPct = prefs.getInt("ignite_exhaust_pct", 80),
        gasAfterChargePct = prefs.getInt("gas_after_charge_pct", 50),
    )

    fun update(f: (AppSettings) -> AppSettings) {
        val s = f(_settings.value)
        prefs.edit()
            .putString("host", s.host)
            .putInt("port", s.port)
            .putBoolean("use_simulator", s.useSimulator)
            .putBoolean("sound_prompts", s.soundPrompts)
            .putBoolean("sound_link", s.soundLink)
            .putBoolean("record_manual", s.recordManual)
            .putBoolean("check_updates", s.checkUpdatesOnStart)
            .putLong("last_update_check", s.lastUpdateCheck)
            .putStringSet("hidden_curves", s.hiddenCurves)
            .putLong("last_found_at", s.lastFoundAt)
            .putFloat("last_manual_sp", s.lastManualSp.toFloat())
            .putInt("last_manual_preheat_min", s.lastManualPreheatMin)
            .putString("theme", s.theme)
            .putInt("ui_scale", s.uiScale)
            .putInt("manual_cooler", s.manualCooler)
            .putInt("manual_coolfan", s.manualCoolfan)
            .putInt("bottom_band", s.bottomBand)
            .putStringSet("hidden_events", s.hiddenEvents)
            .putString("gas_after_charge", s.gasAfterCharge)
            .putInt("ignite_drum_pct", s.igniteDrumPct)
            .putInt("ignite_exhaust_pct", s.igniteExhaustPct)
            .putInt("gas_after_charge_pct", s.gasAfterChargePct)
            .apply()
        _settings.value = s
    }

    fun token(): String = tokenStore.load()
    fun saveToken(token: String) = tokenStore.save(token)
    fun hasToken(): Boolean = tokenStore.load().isNotEmpty()

    companion object {
        /** API: token 8–32 tisknutelných znaků ASCII bez mezer. */
        fun tokenValid(t: String) = t.length in 8..32 && t.all { it.code in 0x21..0x7E }
    }
}

private class TokenStore(context: Context) {
    private val prefs = context.getSharedPreferences("token", Context.MODE_PRIVATE)
    private val alias = "prazicka_token_key"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return gen.generateKey()
    }

    fun save(token: String) {
        if (token.isEmpty()) {
            prefs.edit().clear().apply()
            return
        }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val enc = c.doFinal(token.toByteArray(Charsets.UTF_8))
        prefs.edit()
            .putString("iv", Base64.encodeToString(c.iv, Base64.NO_WRAP))
            .putString("data", Base64.encodeToString(enc, Base64.NO_WRAP))
            .apply()
    }

    fun load(): String = try {
        val iv = prefs.getString("iv", null)
        val data = prefs.getString("data", null)
        if (iv == null || data == null) {
            ""
        } else {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
            String(c.doFinal(Base64.decode(data, Base64.NO_WRAP)), Charsets.UTF_8)
        }
    } catch (e: Exception) {
        ""
    }
}
