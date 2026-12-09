package com.ruanzhu.doorhandle.module.ai.assistant.service;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * 记录模型在本轮通过 save_memory 判断需要提炼的记忆。
 * 写入在回答保存后统一派发，避免执行过程中记忆服务写锁影响本轮上下文校验。
 */
@Component
public class AgentMemoryIntents {
    public static final int MAX_PER_RUN = 5;
    public static final int MAX_LENGTH = 2000;
    private static final Pattern EXPLICIT = Pattern.compile(
            "(记住|记下|记一下|牢记|别忘了|不要忘记|保存.{0,6}(偏好|习惯))|(?i)\\b(please remember|remember that|keep in mind|don'?t forget)\\b");
    private final Map<String, LinkedHashSet<String>> runs = new ConcurrentHashMap<>();
    private final Map<String, LinkedHashSet<String>> deferred = new ConcurrentHashMap<>();

    /** 用户明确要求记住时，即使模型漏调工具也必须提炼。 */
    public static boolean explicitRequest(String text) {
        return text != null && !text.isBlank() && !text.stripLeading().startsWith("/") && EXPLICIT.matcher(text).find();
    }

    public boolean record(String runId, String content) {
        if (runId == null || runId.isBlank() || content == null) return false;
        String value = content.strip();
        if (value.isEmpty() || value.length() > MAX_LENGTH) return false;
        var items = runs.computeIfAbsent(runId, ignored -> new LinkedHashSet<>());
        synchronized (items) {
            if (items.contains(value)) return true;
            if (items.size() >= MAX_PER_RUN) return false;
            items.add(value);
            return true;
        }
    }

    public List<String> take(String runId) {
        if (runId == null) return List.of();
        var items = runs.remove(runId);
        if (items == null) return List.of();
        synchronized (items) { return List.copyOf(items); }
    }

    /** 本轮仍在等待后台任务或补充信息时，先暂存，待会话完成后再提炼。 */
    public void defer(String sessionKey, List<String> items) {
        if (sessionKey == null || items == null || items.isEmpty()) return;
        var pending = deferred.computeIfAbsent(sessionKey, ignored -> new LinkedHashSet<>());
        synchronized (pending) {
            for (String item : items) if (pending.size() < MAX_PER_RUN * 2) pending.add(item);
        }
    }

    public List<String> takeDeferred(String sessionKey) {
        if (sessionKey == null) return List.of();
        var pending = deferred.remove(sessionKey);
        if (pending == null) return List.of();
        synchronized (pending) { return new ArrayList<>(pending); }
    }

    public void discard(String runId) {
        if (runId != null) runs.remove(runId);
    }
}
