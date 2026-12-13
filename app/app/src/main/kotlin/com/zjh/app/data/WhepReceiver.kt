package com.zjh.app.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import org.webrtc.VideoTrack
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One receive-only session. [connect] returns after applying the SDP answer, not on first frame.
 * [onFrame] runs synchronously on a WebRTC delivery thread. Retain/release the frame if using it
 * after the callback returns. A callback already in flight can outlive [close].
 */
internal class WhepReceiver(
    context: Context,
    private val eglContext: EglBase.Context,
    private val onFrame: (VideoFrame) -> Unit,
) : AutoCloseable {
    private val appContext = context.applicationContext
    private val lifetime = SupervisorJob()
    private val started = AtomicBoolean()

    suspend fun connect(address: String) {
        val endpoint = URI(address.trim()).requireHttp()
        currentCoroutineContext().ensureActive()
        lifetime.ensureActive()
        check(started.compareAndSet(false, true)) { "WHEP receiver is single-use" }

        val ready = CompletableDeferred<Unit>(lifetime)
        CoroutineScope(Dispatchers.IO + lifetime).launch { receive(endpoint, ready) }
        try {
            ready.await()
            currentCoroutineContext().ensureActive()
            lifetime.ensureActive()
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    /** Requests asynchronous teardown. Safe to call repeatedly, including from callbacks. */
    override fun close() = lifetime.cancel()

    /** After [close], waits for teardown. Keep the caller-owned EGL context alive until then. */
    suspend fun awaitClosed() = lifetime.join()

    private suspend fun receive(endpoint: URI, ready: CompletableDeferred<Unit>) {
        var factory: PeerConnectionFactory? = null
        var peer: PeerConnection? = null
        var track: VideoTrack? = null
        var session: URI? = null
        val sink = VideoSink { frame ->
            if (lifetime.isActive) guarded("Frame callback") { onFrame(frame) }
        }
        val gathered = CompletableDeferred<Unit>()
        val observer = object : PeerConnection.Observer {
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {
                if (state == PeerConnection.IceGatheringState.COMPLETE) gathered.complete(Unit)
            }

            override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) = Unit
            override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
            override fun onIceCandidate(candidate: IceCandidate) = Unit
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit
            override fun onAddStream(stream: MediaStream) = Unit
            override fun onRemoveStream(stream: MediaStream) = Unit
            override fun onDataChannel(channel: DataChannel) = channel.dispose()
            override fun onRenegotiationNeeded() = Unit
        }

        try {
            initialize(appContext)
            factory = PeerConnectionFactory.builder()
                .setVideoDecoderFactory(DefaultVideoDecoderFactory(eglContext))
                .createPeerConnectionFactory()
            val config = PeerConnection.RTCConfiguration(emptyList()).apply {
                sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            }
            peer = checkNotNull(factory.createPeerConnection(config, observer)) {
                "Could not create WHEP peer connection"
            }
            val transceiver = peer.addTransceiver(
                MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO,
                RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY),
            )
            track = transceiver.receiver.track() as VideoTrack
            track.addSink(sink)

            val offer = checkNotNull(sdp("creating offer") { peer.createOffer(it, MediaConstraints()) })
            sdp("setting local offer") { peer.setLocalDescription(it, offer) }
            gathered.awaitStep("gathering ICE")
            val localSdp = checkNotNull(peer.localDescription).description

            currentCoroutineContext().ensureActive()
            val request = endpoint.openHttp("POST")
            val answer = try {
                val body = localSdp.toByteArray(Charsets.UTF_8)
                request.doOutput = true
                request.setRequestProperty("Content-Type", "application/sdp")
                request.setRequestProperty("Accept", "application/sdp")
                request.setFixedLengthStreamingMode(body.size)
                request.outputStream.use { it.write(body) }
                val code = request.responseCode
                if (code != HttpURLConnection.HTTP_CREATED) throw IOException("WHEP POST returned HTTP $code")
                val location = request.getHeaderField("Location")?.trim()?.takeIf { it.isNotEmpty() }
                    ?: throw IOException("WHEP response has no session Location")
                // Save the session even if close raced the POST or the answer cannot be read.
                val resource = (if (location.startsWith('?')) {
                    URI(endpoint.toString().substringBefore('?') + location)
                } else {
                    endpoint.resolve(location)
                }).requireHttp()
                if (!resource.scheme.equals(endpoint.scheme, true) || !resource.host.equals(endpoint.host, true) ||
                    resource.effectivePort() != endpoint.effectivePort()
                ) throw IOException("WHEP session Location must be same-origin")
                session = resource
                currentCoroutineContext().ensureActive()
                if (!"application/sdp".equals(request.contentType?.substringBefore(';')?.trim(), true)) {
                    throw IOException("WHEP response is not application/sdp")
                }
                request.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    val buffer = CharArray(64 * 1024)
                    var size = 0
                    while (size < buffer.size) {
                        currentCoroutineContext().ensureActive()
                        val count = reader.read(buffer, size, buffer.size - size)
                        if (count < 0) break
                        size += count
                    }
                    if (size == 0 || size == buffer.size) throw IOException("Invalid WHEP SDP answer size")
                    String(buffer, 0, size)
                }
            } finally {
                request.disconnect()
            }

            currentCoroutineContext().ensureActive()
            sdp("setting remote answer") {
                peer.setRemoteDescription(it, SessionDescription(SessionDescription.Type.ANSWER, answer))
            }
            ready.complete(Unit)
            awaitCancellation()
        } catch (e: Throwable) {
            ready.completeExceptionally(e)
        } finally {
            guarded("Removing video sink") { track?.removeSink(sink) }
            guarded("Disposing peer") { peer?.dispose() }
            guarded("Disposing factory") { factory?.dispose() }
            session?.let { uri ->
                guarded("Deleting WHEP session") {
                    val request = uri.openHttp("DELETE")
                    try {
                        val code = request.responseCode
                        if (code !in 200..299 && code != HttpURLConnection.HTTP_NOT_FOUND) {
                            throw IOException("WHEP DELETE returned HTTP $code")
                        }
                    } finally {
                        request.disconnect()
                    }
                }
            }
        }
    }

    private fun URI.effectivePort() = if (port != -1) port else if (scheme.equals("https", true)) 443 else 80

    private suspend fun sdp(step: String, call: (SdpObserver) -> Unit): SessionDescription? {
        currentCoroutineContext().ensureActive()
        val result = CompletableDeferred<SessionDescription?>()
        call(object : SdpObserver {
            override fun onCreateSuccess(description: SessionDescription) { result.complete(description) }
            override fun onSetSuccess() { result.complete(null) }
            override fun onCreateFailure(message: String) = onSetFailure(message)
            override fun onSetFailure(message: String) {
                result.completeExceptionally(IOException("WebRTC error $step: $message"))
            }
        })
        return result.awaitStep(step)
    }

    private suspend fun <T> CompletableDeferred<T>.awaitStep(step: String): T {
        withTimeoutOrNull(10_000) { join() } ?: throw IOException("Timed out $step")
        return await()
    }

    private fun URI.requireHttp(): URI {
        require((scheme.equals("http", true) || scheme.equals("https", true)) &&
            host != null && rawUserInfo == null && rawFragment == null
        ) { "Expected an HTTP(S) WHEP URL without credentials or a fragment" }
        return this
    }

    private fun URI.openHttp(method: String) = (toURL().openConnection() as HttpURLConnection).apply {
        requestMethod = method
        instanceFollowRedirects = false
        connectTimeout = 5_000
        readTimeout = 10_000
    }

    private inline fun guarded(operation: String, block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            Log.w("WhepReceiver", "$operation failed", e)
        }
    }

    private companion object {
        private var initialized = false

        @Synchronized
        fun initialize(context: Context) {
            if (!initialized) {
                PeerConnectionFactory.initialize(
                    PeerConnectionFactory.InitializationOptions.builder(context).createInitializationOptions(),
                )
                initialized = true
            }
        }
    }
}
