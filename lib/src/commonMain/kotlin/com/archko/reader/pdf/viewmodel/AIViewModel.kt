package com.archko.reader.pdf.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.archko.reader.pdf.cache.AppDatabase
import com.archko.reader.pdf.entity.AIPageConversation
import com.archko.reader.pdf.entity.AIProvider
import com.archko.reader.pdf.service.AIService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kreader.lib.generated.resources.Res
import kreader.lib.generated.resources.ai_api_call_failed
import kreader.lib.generated.resources.ai_api_empty_response
import kreader.lib.generated.resources.ai_api_key_not_configured
import kreader.lib.generated.resources.ai_api_request_failed
import kreader.lib.generated.resources.ai_call_failed
import kreader.lib.generated.resources.ai_empty_response
import kreader.lib.generated.resources.ai_error_occurred
import kreader.lib.generated.resources.ai_not_configured
import kreader.lib.generated.resources.ai_provider_glm
import kreader.lib.generated.resources.ai_provider_qwen
import kreader.lib.generated.resources.ai_system_prompt
import kreader.lib.generated.resources.ai_unsupported_provider
import kreader.lib.generated.resources.ai_user_prompt_format
import org.jetbrains.compose.resources.getString

public class AIViewModel : ViewModel() {

    public var database: AppDatabase? = null

    public var aiService: AIService = AIService()

    private val _providers = MutableStateFlow<List<AIProvider>>(emptyList())
    public val providers: StateFlow<List<AIProvider>> = _providers

    private val _defaultProvider = MutableStateFlow<AIProvider?>(null)
    public val defaultProvider: StateFlow<AIProvider?> = _defaultProvider

    private val _conversations = MutableStateFlow<List<AIPageConversation>>(emptyList())
    public val conversations: StateFlow<List<AIPageConversation>> = _conversations

    private val _isLoading = MutableStateFlow(false)
    public val isLoading: StateFlow<Boolean> = _isLoading

    init {
        viewModelScope.launch {
            initializeDefaultProviders()
            initializeAIService()
        }
    }

    public suspend fun getAIPromptConfig(): AIService.AIPromptConfig {
        return AIService.AIPromptConfig(
            systemPrompt = getString(Res.string.ai_system_prompt),
            userPromptFormat = getString(Res.string.ai_user_prompt_format),
            unsupportedProvider = getString(Res.string.ai_unsupported_provider),
            apiRequestFailed = getString(Res.string.ai_api_request_failed),
            apiEmptyResponse = getString(Res.string.ai_api_empty_response),
            emptyResponse = getString(Res.string.ai_empty_response),
            apiCallFailed = getString(Res.string.ai_api_call_failed)
        )
    }

    private suspend fun initializeAIService() {
        try {
            val config = getAIPromptConfig()
            aiService.setPromptConfig(config)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    public suspend fun initializeDefaultProviders() {
        val allDefaults = listOf(
            AIProvider(
                id = "deepseek",
                name = "DeepSeek",
                apiKey = "",
                baseUrl = "https://api.deepseek.com",
                model = "deepseek-v4-flash",
                maxTokens = 100000,
                temperature = 0.7f,
                isDefault = false
            ),
            AIProvider(
                id = "qwen",
                name = getString(Res.string.ai_provider_qwen),
                apiKey = "",
                baseUrl = "https://dashscope.aliyuncs.com",
                model = "qwen-turbo",
                maxTokens = 100000,
                temperature = 0.7f,
                isDefault = false
            ),
            AIProvider(
                id = "glm",
                name = getString(Res.string.ai_provider_glm),
                apiKey = "",
                baseUrl = "https://open.bigmodel.cn",
                model = "glm-4-flash",
                maxTokens = 100000,
                temperature = 0.7f,
                isDefault = false
            ),
            AIProvider(
                id = "openai",
                name = "OpenAI GPT",
                apiKey = "",
                baseUrl = "https://api.openai.com",
                model = "gpt-4o-mini",
                maxTokens = 100000,
                temperature = 0.7f,
                isDefault = false
            ),
            AIProvider(
                id = "gemini",
                name = "Google Gemini",
                apiKey = "",
                baseUrl = "https://generativelanguage.googleapis.com",
                model = "gemini-2.0-flash",
                maxTokens = 100000,
                temperature = 0.7f,
                isDefault = false
            )
        )
        _providers.value = allDefaults
        _defaultProvider.value = allDefaults.find { it.isDefault }
    }

    public fun loadProviders() {
        val default = _defaultProvider.value
        _providers.value = _providers.value.toList()
        _defaultProvider.value = default
    }

    public fun updateProvider(provider: AIProvider) {
        viewModelScope.launch {
            val currentProviders = _providers.value.toMutableList()
            val index = currentProviders.indexOfFirst { it.id == provider.id }
            provider.updatedAt = System.currentTimeMillis()
            if (index >= 0) {
                currentProviders[index] = provider
            } else {
                currentProviders.add(provider)
            }
            _providers.value = currentProviders
            if (provider.isDefault) {
                _defaultProvider.value = provider
            }
            database?.aiProviderDao()?.updateProvider(provider)
        }
    }

    public fun setDefaultProvider(id: String) {
        viewModelScope.launch {
            val currentProviders = _providers.value.map {
                it.apply { isDefault = it.id == id }
            }
            _providers.value = currentProviders
            _defaultProvider.value = currentProviders.find { it.isDefault }
            database?.aiProviderDao()?.clearAllDefaults()
            database?.aiProviderDao()?.setDefault(id)
        }
    }

    public suspend fun getCurrentProvider(): AIProvider? {
        return _defaultProvider.value
    }

    public fun loadConversations(path: String, pageIndex: Int) {
        viewModelScope.launch {
            val list = database?.aiPageConversationDao()?.getConversationsByPage(path, pageIndex)
                ?: emptyList()
            _conversations.value = list
        }
    }

    public fun saveConversation(
        documentPath: String,
        documentName: String,
        pageIndex: Int,
        question: String,
        answer: String,
        pageContent: String
    ) {
        viewModelScope.launch {
            val conversation = AIPageConversation(
                documentPath = documentPath,
                documentName = documentName,
                pageIndex = pageIndex,
                question = question,
                answer = answer,
                pageContent = pageContent
            )
            database?.aiPageConversationDao()?.insertConversation(conversation)
            loadConversations(documentPath, pageIndex)
        }
    }

    public fun deleteConversation(conversation: AIPageConversation) {
        viewModelScope.launch {
            database?.aiPageConversationDao()?.deleteConversation(conversation)
            loadConversations(conversation.documentPath, conversation.pageIndex)
        }
    }

    public fun setLoading(loading: Boolean) {
        _isLoading.value = loading
    }

    public fun askQuestion(
        documentPath: String,
        documentName: String,
        pageIndex: Int,
        question: String,
        pageContent: String,
        onSuccess: (answer: String, promptTokens: Int, completionTokens: Int, totalTokens: Int) -> Unit,
        onError: (String) -> Unit
    ) {
        viewModelScope.launch {
            _isLoading.value = true

            try {
                val provider = getCurrentProvider()
                if (provider == null) {
                    onError(getString(Res.string.ai_not_configured))
                    _isLoading.value = false
                    return@launch
                }

                if (provider.apiKey.isBlank()) {
                    onError(getString(Res.string.ai_api_key_not_configured).format(provider.name))
                    _isLoading.value = false
                    return@launch
                }

                val result = aiService.chat(provider, question, pageContent)

                result.fold(
                    onSuccess = { aiResponse ->
                        saveConversation(
                            documentPath = documentPath,
                            documentName = documentName,
                            pageIndex = pageIndex,
                            question = question,
                            answer = aiResponse.answer,
                            pageContent = pageContent
                        )
                        onSuccess(
                            aiResponse.answer,
                            aiResponse.promptTokens,
                            aiResponse.completionTokens,
                            aiResponse.totalTokens
                        )
                    },
                    onFailure = { error ->
                        onError(error.message ?: getString(Res.string.ai_call_failed))
                    }
                )
            } catch (e: Exception) {
                onError(getString(Res.string.ai_error_occurred).format(e.message ?: ""))
            } finally {
                _isLoading.value = false
            }
        }
    }

    public fun loadAllConversations(documentPath: String) {
        viewModelScope.launch {
            val allConversations = database?.aiPageConversationDao()
                ?.getConversationsByDocument(documentPath) ?: emptyList()
            _conversations.value = allConversations
        }
    }

    override fun onCleared() {
        super.onCleared()
    }
}
