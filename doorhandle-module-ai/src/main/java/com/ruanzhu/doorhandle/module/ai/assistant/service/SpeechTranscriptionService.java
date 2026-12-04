package com.ruanzhu.doorhandle.module.ai.assistant.service;

import org.springframework.web.multipart.MultipartFile;

public interface SpeechTranscriptionService {

    String transcribe(MultipartFile file);
}
