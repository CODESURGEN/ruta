package dev.codesurgen.ruta

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/*
 * Saved scooters (DESIGN Addendum C › Storage). Everything per scooter is keyed by its Bluetooth
 * MAC. Nickname, BLE name and the active scooter are stored plainly in private SharedPreferences
 * ("scooters"); each PIN is sealed with an AES-256-GCM key that lives in the Android Keystore (no
 * androidx), with the MAC as associated data so a sealed PIN only opens for its own scooter. PINs
 * are never logged and never leave the device (allowBackup is off).
 *
 * Thread-safe; listeners are called on the main thread. Keystore work takes a few milliseconds:
 * call save()/pin() off the main thread where convenient (the bond step reads one PIN in place).
 */

/**
 * One scooter the rider added. [bleName] may be blank until Bluetooth access lets us read it.
 * [brand]: every scooter saved before multi-brand (no stored brand) is Hero Vida. [model]: the
 * model when the brand's driver reports one; null = unknown (every scooter saved before multi-brand).
 */
data class SavedScooter(
    val mac: String, val bleName: String, val nickname: String, val hasPin: Boolean,
    val brand: Brand = Brand.HERO_VIDA, val model: String? = null
) {
    /** Subtitle under the nickname: the BLE name ("HMC_000000"), or the address while it is unknown. */
    val subtitle: String get() = bleName.ifBlank { mac }

    /** This scooter as history (TelemetryStore) records it. */
    val ref: ScooterRef get() = ScooterRef(mac, brand, model)
}

object Scooters {
    private const val PREFS = "scooters"
    private const val ORDER = "order"
    private const val ACTIVE = "active"
    private const val MIGRATED = "migrated20"
    private const val MIGRATED_BRAND = "migratedBrand"
    private fun nameKey(mac: String) = "name.$mac"
    private fun nickKey(mac: String) = "nick.$mac"
    private fun pinKey(mac: String) = "pin.$mac"
    private fun brandKey(mac: String) = "brand.$mac"
    private fun modelKey(mac: String) = "model.$mac"

    /** 2.0's prefs (MainActivity/ScooterConnection): "mac" = last connected scooter, per-scooter unit scales. */
    private const val LEGACY_PREFS = "companion"
    private const val LEGACY_MAC = "mac"

    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    @Volatile private var cache: List<SavedScooter>? = null
    private val lock = Any()

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun legacy(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)

    /** Saved scooters in the order they were added. */
    fun all(context: Context): List<SavedScooter> {
        cache?.let { return it }
        synchronized(lock) {
            cache?.let { return it }
            val p = prefs(context)
            val list = order(p).map { mac ->
                SavedScooter(
                    mac = mac,
                    bleName = p.getString(nameKey(mac), null).orEmpty(),
                    nickname = PairingRules.nickname(p.getString(nickKey(mac), null)),
                    hasPin = p.contains(pinKey(mac)),
                    brand = Brand.of(p.getString(brandKey(mac), null)),
                    model = p.getString(modelKey(mac), null)?.takeIf { it.isNotBlank() }
                )
            }
            cache = list
            return list
        }
    }

    /** The scooter to connect to (the chosen one, else the first saved), null when none is saved. */
    fun active(context: Context): SavedScooter? {
        val list = all(context)
        val mac = prefs(context).getString(ACTIVE, null)
        return list.firstOrNull { it.mac == mac } ?: list.firstOrNull()
    }

    /**
     * The history scope of the saved scooter at [mac] (TelemetrySchema's legacy-row rule over every
     * saved scooter); every scooter's history when [mac] is not saved.
     */
    fun historyScope(context: Context, mac: String?): HistoryScope {
        val scooter = find(context, mac) ?: return HistoryScope.All
        return TelemetrySchema.scope(scooter.ref, all(context).map { it.ref })
    }

    /** The saved scooter at [mac] (any MAC spelling), null when not saved. */
    fun find(context: Context, mac: String?): SavedScooter? {
        val key = PairingRules.normalizeMac(mac) ?: return null
        return all(context).firstOrNull { it.mac == key }
    }

    /** Makes the saved scooter at [mac] the one Ruta connects to (no-op for unknown MACs). */
    fun setActive(context: Context, mac: String) {
        val key = PairingRules.normalizeMac(mac) ?: return
        synchronized(lock) {
            if (key !in order(prefs(context))) return
            if (prefs(context).getString(ACTIVE, null) == key) return
            prefs(context).edit().putString(ACTIVE, key).apply()
            // Keep 2.0's "last scooter" in step so older code paths (auto-connect, unit reset) agree.
            legacy(context).edit().putString(LEGACY_MAC, key).apply()
        }
        changed()
    }

    /**
     * Adds or updates [scooter] (nickname cleaned up, blank → "My scooter"). [pin] null keeps the
     * existing PIN; a new PIN must be 4–8 digits and is sealed with the Keystore key (an invalid PIN
     * or a Keystore failure is logged and leaves the old PIN in place). The first saved scooter
     * becomes the active one. Returns false when nothing was saved or [pin] could not be sealed.
     * A brand that pairs without a PIN never stores one. A stored brand other than Hero Vida is
     * kept when [scooter] carries the default (forget the scooter to change its brand), so a
     * careless save can never turn it into a PIN brand. A new scooter's brand is always written
     * out; a null [SavedScooter.model] keeps the stored one.
     */
    fun save(context: Context, scooter: SavedScooter, pin: String?): Boolean {
        val mac = PairingRules.normalizeMac(scooter.mac)
        if (mac == null) { log("Scooter not saved: not a Bluetooth address"); return false }
        val brand = if (scooter.brand != Brand.HERO_VIDA) scooter.brand else Brand.of(prefs(context).getString(brandKey(mac), null))
        val sealed: String? = when {
            pin == null -> null
            BrandRegistry.of(brand).pairing !is PairingMethod.Pin -> { log("PIN not saved: this scooter pairs without one"); null }
            !PairingRules.isValidPin(pin) -> { log("PIN not saved: it must be ${PairingRules.PIN_MIN}–${PairingRules.PIN_MAX} digits"); null }
            else -> try { PinCipher.seal(pin, mac) } catch (e: Exception) {
                log("PIN not saved: Android Keystore failed (${e.javaClass.simpleName})"); null
            }
        }
        synchronized(lock) {
            val p = prefs(context)
            val order = order(p)
            val edit = p.edit()
            if (mac !in order) edit.putString(ORDER, (order + mac).joinToString(","))
            val name = scooter.bleName.trim()
            if (name.isNotEmpty() || !p.contains(nameKey(mac))) edit.putString(nameKey(mac), name)
            edit.putString(nickKey(mac), PairingRules.nickname(scooter.nickname))
            if (scooter.brand != Brand.HERO_VIDA || !p.contains(brandKey(mac))) edit.putString(brandKey(mac), brand.id)
            scooter.model?.trim()?.takeIf { it.isNotEmpty() }?.let { edit.putString(modelKey(mac), it) }
            if (sealed != null) edit.putString(pinKey(mac), sealed)
            if (p.getString(ACTIVE, null) == null) edit.putString(ACTIVE, mac)
            edit.apply()
            cache = null
        }
        changed()
        return pin == null || sealed != null
    }

    /** Renames the saved scooter at [mac] (blank → "My scooter"). */
    fun rename(context: Context, mac: String, nickname: String) {
        val key = PairingRules.normalizeMac(mac) ?: return
        synchronized(lock) {
            if (key !in order(prefs(context))) return
            prefs(context).edit().putString(nickKey(key), PairingRules.nickname(nickname)).apply()
            cache = null
        }
        changed()
    }

    /** Fills in the Bluetooth name once it is known (e.g. after connecting); blank names are ignored. */
    fun updateBleName(context: Context, mac: String, bleName: String?) {
        val key = PairingRules.normalizeMac(mac) ?: return
        val name = bleName?.trim().orEmpty()
        if (name.isEmpty()) return
        synchronized(lock) {
            val p = prefs(context)
            if (key !in order(p) || p.getString(nameKey(key), null) == name) return
            p.edit().putString(nameKey(key), name).apply()
            cache = null
        }
        changed()
    }

    /**
     * Forgets the scooter at [mac]: its PIN, nickname and learned unit scales. The next saved scooter
     * becomes active. Android keeps the Bluetooth bond (removeBond is not public API): offer
     * "Open Bluetooth settings" to unpair it there.
     */
    fun forget(context: Context, mac: String) {
        val key = PairingRules.normalizeMac(mac) ?: return
        synchronized(lock) {
            val p = prefs(context)
            val order = order(p)
            if (key !in order) return
            val rest = order - key
            val edit = p.edit().remove(nameKey(key)).remove(nickKey(key)).remove(pinKey(key)).remove(brandKey(key)).remove(modelKey(key))
            if (rest.isEmpty()) edit.remove(ORDER) else edit.putString(ORDER, rest.joinToString(","))
            val current = p.getString(ACTIVE, null)
            val nextActive = if (current == key || current !in rest) rest.firstOrNull() else current
            if (nextActive == null) edit.remove(ACTIVE) else edit.putString(ACTIVE, nextActive)
            edit.apply()
            val old = legacy(context)
            val legacyEdit = old.edit().remove("scale_pct_$key").remove("scale_temp_$key")
            if (old.getString(LEGACY_MAC, null).equals(key, ignoreCase = true)) {
                if (nextActive == null) legacyEdit.remove(LEGACY_MAC) else legacyEdit.putString(LEGACY_MAC, nextActive)
            }
            legacyEdit.apply()
            cache = null
        }
        log("Scooter forgotten")
        changed()
    }

    /** The decrypted PIN for [mac], null when none is saved or it cannot be opened. Never log it. */
    fun pin(context: Context, mac: String): String? {
        val key = PairingRules.normalizeMac(mac) ?: return null
        val sealed = prefs(context).getString(pinKey(key), null) ?: return null
        return try {
            PinCipher.open(sealed, key)?.takeIf { PairingRules.isValidPin(it) }
        } catch (e: Exception) {
            log("Saved PIN could not be opened (${e.javaClass.simpleName}); pairing will ask for it")
            null
        }
    }

    data class ImportResult(val count: Int, val activeMac: String, val activeName: String)

    /** Exports saved scooters (including decrypted PINs for device migration) as JSON. Never logs PINs. */
    fun exportJson(context: Context): String {
        val list = all(context)
        val activeMac = active(context)?.mac
        val array = JSONArray()
        for (scooter in list) {
            val obj = JSONObject()
            obj.put("mac", scooter.mac)
            obj.put("bleName", scooter.bleName)
            obj.put("nickname", scooter.nickname)
            obj.put("brand", scooter.brand.id)
            scooter.model?.let { obj.put("model", it) }
            if (BrandRegistry.of(scooter.brand).pairing is PairingMethod.Pin) {
                pin(context, scooter.mac)?.let { obj.put("pin", it) }
            }
            array.put(obj)
        }
        val root = JSONObject()
        root.put("format", "ruta-scooter-connection")
        root.put("version", 1)
        root.put("exportedAt", System.currentTimeMillis())
        if (activeMac != null) root.put("activeMac", activeMac)
        root.put("scooters", array)
        log("Exported ${list.size} scooter(s)")
        return root.toString(2)
    }

    /**
     * Imports one or more scooter connections from [jsonText], seals any PINs in the local Keystore,
     * and sets the imported active scooter as the single active connection.
     */
    fun importJson(context: Context, jsonText: String): ImportResult {
        val root = JSONObject(jsonText.trim())
        val rawList = ArrayList<JSONObject>()
        val array = root.optJSONArray("scooters")
        if (array != null) {
            for (i in 0 until array.length()) {
                array.optJSONObject(i)?.let { rawList.add(it) }
            }
        } else if (root.has("mac")) {
            rawList.add(root)
        }
        val imported = ArrayList<SavedScooter>()
        for (obj in rawList) {
            val mac = PairingRules.normalizeMac(obj.optString("mac")) ?: continue
            val bleName = obj.optString("bleName", "").trim()
            val nickname = PairingRules.nickname(obj.optString("nickname", ""))
            val brand = Brand.of(obj.optString("brand", "").ifBlank { null })
            val model = obj.optString("model", "").trim().takeIf { it.isNotEmpty() }
            val rawPin = obj.optString("pin", "").trim().takeIf { it.isNotEmpty() && PairingRules.isValidPin(it) }
            val usesPin = BrandRegistry.of(brand).pairing is PairingMethod.Pin
            val saved = SavedScooter(mac, bleName, nickname, hasPin = usesPin && rawPin != null, brand = brand, model = model)
            if (save(context, saved, if (usesPin) rawPin else null)) {
                imported.add(find(context, mac) ?: saved)
            }
        }
        require(imported.isNotEmpty()) { "No valid scooter connection found in file" }
        val requestedActive = PairingRules.normalizeMac(root.optString("activeMac"))
        val chosen = imported.firstOrNull { it.mac == requestedActive } ?: imported.first()
        setActive(context, chosen.mac)
        log("Imported ${imported.size} scooter(s)")
        return ImportResult(imported.size, chosen.mac, chosen.nickname)
    }

    /**
     * Imports the scooter last used with app version 2.0 (prefs "companion"/"mac") as a saved scooter
     * without a PIN, so existing riders keep auto-connecting and never see onboarding. Idempotent:
     * runs the import once, and on later calls only fills in a missing BLE name from the paired
     * devices when Bluetooth access allows.
     */
    fun migrateFrom20(context: Context) {
        val p = prefs(context)
        if (!p.getBoolean(MIGRATED, false)) {
            val mac = PairingRules.normalizeMac(legacy(context).getString(LEGACY_MAC, null))
            if (mac != null && find(context, mac) == null) {
                save(context, SavedScooter(mac, bondedName(context, mac).orEmpty(), PairingRules.DEFAULT_NICKNAME, hasPin = false), null)
                log("Saved the scooter used with version 2.0")
            }
            p.edit().putBoolean(MIGRATED, true).apply()
        }
        migrateBrands(p)
        for (scooter in all(context)) if (scooter.bleName.isBlank()) updateBleName(context, scooter.mac, bondedName(context, scooter.mac))
    }

    /**
     * Once: writes Hero Vida explicitly for every scooter saved before multi-brand (no brand key).
     * Reading a missing key already gives Hero Vida, so nothing visible changes; the explicit key
     * keeps it so even if that default ever moves. Never changes a stored brand.
     */
    private fun migrateBrands(p: SharedPreferences) {
        if (p.getBoolean(MIGRATED_BRAND, false)) return
        synchronized(lock) {
            val edit = p.edit()
            for (mac in order(p)) if (!p.contains(brandKey(mac))) edit.putString(brandKey(mac), Brand.HERO_VIDA.id)
            edit.putBoolean(MIGRATED_BRAND, true).apply()
            cache = null
        }
    }

    fun addListener(l: () -> Unit) { if (l !in listeners) listeners += l }
    fun removeListener(l: () -> Unit) { listeners -= l }

    private fun changed() { Ui.run { for (l in listeners) runCatching { l() } } }

    private fun order(p: SharedPreferences): List<String> =
        p.getString(ORDER, null).orEmpty().split(',').mapNotNull { PairingRules.normalizeMac(it) }.distinct()

    /** Name of the paired device at [mac], when Bluetooth access is granted (else null). */
    @Suppress("MissingPermission")
    private fun bondedName(context: Context, mac: String): String? {
        if (Build.VERSION.SDK_INT >= 31 &&
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) return null
        return try {
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return null
            adapter.bondedDevices.orEmpty().firstOrNull { it.address.equals(mac, ignoreCase = true) }?.name?.takeIf { it.isNotBlank() }
        } catch (_: Exception) { null }
    }

    private fun log(line: String) = DiagLog.append(line)
}

/**
 * AES-256-GCM with a non-exportable Android Keystore key. Sealed form: "1:<iv>:<ciphertext+tag>"
 * (Base64), the scooter MAC bound in as associated data.
 */
private object PinCipher {
    private const val STORE = "AndroidKeyStore"
    private const val ALIAS = "ridedeck.scooter_pin.v1"
    private const val TRANSFORM = "AES/GCM/NoPadding"
    private const val TAG_BITS = 128
    private const val VERSION = "1"

    @Synchronized
    private fun key(create: Boolean): SecretKey? {
        val store = KeyStore.getInstance(STORE).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        if (!create) return null
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    fun seal(pin: String, mac: String): String {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, key(create = true))
        cipher.updateAAD(mac.toByteArray(Charsets.US_ASCII))
        val plain = pin.toByteArray(Charsets.US_ASCII)
        try {
            val sealed = cipher.doFinal(plain)
            return VERSION + ":" + Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(sealed, Base64.NO_WRAP)
        } finally {
            plain.fill(0)
        }
    }

    /** null when the format is unknown or the key is gone (e.g. Keystore reset); throws when tampered. */
    fun open(sealed: String, mac: String): String? {
        val parts = sealed.split(':')
        if (parts.size != 3 || parts[0] != VERSION) return null
        val key = key(create = false) ?: return null
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, Base64.decode(parts[1], Base64.NO_WRAP)))
        cipher.updateAAD(mac.toByteArray(Charsets.US_ASCII))
        val plain = cipher.doFinal(Base64.decode(parts[2], Base64.NO_WRAP))
        try {
            return String(plain, Charsets.US_ASCII)
        } finally {
            plain.fill(0)
        }
    }
}
