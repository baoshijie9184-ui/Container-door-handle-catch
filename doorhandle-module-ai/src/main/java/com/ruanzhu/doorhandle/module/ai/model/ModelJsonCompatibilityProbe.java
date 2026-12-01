package com.ruanzhu.doorhandle.module.ai.model;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.module.ai.config.AgentScopeProperties;
import io.agentscope.core.message.UserMessage;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.GenerateOptions;
import org.springframework.stereotype.Component;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/** An explicit, single paid attempt. Never retries, falls back, or writes a memory. */
@Component
public class ModelJsonCompatibilityProbe {
    private final ObjectMapper json;
    private com.ruanzhu.doorhandle.module.ai.config.AgentModelProperties deployment;

    public ModelJsonCompatibilityProbe(ObjectMapper json) { this.json = json; }

    @org.springframework.beans.factory.annotation.Autowired(required=false)
    void deploymentTransport(com.ruanzhu.doorhandle.module.ai.config.AgentModelProperties properties) {
        this.deployment = properties;
    }

    public boolean check(ModelConfigurationService.Runtime snapshot, String id) {
        if (id == null || !id.equals(snapshot.document().memoryModel())) return false;
        var settings = json.convertValue(snapshot.properties(), com.ruanzhu.doorhandle.module.ai.config.AgentModelProperties.class);
        if (deployment != null) settings = AgentModelService.deploymentTransport(settings, deployment);
        var connection = switch (id.split(":", 2)[0]) {
            case "dashscope" -> settings.getDashscope();
            case "deepseek" -> settings.getDeepseek();
            case "gemini" -> settings.getGemini();
            default -> null;
        };
        if (connection == null || !id.contains(":")) return false;
        connection.setModel(id.substring(id.indexOf(':') + 1));
        connection.setAdditionalModels(List.of());
        settings.setFallbackEnabled(false);
        settings.setMaxRetries(0);
        settings.setMaxOutputTokens(64);
        settings.setTimeout(Duration.ofSeconds(15));
        settings.setFirstTokenTimeout(Duration.ofSeconds(15));
        var agent = new AgentScopeProperties();
        agent.setModel(id);
        try (var client = new AgentModelService(settings, agent)) {
            var responses = client.memoryProbeModel(id).stream(
                    List.of(new UserMessage("Return only this JSON object: {\"compatible\":true}")), List.of(),
                    GenerateOptions.builder().stream(false).maxTokens(64)
                            .additionalBodyParam("response_format", Map.of("type", "json_object")).build())
                    .collectList().block(Duration.ofSeconds(20));
            var text = new StringBuilder();
            if (responses == null) return false;
            for (var response : responses) for (var block : response.getContent()) {
                if (block instanceof TextBlock part) text.append(part.getText());
                if (text.length() > 4096) return false;
            }
            var result = json.readTree(text.toString());
            return result != null && result.isObject() && result.size() == 1
                    && result.path("compatible").isBoolean() && result.path("compatible").booleanValue();
        } catch (Exception ignored) {
            // No provider exception or body reaches audit, logs or the HTTP response.
            return false;
        }
    }
}
