package com.example.automation

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.SharedMemory
import com.example.data.AiMatchCandidate
import com.example.data.AiMatchVerdict
import com.example.data.AiOcrItem
import com.example.data.AiPluginConfig
import com.example.data.AiPluginStatus
import com.example.data.AiScreenDiagnosis
import com.example.data.VisionAiProtocol
import com.example.vision.Frame
import com.example.vision.OcrBlock
import com.example.vision.PreparedTemplate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Lightweight IPC client inside Wjust macro (`:app`) connecting to the optional external
 * **Wjust Vision AI Plugin** (`Wjust-AI-Plugin.apk`, package `com.wjust.aiplugin`).
 *
 * Adds ~0 MB of ML dependencies to the main APK and degrades gracefully to `null` whenever
 * the plugin APK is not installed.
 */
object VisionAiPluginClient {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val bindMutex = Mutex()

    @Volatile
    private var boundBinder: IBinder? = null

    @Volatile
    private var activeConnection: ServiceConnection? = null

    @Volatile
    private var boundContext: Context? = null

    fun isInstalled(context: Context?): Boolean {
        val ctx = context ?: return false
        return runCatching {
            ctx.packageManager.getPackageInfo(VisionAiProtocol.PLUGIN_PACKAGE, 0)
        }.isSuccess
    }

    fun openPluginSettings(context: Context): Boolean {
        val intent = Intent(VisionAiProtocol.ACTION_OPEN_SETTINGS).apply {
            setPackage(VisionAiProtocol.PLUGIN_PACKAGE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrElse {
            val launch = context.packageManager.getLaunchIntentForPackage(VisionAiProtocol.PLUGIN_PACKAGE)
                ?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            if (launch != null) {
                runCatching { context.startActivity(launch); true }.getOrDefault(false)
            } else false
        }
    }

    fun openImportPack(context: Context): Boolean {
        val intent = Intent(VisionAiProtocol.ACTION_IMPORT_PACK).apply {
            setPackage(VisionAiProtocol.PLUGIN_PACKAGE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    suspend fun queryStatus(context: Context?): AiPluginStatus {
        val ctx = context ?: return AiPluginStatus(installed = false, connected = false)
        if (!isInstalled(ctx)) return AiPluginStatus(installed = false, connected = false)
        val binder = ensureBound(ctx) ?: return AiPluginStatus(installed = true, connected = false)
        return withContext(Dispatchers.IO) {
            runCatching {
                val data = Parcel.obtain()
                val reply = Parcel.obtain()
                try {
                    data.writeInterfaceToken(VisionAiProtocol.INTERFACE_DESCRIPTOR)
                    binder.transact(VisionAiProtocol.TX_GET_STATUS, data, reply, 0)
                    reply.readException()
                    val raw = reply.readString().orEmpty()
                    if (raw.isBlank()) AiPluginStatus(installed = true, connected = true)
                    else json.decodeFromString<AiPluginStatus>(raw)
                } finally {
                    data.recycle()
                    reply.recycle()
                }
            }.getOrElse {
                dropBinding()
                AiPluginStatus(installed = true, connected = false)
            }
        }
    }

    suspend fun refineImageMatch(
        context: Context?,
        frame: Frame,
        template: PreparedTemplate,
        candidates: List<AiMatchCandidate>,
        threshold: Double,
        config: AiPluginConfig,
        foregroundPackage: String
    ): AiMatchVerdict? {
        val ctx = context ?: return null
        if (!isInstalled(ctx) || candidates.isEmpty()) return null
        val tplFrame = template.colorFrame ?: return null
        val binder = ensureBound(ctx) ?: return null

        return withTimeoutOrNull(2500L) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val data = Parcel.obtain()
                    val reply = Parcel.obtain()
                    val closables = ArrayList<AutoCloseable>(2)
                    try {
                        data.writeInterfaceToken(VisionAiProtocol.INTERFACE_DESCRIPTOR)
                        data.writeInt(frame.width)
                        data.writeInt(frame.height)
                        writeIntArrayToTransport(data, frame.pixels, closables)
                        data.writeInt(tplFrame.width)
                        data.writeInt(tplFrame.height)
                        writeIntArrayToTransport(data, tplFrame.pixels, closables)
                        data.writeString(json.encodeToString(candidates))
                        data.writeDouble(threshold)
                        data.writeString(json.encodeToString(config))
                        data.writeString(foregroundPackage)

                        binder.transact(VisionAiProtocol.TX_REFINE_IMAGE_MATCH, data, reply, 0)
                        reply.readException()
                        val raw = reply.readString().orEmpty()
                        if (raw.isBlank()) null else json.decodeFromString<AiMatchVerdict>(raw)
                    } finally {
                        closables.forEach { runCatching { it.close() } }
                        data.recycle()
                        reply.recycle()
                    }
                }.onFailure {
                    dropBinding()
                }.getOrNull()
            }
        }
    }

    suspend fun diagnoseScreenError(
        context: Context?,
        frame: Frame,
        ocrBlocks: List<OcrBlock>,
        foregroundPackage: String,
        expectedPackage: String,
        actionLabel: String,
        unchangedFrames: Int,
        config: AiPluginConfig,
        allowCloud: Boolean
    ): AiScreenDiagnosis? {
        val ctx = context ?: return null
        if (!isInstalled(ctx)) return null
        val binder = ensureBound(ctx) ?: return null

        val timeoutMs = if (allowCloud && config.cloudFallbackEnabled) 14_000L else 3_000L
        return withTimeoutOrNull(timeoutMs) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val data = Parcel.obtain()
                    val reply = Parcel.obtain()
                    val closables = ArrayList<AutoCloseable>(1)
                    try {
                        val ocrItems = ocrBlocks.map { AiOcrItem(it.text, it.left, it.top, it.right, it.bottom) }
                        data.writeInterfaceToken(VisionAiProtocol.INTERFACE_DESCRIPTOR)
                        data.writeInt(frame.width)
                        data.writeInt(frame.height)
                        writeIntArrayToTransport(data, frame.pixels, closables)
                        data.writeString(json.encodeToString(ocrItems))
                        data.writeString(foregroundPackage)
                        data.writeString(expectedPackage)
                        data.writeString(actionLabel)
                        data.writeInt(unchangedFrames)
                        data.writeString(json.encodeToString(config))
                        data.writeInt(if (allowCloud) 1 else 0)

                        binder.transact(VisionAiProtocol.TX_DIAGNOSE_ERROR, data, reply, 0)
                        reply.readException()
                        val raw = reply.readString().orEmpty()
                        if (raw.isBlank()) null else json.decodeFromString<AiScreenDiagnosis>(raw)
                    } finally {
                        closables.forEach { runCatching { it.close() } }
                        data.recycle()
                        reply.recycle()
                    }
                }.onFailure {
                    dropBinding()
                }.getOrNull()
            }
        }
    }

    private suspend fun ensureBound(context: Context): IBinder? {
        val current = boundBinder
        if (current != null && current.isBinderAlive) return current

        return bindMutex.withLock {
            val again = boundBinder
            if (again != null && again.isBinderAlive) return@withLock again

            val appCtx = context.applicationContext
            val deferred = CompletableDeferred<IBinder?>()
            val conn = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                    boundBinder = service
                    if (!deferred.isCompleted) deferred.complete(service)
                }

                override fun onServiceDisconnected(name: ComponentName?) {
                    boundBinder = null
                }

                override fun onBindingDied(name: ComponentName?) {
                    boundBinder = null
                }
            }
            val intent = Intent(VisionAiProtocol.ACTION_BIND_SERVICE).apply {
                setPackage(VisionAiProtocol.PLUGIN_PACKAGE)
            }
            val ok = runCatching {
                appCtx.bindService(intent, conn, Context.BIND_AUTO_CREATE)
            }.getOrDefault(false)
            if (!ok) {
                return@withLock null
            }
            activeConnection = conn
            boundContext = appCtx
            val result = withTimeoutOrNull(2000L) { deferred.await() }
            if (result == null) {
                dropBinding()
            }
            result
        }
    }

    fun dropBinding() {
        val conn = activeConnection
        val ctx = boundContext
        activeConnection = null
        boundBinder = null
        boundContext = null
        if (conn != null && ctx != null) {
            runCatching { ctx.unbindService(conn) }
        }
    }

    private fun writeIntArrayToTransport(
        data: Parcel,
        pixels: IntArray,
        closables: MutableList<AutoCloseable>
    ) {
        val byteLen = pixels.size * 4
        if (byteLen <= 128 * 1024) {
            // Fast inline path for small templates (<= 128 KB)
            data.writeInt(1)
            val bytes = ByteArray(byteLen)
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().put(pixels)
            data.writeByteArray(bytes)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            val shm = SharedMemory.create("wjust_ai_frame", byteLen)
            closables += shm
            val mapped = shm.mapReadWrite().order(ByteOrder.LITTLE_ENDIAN)
            try {
                mapped.asIntBuffer().put(pixels)
            } finally {
                SharedMemory.unmap(mapped)
            }
            data.writeInt(2)
            shm.writeToParcel(data, 0)
        } else {
            val pipe = ParcelFileDescriptor.createPipe()
            val readEnd = pipe[0]
            val writeEnd = pipe[1]
            closables += readEnd
            Thread {
                runCatching {
                    ParcelFileDescriptor.AutoCloseOutputStream(writeEnd).use { out ->
                        val bytes = ByteArray(byteLen)
                        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().put(pixels)
                        out.write(bytes)
                    }
                }
            }.start()
            data.writeInt(3)
            readEnd.writeToParcel(data, 0)
        }
    }
}
