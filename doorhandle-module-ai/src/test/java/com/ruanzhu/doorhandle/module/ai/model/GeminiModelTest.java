package com.ruanzhu.doorhandle.module.ai.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import com.ruanzhu.doorhandle.module.ai.config.AgentModelProperties;
import com.ruanzhu.doorhandle.module.ai.config.AgentScopeProperties;
import io.agentscope.core.message.AssistantMessage;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultMessage;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.message.UserMessage;
import io.agentscope.core.model.GenerateOptions;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class GeminiModelTest {
    @Test void nativeFallbackResumesToolHistoryThroughGatewayWithOwnCredential() throws Exception {
        ObjectMapper json = new ObjectMapper();
        var bodies = new CopyOnWriteArrayList<JsonNode>();
        var paths = new CopyOnWriteArrayList<String>();
        var googleKeys = new CopyOnWriteArrayList<String>();
        var primaryCalls = new AtomicInteger();
        var gateway = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        gateway.createContext("/llm/openai/v1/responses", exchange -> {
            primaryCalls.incrementAndGet();
            exchange.sendResponseHeaders(503, -1);
            exchange.close();
        });
        gateway.createContext("/llm/gemini/", exchange -> {
            paths.add(exchange.getRequestURI().getPath());
            googleKeys.add(String.valueOf(exchange.getRequestHeaders().getFirst("x-goog-api-key")));
            bodies.add(json.readTree(exchange.getRequestBody()));
            byte[] data = "data: {\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":[{\"text\":\"ready\"}]},\"finishReason\":\"STOP\"}]}\n\n".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, data.length);
            exchange.getResponseBody().write(data);
            exchange.close();
        });
        gateway.start();
        var props = new AgentModelProperties();
        props.getOpenai().setApiKey("fixture-primary");
        props.getGemini().setApiKey("fixture-google");
        props.setFallbackEnabled(true);
        props.setGatewayBaseUrl("http://127.0.0.1:" + gateway.getAddress().getPort());
        String backup = "gemini:" + props.getGemini().getModel();
        props.setFallbackModels(List.of(backup));
        var agent = new AgentScopeProperties();
        agent.setModel("openai-official:" + props.getOpenai().getModel());
        try (var models = new AgentModelService(props, agent)) {
            var original = "original signature".getBytes(StandardCharsets.UTF_8);
            for (boolean signed : List.of(false, true)) {
                var call = ToolUseBlock.builder().id("call-1").name("lookup_label").input(Map.of("code","C7"));
                if (signed) call.metadata(Map.of(ToolUseBlock.METADATA_THOUGHT_SIGNATURE, original));
                var history = new ArrayList<Msg>();
                history.add(new UserMessage("Read the label."));
                history.add(new AssistantMessage(call.build()));
                history.add(new ToolResultMessage("call-1", "lookup_label", "violet"));
                var response = models.resolve(signed ? backup : agent.getModel()).stream(history, List.of(),
                        GenerateOptions.builder().stream(true).build()).collectList().block(Duration.ofSeconds(12));
                assertThat(response).isNotEmpty();
                assertThat(response.get(0).getContent().get(0)).isInstanceOfSatisfying(TextBlock.class,
                        text -> assertThat(text.getText()).isEqualTo("ready"));
            }
            assertThat(primaryCalls).hasValue(1);
            assertThat(googleKeys).containsExactly("fixture-google","fixture-google");
            assertThat(paths).containsOnly("/llm/gemini/v1beta/models/" + props.getGemini().getModel() + ":streamGenerateContent");
            for (int i = 0; i < bodies.size(); i++) {
                JsonNode part = bodies.get(i).path("contents").get(1).path("parts").get(0);
                byte[] expected = i == 0 ? "skip_thought_signature_validator".getBytes(StandardCharsets.UTF_8) : original;
                assertThat(Base64.getDecoder().decode(part.path("thoughtSignature").asText())).isEqualTo(expected);
            }
            assertThat(json.writeValueAsString(models.catalog())).doesNotContain("fixture-primary","fixture-google");
        } finally {
            gateway.stop(0);
        }
    }
}
