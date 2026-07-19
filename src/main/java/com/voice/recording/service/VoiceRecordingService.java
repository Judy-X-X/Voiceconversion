package com.voice.recording.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.voice.recording.entity.VoiceRecording;
import com.voice.recording.mapper.VoiceRecordingMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.client5.http.entity.mime.MultipartEntityBuilder;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class VoiceRecordingService extends ServiceImpl<VoiceRecordingMapper, VoiceRecording> {

    @Value("${file.upload-path}")
    private String uploadPath;

    private final ObjectMapper objectMapper = new ObjectMapper();

    public VoiceRecording uploadRecording(Integer userId, String name, MultipartFile file) throws IOException {
        Path uploadDir = Paths.get(uploadPath);
        if (!Files.exists(uploadDir)) {
            Files.createDirectories(uploadDir);
        }

        String originalFilename = file.getOriginalFilename();
        String extension = originalFilename != null && originalFilename.contains(".")
                ? originalFilename.substring(originalFilename.lastIndexOf("."))
                : ".webm";
        String newFilename = UUID.randomUUID() + extension;
        Path filePath = uploadDir.resolve(newFilename);
        Files.copy(file.getInputStream(), filePath);

        VoiceRecording recording = new VoiceRecording();
        // 暂时不设置 userId（防止表中没有这个字段）
        recording.setName(name != null && !name.isBlank() ? name : newFilename);
        recording.setFilename(newFilename);
        recording.setFilepath(filePath.toString());
        recording.setSize((int) file.getSize());
        this.save(recording);

        log.info("音频保存成功: {}, ID: {}, 用户ID: {}", recording.getName(), recording.getId(), userId);

        // 异步触发转写
        new Thread(() -> {
            try {
                transcribeRecording(recording.getId());
            } catch (Exception e) {
                log.warn("后台自动转写失败（可稍后手动点击）: {}", e.getMessage());
            }
        }).start();

        return recording;
    }

    public List<VoiceRecording> getUserRecordings(Integer userId) {
        // 暂时简化：查询所有记录，不按用户过滤（防止表中没有 user_id 字段）
        return this.list(new LambdaQueryWrapper<VoiceRecording>()
                .orderByDesc(VoiceRecording::getCreatedAt));
    }

    public void updateRecordingName(Integer id, String name) {
        VoiceRecording recording = new VoiceRecording();
        recording.setId(id);
        recording.setName(name);
        this.updateById(recording);
    }

    public String transcribeRecording(Integer id) throws IOException {
        VoiceRecording recording = this.getById(id);
        if (recording == null) {
            throw new RuntimeException("记录未找到");
        }

        log.info("开始转写 ID: {}, 文件路径: {}", id, recording.getFilepath());
        
        File audioFile = new File(recording.getFilepath());
        if (!audioFile.exists()) {
            log.error("音频文件不存在: {}", recording.getFilepath());
            throw new RuntimeException("音频文件不存在: " + recording.getFilepath());
        }
        log.info("音频文件存在，大小: {} bytes", audioFile.length());

        try (CloseableHttpClient httpClient = HttpClients.createDefault()) {
            HttpPost httpPost = new HttpPost("http://localhost:8000/transcribe");

            MultipartEntityBuilder builder = MultipartEntityBuilder.create();
            builder.addBinaryBody("file", audioFile);
            httpPost.setEntity(builder.build());

            log.info("正在调用 Whisper 服务...");
            
            String response = httpClient.execute(httpPost, responseObj -> {
                int statusCode = responseObj.getCode();
                String responseBody = org.apache.hc.core5.http.io.entity.EntityUtils.toString(responseObj.getEntity());
                log.info("Whisper 响应状态: {}, 响应内容: {}", statusCode, responseBody);
                if (statusCode != 200) {
                    throw new RuntimeException("Whisper 调用失败: " + statusCode + ", 响应: " + responseBody);
                }
                return responseBody;
            });

            JsonNode jsonNode = objectMapper.readTree(response);
            if (jsonNode.has("success") && jsonNode.get("success").asBoolean()) {
                String text = jsonNode.get("text").asText();
                log.info("转写成功: {}", text.length() > 30 ? text.substring(0, 30) + "..." : text);

                recording.setContent(text);
                this.updateById(recording);

                return text;
            } else {
                throw new RuntimeException("转写失败: " + jsonNode.path("error").asText());
            }
        }
    }
}