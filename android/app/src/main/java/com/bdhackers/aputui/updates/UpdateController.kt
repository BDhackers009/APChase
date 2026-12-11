package com.bdhackers.aputui.updates

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import com.bdhackers.aputui.BuildConfig

/** Fetches the raw `releases/latest.json` body. Blocking implementations must be called on IO. */
fun interface ManifestFetcher {
    suspend fun fetchLatestJson(): String
}

/**
 * HTTP manifest fetch with the same discipline as the APK download:
 * redirects are never followed, only HTTP 200 is accepted, connect/read
 * timeouts are 10s/15s, and the body is capped at 64 KiB. Throws on any
 * failure; the URL is never logged.
 */
class HttpManifestFetcher(
    private val manifestUrl: String = RELEASES_BASE_URL + "latest.json",
) : ManifestFetcher {
    override suspend fun fetchLatestJson(): String {
        var connection: HttpURLConnection? = null
        try {
            val urlConnection = (URL(manifestUrl).openConnection() as HttpURLConnection).also {
                it.instanceFollowRedirects = false
                it.connectTimeout = CONNECT_TIMEOUT_MS
                it.readTimeout = READ_TIMEOUT_MS
                it.useCaches = false
            }
            connection = urlConnection
            if (urlConnection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("manifest_http_${urlConnection.responseCode}")
            }
            val body = mutableListOf<Byte>()
            urlConnection.inputStream.use { stream ->
                val buffer = ByteArray(8 * 1024)
                while (true) {
                    val read = stream.read(buffer)
                    if (read < 0) break
                    if (body.size + read > MAX_BODY_BYTES) {
                        throw IOException("manifest_too_large")
                    }
                    for (index in 0 until read) body += buffer[index]
                }
            }
            return String(body.toByteArray(), Charsets.UTF_8)
        } finally {
            connection?.disconnect()
        }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 10_000
        const val READ_TIMEOUT_MS = 15_000
        const val MAX_BODY_BYTES = 64 * 1024
    }
}

/** Which manual failure [UpdateUiState.Failed] should describe. */
enum class UpdateFailureKind { Check, Download }

/**
 * Update flow states. [UpToDate] is only ever produced by a manual check;
 * the auto path collapses every non-offer outcome to [Idle].
 */
sealed class UpdateUiState {
    data object Idle : UpdateUiState()
    data class Checking(val manual: Boolean) : UpdateUiState()
    data class Available(val manifest: UpdateManifest) : UpdateUiState()
    data class Downloading(
        val manifest: UpdateManifest,
        val downloadedBytes: Long,
        val totalBytes: Long,
    ) : UpdateUiState()
    data class ReadyToInstall(val manifest: UpdateManifest, val file: File) : UpdateUiState()
    data class Failed(val kind: UpdateFailureKind) : UpdateUiState()
    data object UpToDate : UpdateUiState()
}

/**
 * Drives the launch check, the manual check, the APK download and dismissal.
 *
 * Kill switch: when [updatesEnabled] is false every entry point is a no-op
 * (no fetch, no stamp) and the Profile section hides itself.
 *
 * Auto path ([checkOnLaunch]): throttled by [UpdateStore] to one attempt per
 * 12 hours and latched once per process after the first fetch attempt, so
 * rotation/recreation cannot re-trigger the network. A throttled skip does
 * not latch the in-process guard. Every auto outcome except a newer,
 * non-dismissed manifest collapses to [UpdateUiState.Idle] — auto failures,
 * invalid bodies, `enabled:false` manifests and up-to-date results are
 * silent. Each attempt stamps the throttle clock before fetching.
 *
 * Manual path ([checkManual]): bypasses the throttle, stamps the clock,
 * clears any dismissal first, and surfaces outcomes — [UpdateUiState.UpToDate]
 * when nothing newer exists, [UpdateUiState.Failed] with
 * [UpdateFailureKind.Check] on fetch/parse failure. A manifest with
 * `"enabled":false` is the one manual outcome that stays Idle (the publisher
 * disabled offers; that is not an error to show).
 *
 * [download] is only valid from [UpdateUiState.Available]. A failed download
 * surfaces [UpdateUiState.Failed] with [UpdateFailureKind.Download] when the
 * offer came from a manual check, and collapses to Idle when it came from
 * the auto check. All network work runs on [workDispatcher] (IO by default).
 *
 * Logging is outcome words plus a version code only (`APChaseUpdate`), never
 * URLs or bodies.
 */
class UpdateController(
    private val store: UpdateStore,
    private val manifestFetcher: ManifestFetcher,
    private val downloader: UpdateDownloader,
    private val updateDir: File,
    private val currentVersionCode: Int = BuildConfig.VERSION_CODE,
    val updatesEnabled: Boolean = BuildConfig.UPDATE_CHECKS_ENABLED,
    private val workDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val _state = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    private var checkJob: Job? = null
    private var downloadJob: Job? = null
    private var launchAttemptedInProcess = false
    private var availableFromManualCheck = false

    private val busy: Boolean
        get() = checkJob?.isActive == true || downloadJob?.isActive == true

    fun checkOnLaunch() {
        if (!updatesEnabled || launchAttemptedInProcess || busy) return
        if (!store.isAutoCheckDue()) return
        launchAttemptedInProcess = true
        startCheck(manual = false)
    }

    fun checkManual() {
        if (!updatesEnabled || busy) return
        store.clearDismissal()
        startCheck(manual = true)
    }

    fun download() {
        if (!updatesEnabled || busy) return
        val available = _state.value as? UpdateUiState.Available ?: return
        val manifest = available.manifest
        val surfacesFailure = availableFromManualCheck
        val destFile = File(updateDir, "apchase-update-${manifest.versionCode}.apk")
        downloadJob = viewModelScope.launch {
            _state.value = UpdateUiState.Downloading(
                manifest = manifest,
                downloadedBytes = 0L,
                totalBytes = manifest.sizeBytes,
            )
            val downloaded = try {
                withContext(workDispatcher) {
                    updateDir.mkdirs()
                    downloader.download(
                        url = manifest.apkUrl,
                        expectedSize = manifest.sizeBytes,
                        expectedSha256 = manifest.sha256,
                        destFile = destFile,
                    ) { bytes ->
                        _state.update { current ->
                            if (
                                current is UpdateUiState.Downloading &&
                                current.manifest.versionCode == manifest.versionCode
                            ) {
                                current.copy(downloadedBytes = bytes)
                            } else {
                                current
                            }
                        }
                    }
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                false
            }
            if (downloaded) {
                availableFromManualCheck = false
                _state.value = UpdateUiState.ReadyToInstall(manifest, destFile)
                logOutcome("downloaded", manifest.versionCode)
            } else if (surfacesFailure) {
                _state.value = UpdateUiState.Failed(UpdateFailureKind.Download)
                logOutcome("download_failed", manifest.versionCode)
            } else {
                _state.value = UpdateUiState.Idle
                logOutcome("download_failed", manifest.versionCode)
            }
        }
    }

    fun dismiss() {
        val available = _state.value as? UpdateUiState.Available ?: return
        store.dismiss(available.manifest.versionCode)
        availableFromManualCheck = false
        _state.value = UpdateUiState.Idle
        logOutcome("dismissed", available.manifest.versionCode)
    }

    /**
     * Called after the system installer intent has actually fired. Returns a
     * handed-off [UpdateUiState.ReadyToInstall] to Idle so returning from the
     * installer does not present a stale downloaded state; a no-op otherwise.
     */
    fun resetAfterInstallAttempt() {
        val ready = _state.value as? UpdateUiState.ReadyToInstall ?: return
        availableFromManualCheck = false
        _state.value = UpdateUiState.Idle
        logOutcome("install_attempted", ready.manifest.versionCode)
    }

    private fun startCheck(manual: Boolean) {
        checkJob = viewModelScope.launch {
            _state.value = UpdateUiState.Checking(manual = manual)
            store.stampLastCheck()
            val parsed = try {
                val json = withContext(workDispatcher) { manifestFetcher.fetchLatestJson() }
                parseCandidate(json)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                null
            }
            applyCheckOutcome(parsed, manual)
        }
    }

    private fun applyCheckOutcome(parsed: UpdateManifestParse?, manual: Boolean) {
        val manifest = parsed?.manifest
        when {
            parsed == null -> checkFailed(manual, outcome = "fetch_failed")
            parsed.rejection == UpdateManifestRejection.Disabled -> {
                availableFromManualCheck = false
                _state.value = UpdateUiState.Idle
                logOutcome("disabled")
            }
            manifest == null -> checkFailed(manual, outcome = "invalid_manifest")
            !isNewer(manifest.versionCode, currentVersionCode) -> {
                availableFromManualCheck = false
                _state.value = if (manual) UpdateUiState.UpToDate else UpdateUiState.Idle
                logOutcome("up_to_date", manifest.versionCode)
            }
            !manual && store.dismissedVersionCode() == manifest.versionCode -> {
                availableFromManualCheck = false
                _state.value = UpdateUiState.Idle
                logOutcome("dismissed", manifest.versionCode)
            }
            else -> {
                availableFromManualCheck = manual
                _state.value = UpdateUiState.Available(manifest)
                logOutcome("available", manifest.versionCode)
            }
        }
    }

    private fun checkFailed(manual: Boolean, outcome: String) {
        availableFromManualCheck = false
        _state.value = if (manual) {
            UpdateUiState.Failed(UpdateFailureKind.Check)
        } else {
            UpdateUiState.Idle
        }
        logOutcome(outcome)
    }

    private fun logOutcome(outcome: String, versionCode: Long? = null) {
        val message = if (versionCode != null) {
            "outcome=$outcome version_code=$versionCode"
        } else {
            "outcome=$outcome"
        }
        try {
            Log.i(TAG, message)
        } catch (_: Exception) {
            // android.util.Log is a stub on plain JVM unit tests; logging is best-effort.
        }
    }

    companion object {
        private const val TAG = "APChaseUpdate"

        fun factory(
            store: UpdateStore,
            manifestFetcher: ManifestFetcher,
            downloader: UpdateDownloader,
            updateDir: File,
            currentVersionCode: Int = BuildConfig.VERSION_CODE,
            updatesEnabled: Boolean = BuildConfig.UPDATE_CHECKS_ENABLED,
            workDispatcher: CoroutineDispatcher = Dispatchers.IO,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                UpdateController(
                    store = store,
                    manifestFetcher = manifestFetcher,
                    downloader = downloader,
                    updateDir = updateDir,
                    currentVersionCode = currentVersionCode,
                    updatesEnabled = updatesEnabled,
                    workDispatcher = workDispatcher,
                )
            }
        }
    }
}