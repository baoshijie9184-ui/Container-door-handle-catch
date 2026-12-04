package com.ruanzhu.doorhandle.module.ai.assistant.service;

import com.ruanzhu.doorhandle.module.ai.assistant.config.properties.ChatAssistantProperties;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LocalTextEmbeddingServiceTest {

    @Test
    void embedReturnsDeterministicNormalizedVector() {
        ChatAssistantProperties properties = new ChatAssistantProperties();
        properties.setChromaEmbeddingDimension(64);
        LocalTextEmbeddingService service = new LocalTextEmbeddingService(properties);

        float[] first = service.embed("复检任务返工复检");
        float[] second = service.embed("复检任务返工复检");

        assertThat(first).hasSize(64);
        assertThat(first).containsExactly(second);
        assertThat(l2Norm(first)).isBetween(0.99D, 1.01D);
    }

    private double l2Norm(float[] vector) {
        double sum = 0D;
        for (float value : vector) {
            sum += value * value;
        }
        return Math.sqrt(sum);
    }
}
