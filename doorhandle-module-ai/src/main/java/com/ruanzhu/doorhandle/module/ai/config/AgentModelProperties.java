package com.ruanzhu.doorhandle.module.ai.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.ruanzhu.doorhandle.module.ai.model.ModelThinkingPolicy;

/** Server-owned model credentials. Never serialize this configuration to clients. */
@Validated
@ConfigurationProperties(prefix = "agentscope.models")
public class AgentModelProperties {
    public static final int MAX_PROVIDERS = 16;
    @Min(1) @Max(1024)
    private int maxConcurrentCalls=32;
    public int getMaxConcurrentCalls(){return maxConcurrentCalls;}
    public void setMaxConcurrentCalls(int value){maxConcurrentCalls=value;}
    private Duration timeout = Duration.ofSeconds(60);
    @Min(0) @Max(3) private int maxRetries = 2;
    @Min(16) private int maxOutputTokens = 4096;
    private boolean fallbackEnabled;
    private String fallbackModel = "deepseek:deepseek-flash";
    private List<String> fallbackModels = List.of();
    private boolean freeTierFallbackOnly;
    private List<String> additionalFallbackModels = List.of();
    private Duration firstTokenTimeout = Duration.ofSeconds(15);
    @Min(1) private int failureThreshold = 2;
    private Duration circuitCooldown = Duration.ofSeconds(60);
    private Duration quotaCooldown = Duration.ofMinutes(5);
    private boolean store;
    private String actorAuthorization = "";
    private String proxyUrl = "";
    private String gatewayBaseUrl = "";
    public static final List<String> PROVIDERS = List.of("dashscope", "deepseek", "openai", "gemini");
    private Connection gemini = new Connection("https://generativelanguage.googleapis.com", "gemini-3.5-flash-lite");
    private Connection dashscope = new Connection("https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus");
    private Connection deepseek = new Connection("https://api.deepseek.com", "deepseek-flash");
    private Connection openai = new Connection("https://api.openai.com/v1", "gpt-4o-mini");
    private Map<String, Connection> customProviders = new LinkedHashMap<>();
    private Map<String, ModelThinkingPolicy> modelThinking = new LinkedHashMap<>();

    public static boolean isValidProviderKey(String key) {
        if (key == null || key.isBlank()) return false;
        if (PROVIDERS.contains(key)) return true;
        return key.matches("[a-z][a-z0-9_-]{1,23}")
                && !"openai-official".equals(key)
                && !"all".equals(key)
                && !"other".equals(key);
    }

    public Duration getTimeout() { return timeout; }
    public void setTimeout(Duration value) { timeout = value; }
    public int getMaxRetries() { return maxRetries; }
    public void setMaxRetries(int value) { maxRetries = value; }
    public int getMaxOutputTokens() { return maxOutputTokens; }
    public void setMaxOutputTokens(int value) { maxOutputTokens = value; }
    public boolean isFallbackEnabled() { return fallbackEnabled; }
    public void setFallbackEnabled(boolean value) { fallbackEnabled = value; }
    public boolean isFreeTierFallbackOnly() { return freeTierFallbackOnly; }
    public void setFreeTierFallbackOnly(boolean value) { freeTierFallbackOnly = value; }
    public String getFallbackModel() { return fallbackModel; }
    public void setFallbackModel(String value) { fallbackModel = value; }
    public List<String> getFallbackModels() { return fallbackModels; }
    public void setFallbackModels(List<String> value) { fallbackModels = value; }
    public List<String> getAdditionalFallbackModels() { return additionalFallbackModels; }
    public void setAdditionalFallbackModels(List<String> value) { additionalFallbackModels = value; }
    public Duration getFirstTokenTimeout() { return firstTokenTimeout; }
    public void setFirstTokenTimeout(Duration value) { firstTokenTimeout = value; }
    public int getFailureThreshold() { return failureThreshold; }
    public void setFailureThreshold(int value) { failureThreshold = value; }
    public Duration getCircuitCooldown() { return circuitCooldown; }
    public void setCircuitCooldown(Duration value) { circuitCooldown = value; }
    public Duration getQuotaCooldown() { return quotaCooldown; }
    public void setQuotaCooldown(Duration value) { quotaCooldown = value; }
    public boolean isStore() { return store; }
    public void setStore(boolean value) { store = value; }
    public String getActorAuthorization() { return actorAuthorization; }
    public void setActorAuthorization(String value) { actorAuthorization = value; }
    public String getProxyUrl() { return proxyUrl; }
    public void setProxyUrl(String value) { proxyUrl = value; }
    public String getGatewayBaseUrl() { return gatewayBaseUrl; }
    public void setGatewayBaseUrl(String value) { gatewayBaseUrl = value; }
    public Connection getGemini() { return gemini; }
    public void setGemini(Connection value) { gemini = value; }
    public Connection getDashscope() { return dashscope; }
    public void setDashscope(Connection value) { dashscope = value; }
    public Connection getDeepseek() { return deepseek; }
    public void setDeepseek(Connection value) { deepseek = value; }
    public Connection getOpenai() { return openai; }
    public void setOpenai(Connection value) { openai = value; }
    public Map<String, Connection> getCustomProviders() { return customProviders; }
    public void setCustomProviders(Map<String, Connection> value) { customProviders = value == null ? new LinkedHashMap<>() : new LinkedHashMap<>(value); }
    public Map<String, ModelThinkingPolicy> getModelThinking() { return modelThinking; }
    public void setModelThinking(Map<String, ModelThinkingPolicy> value) { modelThinking = value == null ? new LinkedHashMap<>() : new LinkedHashMap<>(value); }

    public static class Connection {
        private String apiKey = "";
        private String baseUrl;
        private String model;
        private List<String> additionalModels = List.of();
        private String name;
        private String notes;
        private String websiteUrl;
        private String upstreamFormat;
        private String authField;
        private Boolean fullUrl;
        private String presetId;
        private String retryPolicy;
        public Connection() {}
        public Connection(String baseUrl, String model) { this.baseUrl = baseUrl; this.model = model; }
        public String getApiKey() { return apiKey; }
        public void setApiKey(String value) { apiKey = value; }
        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String value) { baseUrl = value; }
        public String getModel() { return model; }
        public void setModel(String value) { model = value; }
        public List<String> getAdditionalModels() { return additionalModels; }
        public void setAdditionalModels(List<String> value) { additionalModels = value; }
        public String getName() { return name; }
        public void setName(String value) { name = value; }
        public String getNotes() { return notes; }
        public void setNotes(String value) { notes = value; }
        public String getWebsiteUrl() { return websiteUrl; }
        public void setWebsiteUrl(String value) { websiteUrl = value; }
        public String getUpstreamFormat() { return upstreamFormat; }
        public void setUpstreamFormat(String value) { upstreamFormat = value; }
        public String getAuthField() { return authField; }
        public void setAuthField(String value) { authField = value; }
        public Boolean getFullUrl() { return fullUrl; }
        public void setFullUrl(Boolean value) { fullUrl = value; }
        public String getPresetId() { return presetId; }
        public void setPresetId(String value) { presetId = value; }
        public String getRetryPolicy() { return retryPolicy; }
        public void setRetryPolicy(String value) { retryPolicy = value; }
    }
}
