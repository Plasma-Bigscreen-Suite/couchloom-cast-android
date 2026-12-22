package io.github.plasmabigscreensuite.couchloomcast.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/**
 * contract/fixtures is a copy of couchloom-cast's protocol/fixtures (tools/refresh-contract.sh).
 * The copy must match its manifest (contract/SHA256SUMS) file for file, and the contract version it
 * claims (contract/STAMP) must be the one this app speaks.
 */
class ContractCopyTest {
    private val contract = File(System.getProperty("couchloom.contractDir") ?: "../contract")

    private fun stamp(): Map<String, String> = File(contract, "STAMP").readLines()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .associate { it.substringBefore("=") to it.substringAfter("=") }

    private fun sha256(file: File): String =
        MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }

    @Test fun copyMatchesItsManifest() {
        val manifest = File(contract, "SHA256SUMS").readLines().filter { it.isNotBlank() }.associate { line ->
            val (sum, path) = line.split(Regex("\\s+\\*?"), limit = 2)
            path to sum
        }
        val present = File(contract, "fixtures").walkTopDown().filter { it.isFile }
            .map { it.relativeTo(contract).invariantSeparatorsPath }.toSortedSet()
        assertEquals("files in contract/fixtures and in SHA256SUMS", manifest.keys.toSortedSet(), present)
        manifest.forEach { (path, sum) -> assertEquals(path, sum, sha256(File(contract, path))) }
    }

    @Test fun stampedContractIsTheOneTheAppSpeaks() {
        val s = stamp()
        assertEquals(PROTOCOL_VERSION.toString(), s["protocol"])
        assertTrue(s["contract"].orEmpty(), s["contract"].orEmpty().endsWith("version $PROTOCOL_VERSION"))
        assertTrue(s["source"].orEmpty().startsWith("Plasma-Bigscreen-Suite/couchloom-cast"))
    }

    @Test fun everyFixtureThatNamesAProtocolNamesTheStampedOne() {
        val claimed = stamp()["protocol"]!!.toInt()
        File(contract, "fixtures").walkTopDown().filter { it.isFile && it.extension == "json" }.forEach { f ->
            val obj = WireJson.parseToJsonElement(f.readText()) as? JsonObject ?: return@forEach
            obj["protocol"]?.jsonPrimitive?.intOrNull?.let { assertEquals(f.name, claimed, it) }
        }
    }
}
