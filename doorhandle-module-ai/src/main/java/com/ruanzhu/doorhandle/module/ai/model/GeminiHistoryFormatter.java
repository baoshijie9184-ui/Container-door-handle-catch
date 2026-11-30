package com.ruanzhu.doorhandle.module.ai.model;

import com.google.genai.types.Content;
import com.google.genai.types.Part;
import io.agentscope.core.message.Msg;
import io.agentscope.extensions.model.gemini.formatter.GeminiChatFormatter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Retain native signatures and adapt a tool step already executed on a different provider. */
final class GeminiHistoryFormatter extends GeminiChatFormatter {
    @Override
    protected List<Content> doFormat(List<Msg> messages) {
        List<Content> source = super.doFormat(messages);
        int currentTurn = source.size();
        while (currentTurn > 0) {
            Content item = source.get(currentTurn - 1);
            if ("user".equals(item.role().orElse("")) && !onlyToolResults(item)) break;
            currentTurn--;
        }
        var history = new ArrayList<Content>(source.size());
        for (int i = 0; i < source.size(); i++) {
            Content item = source.get(i);
            if (onlyToolResults(item) && !history.isEmpty() && onlyToolResults(history.get(history.size() - 1))) {
                // The API expects all results of a parallel call in one user message, in their original order.
                Content previous = history.get(history.size() - 1);
                var parts = new ArrayList<>(previous.parts().orElseThrow());
                parts.addAll(item.parts().orElseThrow());
                history.set(history.size() - 1, previous.toBuilder().parts(parts).build());
            } else {
                history.add(i >= currentTurn ? withTransferredCall(item) : item);
            }
        }
        return history;
    }

    private static boolean onlyToolResults(Content item) {
        List<Part> parts = item.parts().orElse(List.of());
        return "user".equals(item.role().orElse("")) && !parts.isEmpty()
                && parts.stream().allMatch(part -> part.functionResponse().isPresent());
    }

    private static Content withTransferredCall(Content item) {
        if (!"model".equals(item.role().orElse(""))) return item;
        List<Part> parts = item.parts().orElse(List.of());
        for (int i = 0; i < parts.size(); i++) {
            Part part = parts.get(i);
            if (part.functionCall().isEmpty()) continue;
            if (part.thoughtSignature().isPresent()) return item;
            // Google's cross-provider history marker applies only to the first call of a tool step.
            var copy = new ArrayList<>(parts);
            copy.set(i, part.toBuilder().thoughtSignature("skip_thought_signature_validator"
                    .getBytes(StandardCharsets.UTF_8)).build());
            return item.toBuilder().parts(copy).build();
        }
        return item;
    }
}
