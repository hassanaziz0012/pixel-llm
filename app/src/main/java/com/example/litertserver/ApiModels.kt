package com.example.litertserver

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ChatRequest(
    val prompt: String
)

@Serializable
data class ChatResponse(
    val response: String,
    val latencyMs: Long? = null,
    val tokensGenerated: Int? = null
)

@Serializable
data class ChatMessage(
    val role: String,
    val content: String
)

@Serializable
data class ChatCompletionRequest(
    val model: String = "gemma",
    val messages: List<ChatMessage> = emptyList(),
    val temperature: Float? = null,
    val max_tokens: Int? = null,
    val stream: Boolean? = false
)

@Serializable
data class ChatCompletionChoice(
    val index: Int = 0,
    val message: ChatMessage,
    @SerialName("finish_reason") val finishReason: String = "stop"
)

@Serializable
data class ChatCompletionUsage(
    @SerialName("prompt_tokens") val promptTokens: Int = 0,
    @SerialName("completion_tokens") val completionTokens: Int = 0,
    @SerialName("total_tokens") val totalTokens: Int = 0
)

@Serializable
data class ChatCompletionResponse(
    val id: String,
    val `object`: String = "chat.completion",
    val created: Long,
    val model: String,
    val choices: List<ChatCompletionChoice>,
    val usage: ChatCompletionUsage = ChatCompletionUsage()
)

@Serializable
data class HealthResponse(
    val status: String,
    val isReady: Boolean,
    val activeModel: String,
    val modelPath: String,
    val backend: String,
    val port: Int,
    val uptimeSeconds: Long,
    val memoryUsageMb: Long
)

@Serializable
data class ModelItem(
    val id: String,
    val name: String,
    val path: String,
    val sizeBytes: Long,
    val isAvailable: Boolean
)

@Serializable
data class ModelListResponse(
    val `object`: String = "list",
    val data: List<ModelItem>
)

@Serializable
data class SelectModelRequest(
    val modelPath: String,
    val backend: String? = null
)

@Serializable
data class GenericResponse(
    val success: Boolean,
    val message: String
)
