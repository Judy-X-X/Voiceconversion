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
import org.apache.hc.core5.http.ContentType;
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
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class VoiceRecordingService extends ServiceImpl<VoiceRecordingMapper, VoiceRecording> {

    @Value("${file.upload-path}")
    private String uploadPath;

    @Value("${file.ffmpeg-command:ffmpeg}")
    private String ffmpegCommand;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private static final Set<String> PLAYABLE_AUDIO_EXTENSIONS = new HashSet<>(Arrays.asList(
            ".mp3", ".wav", ".m4a", ".aac"
    ));

    private Path resolveUploadDir() throws IOException {
        String userDir = System.getProperty("user.dir");
        Path resolvedPath;
        if (userDir.endsWith("backend")) {
            resolvedPath = Paths.get(userDir, "uploads");
        } else {
            resolvedPath = Paths.get(userDir, "backend", "uploads");
        }
        if (!Files.exists(resolvedPath)) {
            Files.createDirectories(resolvedPath);
        }
        return resolvedPath;
    }

    private File resolveAudioFile(VoiceRecording recording) throws IOException {
        if (recording == null) {
            return null;
        }

        if (recording.getFilepath() != null && !recording.getFilepath().isBlank()) {
            Path rawPath = Paths.get(recording.getFilepath());
            if (rawPath.isAbsolute() && Files.exists(rawPath)) {
                return rawPath.toFile();
            }

            Path userDirPath = Paths.get(System.getProperty("user.dir"));
            Path[] candidates = new Path[] {
                    rawPath.normalize(),
                    userDirPath.resolve(rawPath).normalize(),
                    userDirPath.resolve("backend").resolve(rawPath).normalize(),
                    resolveUploadDir().resolve(rawPath.getFileName()).normalize()
            };

            for (Path candidate : candidates) {
                if (Files.exists(candidate)) {
                    return candidate.toFile();
                }
            }
        }

        if (recording.getFilename() != null && !recording.getFilename().isBlank()) {
            Path fallback = resolveUploadDir().resolve(recording.getFilename()).normalize();
            if (Files.exists(fallback)) {
                return fallback.toFile();
            }
        }

        return null;
    }

    private String getExtension(String filename) {
        if (filename == null || filename.isBlank()) {
            return "";
        }
        int dotIndex = filename.lastIndexOf('.');
        return dotIndex >= 0 ? filename.substring(dotIndex).toLowerCase() : "";
    }

    private String stripExtension(String filename) {
        if (filename == null || filename.isBlank()) {
            return "";
        }
        int dotIndex = filename.lastIndexOf('.');
        return dotIndex >= 0 ? filename.substring(0, dotIndex) : filename;
    }

    private boolean isDirectlyPlayable(File audioFile) {
        return PLAYABLE_AUDIO_EXTENSIONS.contains(getExtension(audioFile.getName()));
    }

    private File convertToPlayableMp3(File sourceFile) throws IOException {
        Path uploadDir = resolveUploadDir();
        String targetName = stripExtension(sourceFile.getName()) + ".mp3";
        Path targetPath = uploadDir.resolve(targetName);

        if (Files.exists(targetPath) && Files.getLastModifiedTime(targetPath).toMillis() >= Files.getLastModifiedTime(sourceFile.toPath()).toMillis()) {
            return targetPath.toFile();
        }

        ProcessBuilder processBuilder = new ProcessBuilder(
                ffmpegCommand,
                "-y",
                "-i", sourceFile.getAbsolutePath(),
                "-vn",
                "-codec:a", "libmp3lame",
                "-q:a", "4",
                targetPath.toString()
        );
        processBuilder.redirectErrorStream(true);

        Process process = processBuilder.start();
        String output;
        try {
            output = new String(process.getInputStream().readAllBytes());
            int exitCode = process.waitFor();
            if (exitCode != 0 || !Files.exists(targetPath)) {
                throw new RuntimeException("ffmpeg 转码失败: " + output);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("音频转码被中断", e);
        }

        log.info("音频已转换为可播放 mp3: {} -> {}", sourceFile.getName(), targetPath.getFileName());
        return targetPath.toFile();
    }

    private VoiceRecording normalizeRecordingStorage(VoiceRecording recording) throws IOException {
        if (recording == null) {
            return null;
        }

        File sourceFile = resolveAudioFile(recording);
        if (sourceFile == null || !sourceFile.exists()) {
            return recording;
        }

        if (".mp3".equals(getExtension(sourceFile.getName()))) {
            return recording;
        }

        File convertedFile = convertToPlayableMp3(sourceFile);
        if (!convertedFile.exists()) {
            throw new RuntimeException("转换后的 mp3 文件不存在");
        }

        String oldFileName = sourceFile.getName();
        recording.setFilename(convertedFile.getName());
        recording.setFilepath(convertedFile.getAbsolutePath());
        recording.setSize((int) convertedFile.length());
        this.updateById(recording);

        if (!oldFileName.equalsIgnoreCase(convertedFile.getName()) && Files.exists(sourceFile.toPath())) {
            Files.deleteIfExists(sourceFile.toPath());
        }

        return recording;
    }

    public File getPlayableAudioFile(Integer id) throws IOException {
        VoiceRecording recording = this.getById(id);
        if (recording == null) {
            throw new RuntimeException("记录未找到");
        }

        recording = normalizeRecordingStorage(recording);
        File sourceFile = resolveAudioFile(recording);
        if (sourceFile == null || !sourceFile.exists()) {
            throw new RuntimeException("音频文件不存在: " + recording.getFilepath());
        }

        if (isDirectlyPlayable(sourceFile)) {
            return sourceFile;
        }

        return convertToPlayableMp3(sourceFile);
    }

    public VoiceRecording uploadRecording(Integer userId, String name, MultipartFile file) throws IOException {
        Path uploadDir = resolveUploadDir();

        String originalFilename = file.getOriginalFilename();
        String extension = originalFilename != null && originalFilename.contains(".")
                ? originalFilename.substring(originalFilename.lastIndexOf("."))
                : ".webm";
        String newFilename = UUID.randomUUID() + extension;
        Path filePath = uploadDir.resolve(newFilename);
        Files.copy(file.getInputStream(), filePath);

        VoiceRecording recording = new VoiceRecording();
        recording.setUserId(userId);
        recording.setName(name != null && !name.isBlank() ? name : newFilename);
        recording.setFilename(newFilename);
        recording.setFilepath(filePath.toString());
        recording.setSize((int) file.getSize());
        this.save(recording);
        normalizeRecordingStorage(recording);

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
        LambdaQueryWrapper<VoiceRecording> wrapper = new LambdaQueryWrapper<VoiceRecording>()
                .orderByDesc(VoiceRecording::getCreatedAt);
        if (userId != null) {
            wrapper.eq(VoiceRecording::getUserId, userId);
        }
        List<VoiceRecording> recordings = this.list(wrapper);
        for (VoiceRecording recording : recordings) {
            try {
                normalizeRecordingStorage(recording);
            } catch (Exception e) {
                log.warn("录音 {} 转换为 mp3 失败: {}", recording.getId(), e.getMessage());
            }
        }
        return recordings;
    }

    public void deleteRecording(Integer id) throws IOException {
        VoiceRecording recording = this.getById(id);
        if (recording == null) {
            throw new RuntimeException("记录未找到");
        }

        File audioFile = resolveAudioFile(recording);
        if (audioFile != null && audioFile.exists()) {
            Files.deleteIfExists(audioFile.toPath());
        }

        if (audioFile != null) {
            Path convertedPath = resolveUploadDir().resolve(stripExtension(audioFile.getName()) + ".mp3");
            if (!audioFile.getName().equalsIgnoreCase(convertedPath.getFileName().toString()) && Files.exists(convertedPath)) {
                Files.deleteIfExists(convertedPath);
            }
        }

        this.removeById(id);
    }

    public void updateRecordingName(Integer id, String name) {
        VoiceRecording recording = new VoiceRecording();
        recording.setId(id);
        recording.setName(name);
        this.updateById(recording);
    }

    public void updateRecordingContent(Integer id, String content) {
        VoiceRecording recording = new VoiceRecording();
        recording.setId(id);
        recording.setContent(content);
        this.updateById(recording);
    }

    public String transcribeRecording(Integer id) throws IOException {
        VoiceRecording recording = this.getById(id);
        if (recording == null) {
            throw new RuntimeException("记录未找到");
        }

        recording = normalizeRecordingStorage(recording);

        log.info("开始转写 ID: {}, 文件路径: {}", id, recording.getFilepath());
        
        File audioFile = resolveAudioFile(recording);
        if (audioFile == null || !audioFile.exists()) {
            log.error("音频文件不存在: {}, filename={}", recording.getFilepath(), recording.getFilename());
            throw new RuntimeException("音频文件不存在: " + recording.getFilepath());
        }
        log.info("音频文件存在，大小: {} bytes", audioFile.length());

        try (CloseableHttpClient httpClient = HttpClients.createDefault()) {
            HttpPost httpPost = new HttpPost("http://localhost:8000/transcribe");
            boolean manualRetryMode = recording.getContent() != null && !recording.getContent().trim().isEmpty();

            MultipartEntityBuilder builder = MultipartEntityBuilder.create();
            builder.addBinaryBody("file", audioFile);
            builder.addTextBody("retry_mode", manualRetryMode ? "1" : "0", ContentType.TEXT_PLAIN);
            httpPost.setEntity(builder.build());

            log.info("正在调用 Whisper 服务，retry_mode={}", manualRetryMode);
            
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
