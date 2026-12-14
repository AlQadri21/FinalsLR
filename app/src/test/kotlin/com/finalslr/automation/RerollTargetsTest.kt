package com.finals.lr.automation

import com.finals.lr.automation.bot.RerollJudge
import com.finals.lr.automation.bot.RerollTargetNames
import com.finals.lr.automation.bot.RerollTargetStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RerollTargetsTest {

    private fun fakeStore(): Pair<RerollTargetStore, () -> String?> {
        var stored: String? = null
        val store = RerollTargetStore(read = { stored }, write = { stored = it })
        return store to { stored }
    }

    @Test
    fun belumPernahDieditPakaiBawaanPack() {
        val (store, _) = fakeStore()
        assertEquals(
            listOf("izuku", "katsuki", "shoto"),
            store.load(listOf("izuku", "katsuki", "shoto")),
        )
        assertFalse(store.isCustomized())
    }

    @Test
    fun simpanLaluMuatBertahanDanTidakKembaliKeBawaan() {
        val (store, stored) = fakeStore()
        val saved = store.save(listOf("Cony", "  Brown   Bear "))
        assertEquals(listOf("Cony", "Brown Bear"), saved)
        assertTrue(store.isCustomized())
        // Muat ulang (mis. sesudah update APK) tetap daftar catatan pengguna.
        assertEquals(saved, store.load(listOf("izuku", "katsuki", "shoto")))
        assertEquals("Cony\nBrown Bear", stored())
    }

    @Test
    fun daftarKosongTersimpanSebagaiKosongBukanBawaan() {
        val (store, _) = fakeStore()
        assertEquals(emptyList<String>(), store.save(emptyList()))
        assertEquals(emptyList<String>(), store.load())
        assertTrue(store.isCustomized())
    }

    @Test
    fun resetKembaliKeBawaanPack() {
        val (store, _) = fakeStore()
        store.save(listOf("Cony"))
        store.clear()
        assertFalse(store.isCustomized())
        assertEquals(RerollTargetNames.DEFAULT, store.load())
    }

    @Test
    fun normalisasiBuangKosongDanDuplikatBedaHuruf() {
        assertEquals(
            listOf("Izuku", "Shoto Todoroki"),
            RerollTargetNames.normalize(
                listOf("  Izuku ", "izuku", "", "  ", "Shoto   Todoroki", "SHOTO-TODOROKI", "!"),
            ),
        )
        assertNull(RerollTargetNames.normalizeOne("  "))
        assertNull(RerollTargetNames.normalizeOne("x"))
        assertEquals("Cony", RerollTargetNames.normalizeOne(" Cony "))
    }

    @Test
    fun cocokOcrMengabaikanHurufBesarSpasiDanTandaBaca() {
        val targets = listOf("Izuku Midoriya", "Cony")
        assertEquals("Izuku Midoriya", RerollJudge.matchTarget("IZUKU-MIDORIYA", targets))
        assertEquals("Izuku Midoriya", RerollJudge.matchTarget("izuku  midoriya!", targets))
        assertEquals("Cony", RerollJudge.matchTarget("CONY", targets))
        assertNull(RerollJudge.matchTarget("Leonard", targets))
        assertNull(RerollJudge.matchTarget("Cony", emptyList()))
    }

    @Test
    fun namaFolderBackupAmanDariNamaTarget() {
        assertEquals("izuku-midoriya", RerollTargetNames.backupLabel("Izuku Midoriya"))
        assertEquals("ua-high-1-a-katsuki", RerollTargetNames.backupLabel("UA High 1-A Katsuki"))
        assertEquals("cony", RerollTargetNames.backupLabel("  Cony!! "))
        assertEquals("target", RerollTargetNames.backupLabel("!!!"))
        assertFalse(RerollTargetNames.backupLabel("../../etc").contains("/"))
        assertFalse(RerollTargetNames.backupLabel("../../etc").contains(".."))
    }
}
