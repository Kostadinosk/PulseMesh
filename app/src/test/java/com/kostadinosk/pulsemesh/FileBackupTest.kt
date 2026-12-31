// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.app.Application
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.crypto.GcmInputStream
import com.kostadinosk.pulsemesh.crypto.GcmOutputStream
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.data.db.MediaBlobStore
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.model.PacketType
import com.kostadinosk.pulsemesh.service.EncryptedBackupManager
import com.kostadinosk.pulsemesh.util.OMITTED_MEDIA
import com.kostadinosk.pulsemesh.viewmodel.BackupPlace
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import com.kostadinosk.pulsemesh.viewmodel.exportBackupFile
import com.kostadinosk.pulsemesh.viewmodel.importBackupFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.SecureRandom
import java.util.Random
import java.util.concurrent.CountDownLatch
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The backup file holds everything, and a restore adds it without losing or doubling anything. */
@RunWith(RobolectricTestRunner::class)
class FileBackupTest : PeerIdentityTestBase() {
    private val pass = "correct horse battery"
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val start = System.currentTimeMillis() - 3_600_000L
    private val photo = "[[PM_IMAGE]]:" + "iVBORw0KGgo/+".repeat(8_000) + "||At the \"lake\" 🏔"
    private val voice = "[[PM_VOICENOTE]]:" + "T2dnUw".repeat(5_000)
    private val document = ByteArray(300_000).also { Random(7).nextBytes(it) }

    /** Another phone, or this one after everything on it was deleted. */
    @Before
    fun emptyPhone() {
        newViewModel().persistentChatManager.wipeAllHistoryForDuress()
        MediaBlobStore(app).wipeAllBlobs()
        setUp()
    }

    private fun entry(id: String, text: String, at: Long, incoming: Boolean = true, from: String = "0xB111") = MeshPacket(
        id = id, sourceId = if (incoming) from else "0x1", destId = if (incoming) "0x1" else from,
        sourceCallsign = if (incoming) "Alpha" else "Me (Self)", type = PacketType.TEXT, content = text, hops = 0,
        rawHexBadge = "[$id | E2EE]", isIncoming = incoming, timestamp = at
    )

    private fun MeshViewModel.save(thread: String, vararg entries: MeshPacket) = entries.forEach { persistentChatManager.savePacket(thread, it) }
    private fun MeshViewModel.stored(thread: String) = persistentChatManager.getPacketsForThreadPaged(thread, 100_000, 0)
    private fun MeshViewModel.everything() = persistentChatManager.storedThreadIds().sorted()
        .associateWith { stored(it).sortedBy { p -> p.id } }.filterValues { it.isNotEmpty() }

    private val alpha = phone()
    private val chat get() = "dm_${alpha.short}"

    /** A phone in real use: a contact, a long chat with a photo, a recording and a file, a group and a public channel. */
    private fun used(): MeshViewModel = newViewModel().apply {
        updateCallsign("Ranger")
        saveIceMedicalCard("O+", "Nuts", "Asthma", "Eleni 6900000000")
        receive(announce(alpha), dm(this, alpha, "a real message"))
        for (i in 1..450) save(chat, entry("m$i", "text $i", start + i, i % 2 == 0, alpha.id))
        val (path, _) = MediaBlobStore(app).storeEncryptedBlob(document)
        val group = createMeshGroup("Rescue team", listOf(alpha.id))
        save(
            chat,
            entry("photo", photo, start + 1_000, from = alpha.id),
            entry("voice", voice, start + 1_001, incoming = false, from = alpha.id),
            entry("file", "[[PM_FILE]]:map.gpx (300000B)", start + 1_002, from = alpha.id).copy(
                attachmentPath = path, attachmentName = "map.gpx", attachmentMime = "application/gpx+xml", attachmentSizeBytes = 300_000
            ),
            entry("reply", "Yes 👍", start + 1_003, incoming = false, from = alpha.id).copy(
                replyToId = "photo", replyToSender = "Alpha", replyToPreview = "Photo", deliveryStatus = "READ", isDelivered = true,
                reactions = mapOf("❤" to listOf("Alpha")), isPinned = true, editedAtMs = start + 1_004
            )
        )
        save("group_${group.groupId}", entry("g1", "in the group", start + 5), entry("file2", "[[PM_FILE]]:map.gpx (300000B)", start + 6).copy(attachmentPath = path))
        save("channel_primary", entry("c1", "in public", start + 7))
        refreshConversationsList()
        idle()
    }

    private fun comparable(all: Map<String, List<MeshPacket>>) = all.mapValues { (_, list) -> list.map { it.copy(waypointData = null) } }

    @Test
    fun `a new phone gets everything back`() {
        val old = used()
        val before = comparable(old.everything())
        val groups = old.prefs.loadMeshGroups()
        val file = MemoryFile()
        val (isSaved, message) = old.export(file, pass)
        assertTrue(message, isSaved)
        val count = before.values.sumOf { it.size }
        assertEquals("Backup saved and checked. Chats: 3. Messages: $count. Contacts: 1. Groups: 1. Photos, recordings and files: 4.", message)
        assertEquals(message, old.uiState.value.backupStatusMessage)
        val text = String(file.bytes, Charsets.ISO_8859_1)
        assertTrue(text.startsWith("PMBK2:"))
        val (id, key) = old.prefs.nodeId to old.prefs.ecPrivateKey

        emptyPhone()
        val fresh = newViewModel()
        assertNotEquals(id, fresh.prefs.nodeId)
        val (isRestored, restored) = fresh.import(file, pass)
        assertTrue(restored, isRestored)
        assertEquals("Restored Ranger. Chats: 3. Messages added: $count. Contacts: 1. Groups: 1. Photos, recordings and files added: 4.", restored)
        // As after the next start: what is on disk counts.
        val next = newViewModel()
        assertEquals(before, comparable(next.everything()))
        assertEquals(id, next.prefs.nodeId)
        assertEquals(key, next.prefs.ecPrivateKey)
        assertEquals(alpha.pk, next.prefs.getPeerPublicKey(alpha.id))
        assertEquals(groups.map { it.groupKeyBase64 }, next.prefs.loadMeshGroups().map { it.groupKeyBase64 })
        assertEquals(groups.map { it.state }, next.prefs.loadMeshGroups().map { it.state })
        assertEquals(listOf("O+", "Nuts", "Asthma", "Eleni 6900000000"), next.prefs.run { listOf(iceBloodType, iceAllergies, iceNotes, iceEmergencyContact) })
        val path = next.stored(chat).single { it.id == "file" }.attachmentPath
        assertArrayEquals(document, MediaBlobStore(app).readDecryptedBlob(path))
        assertTrue(leftovers().isEmpty())
    }

    private fun leftovers() = (app.cacheDir.walk() + File(app.filesDir, "media_blobs").walk())
        .filter { it.isFile && (it.extension == "tmp" || it.extension == "pmbackup") }.toList()

    @Test
    fun `a restore adds to a phone in use and never doubles or deletes`() {
        val vm = used()
        val file = MemoryFile()
        assertTrue(vm.export(file, pass).first)
        val saved = comparable(vm.everything())
        // Later: one message is deleted, one is new, one is edited.
        vm.persistentChatManager.deleteOne(chat, "m7")
        vm.persistentChatManager.deleteOne(chat, "photo")
        vm.save(chat, entry("later", "after the backup", start + 9_000, from = alpha.id))
        assertTrue(vm.persistentChatManager.editPacketContent(chat, "m9", "changed since", start + 9_001))
        val (ok, message) = vm.import(file, pass)
        assertTrue(message, ok)
        assertTrue(message, "Messages added: 2." in message && "files added: 1." in message)
        val merged = comparable(newViewModel().everything())
        val expected = saved.getValue(chat).filter { it.id != "m9" }
        assertEquals(expected, merged.getValue(chat).filter { it.id != "m9" && it.id != "later" })
        assertEquals("changed since", merged.getValue(chat).single { it.id == "m9" }.content)
        assertEquals("after the backup", merged.getValue(chat).single { it.id == "later" }.content)
        assertEquals(saved - chat, merged - chat)
        assertTrue(vm.import(file, pass).second, "Messages added: 0." in vm.uiState.value.backupStatusMessage)
        assertEquals(merged, comparable(newViewModel().everything()))
    }

    @Test
    fun `the file brings the photos that a login left out`() {
        val old = used()
        val file = MemoryFile()
        assertTrue(old.export(file, pass).first)
        val fromRelay = JSONObject(old.buildEncryptedAccountSnapshotJson(20_000_000)).also { root ->
            val list = root.getJSONObject("threads").getJSONArray(chat)
            for (i in 0 until list.length()) list.getJSONObject(i).run { if (getString("id") in setOf("photo", "voice")) put("content", OMITTED_MEDIA) }
        }.toString()
        emptyPhone()
        val vm = newViewModel()
        vm.restoreAccountSnapshotFromJson(fromRelay)
        assertEquals(OMITTED_MEDIA, vm.stored(chat).single { it.id == "photo" }.content)
        val (ok, message) = vm.import(file, pass)
        assertTrue(message, ok)
        assertTrue(message, "Messages added: 0." in message && "files added: 4." in message)
        val next = newViewModel().stored(chat).associateBy { it.id }
        assertEquals(photo, next.getValue("photo").content)
        assertEquals(voice, next.getValue("voice").content)
        assertEquals("map.gpx", next.getValue("file").attachmentName)
        assertArrayEquals(document, MediaBlobStore(app).readDecryptedBlob(next.getValue("file").attachmentPath))
    }

    @Test
    fun `a chat without a key and with a photo is not doubled`() {
        val vm = newViewModel()
        vm.save("dm_0xB222", entry("p1", photo, start, from = "0xB222"), entry("p2", "hello", start + 1, from = "0xB222"))
        val file = MemoryFile()
        assertTrue(vm.export(file, pass).first)
        val before = comparable(vm.everything())
        assertTrue(vm.import(file, pass).first)
        assertEquals(before, comparable(newViewModel().everything()))
    }

    @Test
    fun `a key that changed since the backup and a verified contact stay as they are`() {
        val web = browser("0x00C0FFEE1234A7C4")
        val vm = newViewModel()
        vm.receive(announce(web), dm(vm, web, "old browser"))
        val file = MemoryFile()
        assertTrue(vm.export(file, pass).first)
        val next = browser(web.id)
        vm.prefs.trustAndUpdatePeerPublicKey(web.id, next.pk)
        vm.prefs.markPeerExplicitlyVerified(web.id)
        assertTrue(vm.import(file, pass).first)
        assertEquals(next.pk, vm.prefs.getPeerPublicKey(web.id))
        assertTrue(vm.prefs.isPeerExplicitlyVerified(web.id))
    }

    @Test
    fun `a file of another account asks before it takes over a phone in use`() {
        val file = MemoryFile()
        val old = used()
        old.prefs.locationShareMode = com.kostadinosk.pulsemesh.model.LocationShareMode.EXACT
        old.prefs.meshPassphrase = "team of the file"
        assertTrue(old.export(file, pass).first)
        val fileKey = old.prefs.ecPublicKey

        emptyPhone()
        val vm = newViewModel()
        vm.updateCallsign("Bravo")
        vm.save("channel_primary", entry("here", "of this phone", start))
        vm.prefs.meshPassphrase = "team of this phone"
        val sharing = vm.prefs.locationShareMode
        assertNotEquals(com.kostadinosk.pulsemesh.model.LocationShareMode.EXACT, sharing)
        val before = state(vm)
        val (isDone, message) = vm.import(file, pass, mayReplace = false)
        assertFalse(isDone)
        assertEquals("Restore cancelled. Nothing was changed.", message)
        assertEquals(before, state(vm))
        assertNull(vm.uiState.value.backupQuestion)
        assertTrue(leftovers().isEmpty())

        assertTrue(vm.import(file, pass).first)
        assertEquals(fileKey, vm.prefs.ecPublicKey)
        assertEquals("team of this phone", vm.prefs.meshPassphrase)
        assertEquals(sharing, vm.prefs.locationShareMode)
        assertTrue(vm.persistentChatManager.hasRow("channel_primary", "here"))
    }

    private fun state(vm: MeshViewModel) = saved().all.toString() to comparable(vm.everything())

    @Test
    fun `a wrong passphrase or a damaged file changes nothing`() {
        val file = MemoryFile()
        assertTrue(used().export(file, pass).first)
        emptyPhone()
        val vm = newViewModel()
        vm.save("dm_0xB333", entry("mine", "stays", start))
        val before = state(vm)
        val good = file.bytes
        fun refused(bytes: ByteArray, passphrase: String, why: String) {
            val (ok, message) = vm.import(MemoryFile(bytes), passphrase)
            assertFalse(ok)
            assertEquals("$why Nothing was changed.", message)
            assertEquals(before, state(vm))
            assertTrue(leftovers().isEmpty())
        }
        val damaged = "Wrong passphrase, or the file is damaged."
        refused(good, "another passphrase", damaged)
        for (at in listOf(10, 60, good.size / 2, good.size - 10)) {
            refused(good.copyOf().also { it[at] = if (it[at] == 'A'.code.toByte()) 'B'.code.toByte() else 'A'.code.toByte() }, pass, damaged)
        }
        for (size in listOf(6, 20, 60, good.size / 2, good.size - 4)) refused(good.copyOf(size), pass, damaged)
        refused("holiday.jpg".toByteArray(), pass, "This is not a PulseMesh backup file.")
        refused(ByteArray(0), pass, "This is not a PulseMesh backup file.")
        refused(good, "", "Enter the passphrase again, at least 8 characters.")
        vm.setAppLanguage("el")
        val greek = vm.import(MemoryFile(good), "another passphrase").second
        assertEquals("Λάθος φράση πρόσβασης ή κατεστραμμένο αρχείο. Δεν άλλαξε τίποτα.", greek)
    }

    /** As EncryptedBackupManager of 2.4.9 (cfd09d6) writes a file. */
    private fun fileOf249(vm: MeshViewModel): ByteArray {
        val json = JSONObject().put("v", 2).put("exportedAt", 1L).put("callsign", "Oldtimer").put("nodeId", vm.prefs.nodeId)
            .put("username", "").put("pub", vm.prefs.ecPublicKey).put("priv", vm.prefs.ecPrivateKey).put("ice", "O+ • Nuts")
            .put("channel", "pulsemesh_live_primary").put("contacts", JSONArray()).put("groups", JSONArray()).put("messages", JSONArray())
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val out = salt + iv + platformGcm(Cipher.ENCRYPT_MODE, salt, iv).doFinal(json.toString().toByteArray())
        return ("PMBK2:" + Base64.encodeToString(out, Base64.NO_WRAP)).toByteArray()
    }

    private fun platformGcm(mode: Int, salt: ByteArray, iv: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, SecretKeySpec(TacticalE2eeManager.derivePbkdf2HmacSha256Bytes(pass, salt, 600_000, 32), "AES"), GCMParameterSpec(128, iv))
        updateAAD("PM_BACKUP_V2".toByteArray())
    }

    /** As 2.4.9 and the web app open a file. */
    private fun openedBy249(file: ByteArray): JSONObject {
        val raw = Base64.decode(String(file).trim().removePrefix("PMBK2:"), Base64.DEFAULT)
        val plain = platformGcm(Cipher.DECRYPT_MODE, raw.copyOfRange(0, 16), raw.copyOfRange(16, 28)).doFinal(raw.copyOfRange(28, raw.size))
        return JSONObject(plain.toString(Charsets.UTF_8))
    }

    @Test
    fun `files go from 2_4_9 to this version and back`() {
        val old = newViewModel()
        val (id, key) = old.prefs.nodeId to old.prefs.ecPrivateKey
        val file = MemoryFile(fileOf249(old))
        emptyPhone()
        val vm = newViewModel()
        vm.save("dm_0xB333", entry("mine", "stays", start))
        val (ok, message) = vm.import(file, pass)
        assertTrue(message, ok)
        assertEquals("Restored Oldtimer. This file is from an older version or the web app. It holds no chats, contacts or groups.", message)
        assertEquals(id to key, vm.prefs.nodeId to vm.prefs.ecPrivateKey)
        assertEquals("O+ • Nuts", vm.prefs.iceNotes)
        assertEquals(listOf("stays"), vm.contents("dm_0xB333"))

        assertTrue(vm.export(file, pass).first)
        val seen = openedBy249(file.bytes)
        assertEquals(listOf("Oldtimer", id, key), listOf("callsign", "nodeId", "priv").map { seen.getString(it) })
        assertEquals("O+ • Nuts", seen.getString("ice"))
    }

    @Test
    fun `encryption in pieces gives what the platform gives`() {
        val random = Random(3)
        fun bytes(n: Int) = ByteArray(n).also { random.nextBytes(it) }
        for (size in listOf(0, 1, 15, 16, 17, 31, 4_096, 32_768, 32_784, 70_001, 300_000)) for (aadSize in listOf(0, 12, 16, 33)) {
            val key = SecretKeySpec(bytes(32), "AES")
            val iv = bytes(12)
            val aad = bytes(aadSize)
            val plain = bytes(size)
            val expected = Cipher.getInstance("AES/GCM/NoPadding").run {
                init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
                updateAAD(aad)
                doFinal(plain)
            }
            val out = ByteArrayOutputStream()
            GcmOutputStream(out, key, iv, aad).run {
                var at = 0
                while (at < size) {
                    val n = minOf(size - at, 1 + random.nextInt(40_000))
                    write(plain, at, n)
                    at += n
                }
                finish()
            }
            assertArrayEquals("$size, $aadSize", expected, out.toByteArray())
            val slow = object : InputStream() {
                val from = expected.inputStream()
                override fun read() = from.read()
                override fun read(b: ByteArray, off: Int, len: Int) = from.read(b, off, minOf(len, 1 + random.nextInt(20_000)))
            }
            assertArrayEquals(plain, GcmInputStream(slow, key, iv, aad).readBytes())
            val changed = expected.copyOf().also { val i = random.nextInt(it.size); it[i] = (it[i].toInt() xor 4).toByte() }
            assertTrue(runCatching { GcmInputStream(changed.inputStream(), key, iv, aad).readBytes() }.isFailure)
            if (aadSize > 0) assertTrue(runCatching { GcmInputStream(expected.inputStream(), key, iv, ByteArray(aadSize)).readBytes() }.isFailure)
        }
    }

    @Test
    fun `a file that was not written well is not called saved`() {
        val vm = used()
        val cut = MemoryFile()
        val short = BackupPlace(cut.place.write, { cut.bytes.copyOf(cut.bytes.size - 100).inputStream() }, cut.place.delete)
        assertEquals(false to "Backup not saved. The file could not be written and checked.", vm.export(short, pass))
        assertTrue(cut.isDeleted)
        val full = MemoryFile()
        val noRoom = BackupPlace({ throw IOException("write failed: ENOSPC (No space left on device)") }, full.place.read, full.place.delete)
        assertEquals(false to "Backup not saved. There is not enough free space.", vm.export(noRoom, pass))
        assertTrue(full.isDeleted)
        // The screen was made again while the file picker was open, and the passphrase is gone.
        val empty = MemoryFile()
        assertEquals(false to "Backup not saved. Enter the passphrase again, at least 8 characters.", vm.export(empty, ""))
        assertTrue(empty.isDeleted)
        vm.setAppLanguage("el")
        assertTrue(vm.export(full, pass).second.startsWith("Το αντίγραφο αποθηκεύτηκε και ελέγχθηκε. Συνομιλίες: 3. Μηνύματα: "))
    }

    @Test
    fun `what cannot be read is counted`() {
        val vm = used()
        MediaBlobStore(app).wipeAllBlobs()
        val (ok, message) = vm.export(MemoryFile(), pass)
        assertTrue(message, ok)
        assertTrue(message, message.endsWith("files: 2. Left out, because this phone cannot read them: messages 0, files 2."))
    }

    private val secrets = listOf("text 12", "a real message", "Rescue team", "Alpha", "Ranger", "Eleni", "in public", "secret-channel", alpha.pk, alpha.id.drop(2))

    private fun textIn(file: MemoryFile) = openedBy249(file.bytes).toString().replace("\\/", "/")

    @Test
    fun `after the duress PIN a backup shows nothing of what was there`() {
        val vm = used()
        vm.setMeshChannel("secret-channel")
        val before = MemoryFile()
        assertTrue(vm.export(before, pass).first)
        val known = textIn(before)
        assertTrue(secrets.filterNot { it in known }.toString(), secrets.all { it in known })
        val oldKeys = listOf(vm.prefs.ecPublicKey, vm.prefs.ecPrivateKey, vm.prefs.nodeId.drop(2))
        vm.setDuressPin("9911")
        assertTrue(vm.verifyOrTriggerDuressWipe("9911"))
        val after = MemoryFile()
        val (ok, message) = vm.export(after, pass)
        assertTrue(message, ok)
        assertEquals("Backup saved and checked. Chats: 0. Messages: 0. Contacts: 0. Groups: 0. Photos, recordings and files: 0.", message)
        val shown = textIn(after)
        assertEquals(emptyList<String>(), (secrets + oldKeys).filter { it in shown })
    }

    @Test
    fun `the duress PIN stops a backup that is being written`() {
        val vm = used()
        vm.setDuressPin("9911")
        val reached = CountDownLatch(1)
        val goOn = CountDownLatch(1)
        var isDeleted = false
        val place = BackupPlace(
            write = {
                object : ByteArrayOutputStream() {
                    override fun write(b: ByteArray, off: Int, len: Int) {
                        reached.countDown()
                        goOn.await()
                        super.write(b, off, len)
                    }
                }
            },
            read = { error("a stopped backup is not read") },
            delete = { isDeleted = true }
        )
        var told: String? = null
        vm.exportBackupFile(place, pass) { _, message -> told = message }
        reached.await()
        assertTrue(vm.verifyOrTriggerDuressWipe("9911"))
        goOn.countDown()
        waitFor("the file to go") { isDeleted }
        idle()
        assertNull(told)
        assertEquals("", vm.uiState.value.backupStatusMessage)
    }

    @Test
    fun `the duress PIN stops a restore and nothing comes back`() {
        val file = MemoryFile()
        assertTrue(used().export(file, pass).first)
        emptyPhone()
        val vm = newViewModel()
        vm.setDuressPin("9911")
        var told: String? = null
        vm.importBackupFile(file.place, pass) { _, message -> told = message }
        waitFor("the first messages") { vm.persistentChatManager.countAll() > 0 }
        assertTrue(vm.verifyOrTriggerDuressWipe("9911"))
        val wiped = saved().all.filterKeys { "callsign" == it || "node_id" == it }
        waitFor("the copy to go") { leftovers().isEmpty() }
        Thread.sleep(300)
        idle()
        assertNull(told)
        assertEquals(0, vm.persistentChatManager.countAll())
        assertEquals(wiped, saved().all.filterKeys { "callsign" == it || "node_id" == it })
        assertTrue(File(app.filesDir, "media_blobs").listFiles().orEmpty().isEmpty())
        assertTrue(vm.prefs.getAllPeerPublicKeys().isEmpty() && vm.prefs.loadMeshGroups().isEmpty())
    }

    /** 20,000 messages and 50 MB of photos and files, in one chat. */
    @Test
    fun `a history of years goes through`() {
        val vm = newViewModel()
        val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        fun picture(i: Int) = Random(i.toLong()).let { r -> "[[PM_IMAGE]]:" + CharArray(500_000) { chars[r.nextInt(64)] }.concatToString() }
        val chats = vm.persistentChatManager
        for (from in 1..20_000 step 1_000) {
            chats.importThreadsMap(mapOf("dm_0xB111" to (from until from + 1_000).map { entry("m$it", "Message number $it with some words", start + it, it % 2 == 0) })) { _, _ -> true }
        }
        for (i in 1..60) vm.save("dm_0xB111", entry("p$i", picture(i), start + 30_000 + i))
        val blobs = MediaBlobStore(app)
        for (i in 1..2) {
            val (path, _) = blobs.storeEncryptedBlob(ByteArray(10_000_000).also { Random(i.toLong()).nextBytes(it) })
            vm.save("dm_0xB111", entry("f$i", "[[PM_FILE]]:big$i.zip (10000000B)", start + 40_000 + i).copy(attachmentPath = path, attachmentSizeBytes = 10_000_000))
        }
        val onDisk = File(app.filesDir, "years.pmbackup")
        val place = BackupPlace({ onDisk.outputStream() }, { onDisk.inputStream() }, { onDisk.delete() })
        val (ok, message) = vm.export(place, pass, seconds = 600)
        assertTrue(message, ok)
        assertTrue(message, "Messages: 20062." in message && "files: 62." in message)
        emptyPhone()
        val fresh = newViewModel()
        val (isRestored, restored) = fresh.import(place, pass, seconds = 600)
        assertTrue(restored, isRestored)
        assertTrue(restored, "Messages added: 20062." in restored && "files added: 62." in restored)
        assertEquals(20_062, fresh.persistentChatManager.countAll())
        for (i in listOf(1, 60)) assertEquals(picture(i), fresh.persistentChatManager.getPacket("dm_0xB111", "p$i")?.content)
        onDisk.delete()
    }

    @Test
    fun `the file is not readable without the passphrase`() {
        val file = MemoryFile()
        assertTrue(used().export(file, pass).first)
        val raw = String(Base64.decode(String(file.bytes).removePrefix("PMBK2:"), Base64.DEFAULT), Charsets.ISO_8859_1)
        assertEquals(emptyList<String>(), secrets.filter { it in raw })
        assertTrue(runCatching { EncryptedBackupManager.open(file.bytes.inputStream(), "another passphrase").readBytes() }.isFailure)
    }
}
