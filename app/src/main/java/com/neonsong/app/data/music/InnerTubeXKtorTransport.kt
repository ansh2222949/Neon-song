package com.neonsong.app.data.music

import java.lang.reflect.Modifier
import kotlin.jvm.functions.Function1

/**
 * Shared reflective Ktor `HttpClient` factory for `runtimeOnly` InnerTubeX bridges.
 * Each call returns a fresh independent transport client so Music and Watch retain
 * isolated headers, cookies, and auth state.
 */
internal object InnerTubeXKtorTransport {
    internal val DEFAULT_FACTORY_CLASSES = listOf(
        "io.ktor.client.HttpClientJvmKt",
        "io.ktor.client.HttpClientKt",
    )

    fun createHttpClient(
        candidateClassNames: List<String> = DEFAULT_FACTORY_CLASSES,
    ): Any {
        for (className in candidateClassNames) {
            val method = runCatching {
                Class.forName(className).methods.firstOrNull {
                    it.name == "HttpClient" && Modifier.isStatic(it.modifiers) &&
                        (it.parameterCount == 0 ||
                            (it.parameterCount == 1 && Function1::class.java.isAssignableFrom(it.parameterTypes[0])))
                }
            }.getOrNull() ?: continue
            return if (method.parameterCount == 0) {
                method.invoke(null)
            } else {
                method.invoke(null, { _: Any? -> Unit })
            }
        }
        error("Ktor JVM HttpClient factory was not found")
    }
}
