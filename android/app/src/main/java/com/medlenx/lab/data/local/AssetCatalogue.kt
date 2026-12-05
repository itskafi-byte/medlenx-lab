package com.medlenx.lab.data.local

import android.content.Context
import com.medlenx.lab.data.model.MedexProduct
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Where the bundled catalogue import currently stands. */
enum class CatalogueState { NotStarted, Importing, Ready, Missing, Failed }

/**
 * Imports the bundled datasets into Room on first launch.
 *
 * The standalone app ships the same JSON the FastAPI backend serves, copied into
 * assets/data and committed with the module. `medex_full.json` is a
 * top-level array of 25,105 records (~16 MB), so it is decoded once, written to
 * Room in batches, and then released rather than held in memory.
 */
class AssetCatalogue(
    private val context: Context,
    private val json: Json,
    private val medexDao: MedexDao,
    private val runInTransaction: suspend (suspend () -> Unit) -> Unit = { block -> block() },
) {

    companion object {
        /** Bundled `medex_full.json` contains 25,105 distinct SKU records. */
        internal const val EXPECTED_CATALOGUE_COUNT = 25_105
    }

    private val _state = MutableStateFlow(CatalogueState.NotStarted)
    val state: StateFlow<CatalogueState> = _state

    private val _recordCount = MutableStateFlow(0)
    val recordCount: StateFlow<Int> = _recordCount

    /**
     * Serialises the import.
     *
     * The import decodes ~16 MB of JSON into 25k Room rows and takes seconds, far
     * longer than it takes the officer to scan a prescription and start typing a
     * brand. Without the mutex, every concurrent caller would read a row count of 0
     * — because the first import had not committed yet — and each would re-import the
     * whole catalogue on top of the others.
     */
    private val importMutex = Mutex()

    /**
     * Idempotent, and safe to call from anywhere about to read the catalogue.
     *
     * Readers must *await* this rather than race it. The import is kicked off on the
     * graph's IO scope at process start, so a caller that reads Room without waiting
     * sees an empty table and silently resolves no brands, no companies and no pack
     * images.
     */
    suspend fun ensureImported(force: Boolean = false) {
        if (!force && _state.value == CatalogueState.Ready) return
        importMutex.withLock {
            // Re-checked under the lock: a caller that queued behind the import is now
            // looking at a finished catalogue.
            if (!force && _state.value == CatalogueState.Ready) return
            withContext(Dispatchers.IO) {
                runCatching {
                    val existing = medexDao.count()
                    if (existing >= EXPECTED_CATALOGUE_COUNT && !force) {
                        _recordCount.value = existing
                        _state.value = CatalogueState.Ready
                        return@runCatching
                    }

                    _state.value = CatalogueState.Importing
                    val products = readProducts()
                    if (products.isEmpty()) {
                        _state.value = CatalogueState.Missing
                        return@runCatching
                    }

                    // Single Room transaction across chunked upserts prevents a process
                    // kill mid-import from leaving a truncated catalogue in SQLite.
                    runInTransaction {
                        products.chunked(2_000).forEach { chunk ->
                            medexDao.insertAll(chunk.map { it.toEntity() })
                        }
                    }
                    _recordCount.value = medexDao.count()
                    _state.value = CatalogueState.Ready
                }.onFailure {
                    _state.value = CatalogueState.Failed
                }
            }
        }
    }

    /**
     * Reads the bundled catalogue straight from assets, bypassing Room.
     *
     * Used when `medex_products` is still empty after an import attempt: a failed or
     * partial import must not cost the officer their brand suggestions and pack image,
     * because the JSON is on the device either way.
     */
    suspend fun readMedexAsset(): List<MedexProduct> = withContext(Dispatchers.IO) {
        readProducts()
    }

    /** Reads assets/data/medex_full.json, which is a top-level JSON array. */
    private fun readProducts(): List<MedexProduct> {
        val stream = runCatching { context.assets.open("data/medex_full.json") }
            .getOrElse { return emptyList() }
        return stream.use { input ->
            json.decodeFromString(
                ListSerializer(MedexProduct.serializer()),
                input.bufferedReader().use { it.readText() },
            )
        }
    }

    /**
     * Reads a smaller bundled dataset, returning null when it is absent.
     *
     * Takes the serializer explicitly rather than being `inline reified`: a public
     * inline function cannot reach the private `context`/`json` members.
     */
    suspend fun <T> readAsset(fileName: String, serializer: KSerializer<T>): T? =
        withContext(Dispatchers.IO) {
            runCatching {
                context.assets.open("data/$fileName").bufferedReader().use {
                    json.decodeFromString(serializer, it.readText())
                }
            }.getOrNull()
        }
}

private fun MedexProduct.toEntity() = MedexEntity(
    id = id.ifBlank { "$brandName|$company|$strength" },
    brandName = brandName,
    generic = generic,
    strength = strength,
    form = form,
    type = type,
    company = company,
    ingredient = ingredient,
    category = category,
    imageUrl = imageUrl,
    packImage = packImage,
    url = url,
)
