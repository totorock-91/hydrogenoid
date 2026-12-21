package org.hydrogenoid.core.app

import org.hydrogenoid.core.bestEffort
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.hydrogenoid.core.log.Log

/**
 * Contenu en ligne : kits publiés sur hydrogen-music.org, patterns et chansons partagés par les
 * utilisateurs d'Hydrogen. Listes (cache puis réseau), téléchargements vérifiés, installation.
 * Partie de [AppController], qui lui confie son état et ses actions de fichier ([Host]).
 */
class OnlineContent internal constructor(
    private val state: MutableStateFlow<AppState>,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val kits: KitRepository,
    private val kitService: OnlineKitService?,
    private val libraryService: OnlineLibraryService?,
    private val host: Host,
) {
    /** Ce que le contrôleur fournit : messages à l'écran, ouverture et import de fichiers, kits. */
    internal interface Host {
        fun message(text: String)
        fun importPattern(source: ImportSource)
        fun openSong(source: ImportSource)
        fun loadKit(kit: KitInfo)
    }

    /** Interrompt le téléchargement d'un kit en cours. */
    fun cancelDownload() {
        kitService?.cancel()
    }


    val kitsAvailable: Boolean get() = kitService != null

    /** Affiche la liste en cache puis, si [refresh], la télécharge à nouveau. */
    fun loadKits(refresh: Boolean = true) {
        val service = kitService ?: return
        scope.launch {
            if (state.value.onlineKits == null) {
                val cached = withContext(io) { runCatching { service.cachedIndex() }.getOrNull() }
                if (cached != null) state.update { it.copy(onlineKits = cached) }
            }
            if (!refresh || state.value.onlineKitsLoading) return@launch
            state.update { it.copy(onlineKitsLoading = true, onlineKitsError = null) }
            val result = withContext(io) { runCatching { service.fetchIndex() } }
            result.onSuccess { index -> state.update { it.copy(onlineKits = index, onlineKitsLoading = false) } }
                .onFailure { e ->
                    state.update { it.copy(onlineKitsLoading = false, onlineKitsError = e.message ?: e.toString()) }
                }
        }
    }

    val libraryAvailable: Boolean get() = libraryService != null

    /** Liste des patterns et chansons partagés : celle en cache tout de suite, puis la liste à jour. */
    fun loadLibrary(refresh: Boolean = true) {
        val service = libraryService ?: return
        scope.launch {
            if (state.value.onlineLibrary == null) {
                val cached = withContext(io) { runCatching { service.cachedLibrary() }.getOrNull() }
                if (cached != null) state.update { it.copy(onlineLibrary = cached) }
            }
            if (!refresh || state.value.onlineLibraryLoading) return@launch
            state.update { it.copy(onlineLibraryLoading = true, onlineLibraryError = null) }
            val result = withContext(io) { runCatching { service.fetchLibrary() } }
            result.onSuccess { lib -> state.update { it.copy(onlineLibrary = lib, onlineLibraryLoading = false) } }
                .onFailure { e ->
                    state.update { it.copy(onlineLibraryLoading = false, onlineLibraryError = e.message ?: e.toString()) }
                }
        }
    }

    /** Ajoute un pattern partagé à la chanson (notes associées par numéro d'instrument, comme dans Hydrogen). */
    fun importPattern(item: OnlineLibraryItem) = downloadItem(item) { bytes ->
        host.importPattern(BytesSource(item.fileName, bytes))
    }

    /** Ouvre une chanson partagée (copie gardée dans les chansons de l'appli). */
    fun openSong(item: OnlineLibraryItem) = downloadItem(item) { bytes ->
        host.openSong(BytesSource(item.fileName, bytes))
    }

    private fun downloadItem(item: OnlineLibraryItem, then: (ByteArray) -> Unit) {
        val service = libraryService ?: return
        if (state.value.onlineLibraryDownloading != null) return
        state.update { it.copy(onlineLibraryDownloading = item.url) }
        scope.launch {
            val result = withContext(io) { runCatching { service.downloadItem(item) } }
            state.update { it.copy(onlineLibraryDownloading = null) }
            result.onSuccess(then).onFailure { e ->
                Log.w("patterns-en-ligne", "Échec du téléchargement de « ${item.name} » (${item.url})", e)
                host.message("Téléchargement de « ${item.name} » impossible : ${e.message}")
            }
        }
    }

    private class BytesSource(override val displayName: String, private val bytes: ByteArray) : ImportSource {
        override fun readBytes(): ByteArray = bytes
    }

    /** Télécharge, vérifie et installe un kit publié sur hydrogen-music.org ; [loadAfter] le charge ensuite. */
    fun installKit(kit: OnlineKit, loadAfter: Boolean = false) {
        val service = kitService ?: return
        if (state.value.busy != null) return
        scope.launch {
            state.update { it.copy(busy = "Téléchargement de « ${kit.name} »…", progress = 0f, busyKind = BusyKind.DOWNLOAD) }
            val downloaded = withContext(io) {
                runCatching {
                    service.download(kit) { done, total ->
                        if (total > 0) state.update { it.copy(progress = (done.toFloat() / total).coerceIn(0f, 1f) * 0.92f) }
                    }
                }
            }
            val source = downloaded.getOrElse { e ->
                state.update { it.copy(busy = null, progress = null, busyKind = null) }
                Log.w("kits-en-ligne", "Échec du téléchargement de « ${kit.name} » (${kit.url})", e)
                host.message("Téléchargement de « ${kit.name} » impossible : ${e.message}")
                return@launch
            }
            state.update { it.copy(busy = "Installation de « ${kit.name} »…", progress = 0.96f, busyKind = BusyKind.LOADING) }
            val installed = withContext(io) {
                val r = runCatching { kits.install(source) }
                bestEffort { service.cleanup(source) }
                r
            }
            state.update { it.copy(busy = null, progress = null, busyKind = null) }
            installed.onSuccess { info ->
                val list = withContext(io) { kits.list() }
                state.update { it.copy(kits = list) }
                Log.i("kits-en-ligne", "Kit « ${info.name} » installé : ${info.instrumentCount} instruments, ${info.directory}")
                host.message("Kit « ${info.name} » installé (${info.instrumentCount} instruments).")
                if (loadAfter) host.loadKit(info)
            }.onFailure { e ->
                Log.w("kits-en-ligne", "Installation de « ${kit.name} » impossible", e)
                host.message("Installation de « ${kit.name} » impossible : ${e.message}")
            }
        }
    }

    /** Kit installé correspondant à un kit en ligne (même nom ou même dossier), ou null. */
    fun installedKitFor(kit: OnlineKit): KitInfo? = state.value.kits.firstOrNull { k ->
        k.name.equals(kit.name, ignoreCase = true) ||
            (kit.folderName.isNotBlank() && k.directory.replace('\\', '/').substringAfterLast('/').equals(kit.folderName, ignoreCase = true))
    }
}
