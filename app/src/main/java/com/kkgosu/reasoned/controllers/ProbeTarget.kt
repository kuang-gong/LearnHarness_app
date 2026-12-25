package com.kkgosu.reasoned.controllers

import com.kkgosu.reasoned.ReasonedApplication
import com.kkgosu.reasoned.api.Connections
import com.kkgosu.reasoned.api.ProviderFailure
import com.kkgosu.reasoned.api.WireProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Local-only snapshot. Require the same billing identity and model again after confirmation. */
internal class ProbeTarget private constructor(
    private val connection: String, val model: String, val destination: String, private val keyless: Boolean
) {
    val plan get() = Connections.isPlan(connection)

    suspend fun send(app: ReasonedApplication, input: StudyProbe.Input, check: StudyProbe.Check): String {
        verifySelection(app)
        return StudyProbe.run(input, model, plan, app.provider(connection), check)
    }

    suspend fun ask(app: ReasonedApplication, question: TabletQuestion): String = withContext(Dispatchers.IO) {
        verifySelection(app)
        question.run(model, app.provider(connection))
    }

    fun sameSelection(other: ProbeTarget?) = other != null && other.connection == connection &&
        other.model == model && other.destination == destination && other.keyless == keyless

    private suspend fun verifySelection(app: ReasonedApplication) {
        val now = selected(app)
        if (!sameSelection(now))
            throw ProviderFailure("probe_changed")
    }

    companion object {
        fun validEndpoint(value: String): Boolean {
            val url = value.toHttpUrlOrNull() ?: return false
            return Connections.customUrl(value) && url.isHttps && url.username.isEmpty() && url.password.isEmpty() &&
                !value.contains('\\') && !url.encodedPath.endsWith("/chat/completions", ignoreCase = true)
        }

        suspend fun selected(app: ReasonedApplication): ProbeTarget? = withContext(Dispatchers.IO) {
            val connection = app.savedConnection()
            val model = app.savedModel(connection)
            if (!WireProvider.MODEL_ID.matches(model) || model.startsWith("sk-")) return@withContext null
            if (Connections.isPlan(connection)) {
                app.chatGpt.reload()
                val account = app.chatGpt.state.value.accounts.find { it.id == connection && it.connected && it.plan }
                    ?: return@withContext null
                val label = account.label
                val masked = if ('@' in label) label.take(1) + "•••@" + label.substringAfterLast('@') else "ChatGPT"
                return@withContext ProbeTarget(connection, model, masked, false)
            }
            if (!Connections.custom(connection)) return@withContext null
            val config = app.providerConfig(connection) ?: return@withContext null
            val url = config.baseUrl.toHttpUrlOrNull() ?: return@withContext null
            if (!validEndpoint(config.baseUrl) ||
                Connections.endpointId(config.baseUrl) != Connections.customId(connection)) return@withContext null
            if (!config.keyless && !app.credentialStore(config.credentialId).hasSavedKey()) return@withContext null
            ProbeTarget(connection, model, url.newBuilder().encodedPath("/").build().toString().trimEnd('/'), config.keyless)
        }
    }
}
