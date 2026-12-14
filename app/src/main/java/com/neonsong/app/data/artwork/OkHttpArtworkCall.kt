package com.neonsong.app.data.artwork

import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response

internal sealed interface ProviderHttpOutcome {
    data class Success(val body: String) : ProviderHttpOutcome
    data class HttpFailure(val code: Int) : ProviderHttpOutcome
    data object NotFound : ProviderHttpOutcome
    data object Timeout : ProviderHttpOutcome
    data object NetworkError : ProviderHttpOutcome
}

internal class LyricsHttpOutcomeObserver(
    val onOutcome: (ProviderHttpOutcome) -> Unit,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<LyricsHttpOutcomeObserver>
}

internal suspend fun Call.awaitProviderHttpOutcome(): ProviderHttpOutcome =
    suspendCancellableCoroutine { continuation ->
        val observer = continuation.context[LyricsHttpOutcomeObserver]
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, error: IOException) {
                val outcome = if (!call.isCanceled() &&
                    (error is SocketTimeoutException || error is InterruptedIOException)
                ) {
                    ProviderHttpOutcome.Timeout
                } else {
                    ProviderHttpOutcome.NetworkError
                }
                if (!call.isCanceled()) observer?.onOutcome?.invoke(outcome)
                if (continuation.isActive) continuation.resume(outcome)
            }

            override fun onResponse(call: Call, response: Response) {
                val outcome = try {
                    response.use {
                        when {
                            it.code == 404 || it.code == 204 -> ProviderHttpOutcome.NotFound
                            it.isSuccessful -> {
                                val text = it.body?.string()
                                if (text != null) ProviderHttpOutcome.Success(text) else ProviderHttpOutcome.NetworkError
                            }
                            else -> ProviderHttpOutcome.HttpFailure(it.code)
                        }
                    }
                } catch (_: Exception) {
                    ProviderHttpOutcome.NetworkError
                }
                if (!call.isCanceled()) observer?.onOutcome?.invoke(outcome)
                if (continuation.isActive) continuation.resume(outcome)
            }
        })
    }

internal suspend fun Call.awaitSuccessfulBodyOrNull(): String? =
    (awaitProviderHttpOutcome() as? ProviderHttpOutcome.Success)?.body
