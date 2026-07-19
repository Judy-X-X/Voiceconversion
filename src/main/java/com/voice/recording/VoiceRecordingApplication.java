package com.voice.recording;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@MapperScan("com.voice.recording.mapper")
public class VoiceRecordingApplication {
    public static void main(String[] args) {
        SpringApplication.run(VoiceRecordingApplication.class, args);
    }
}