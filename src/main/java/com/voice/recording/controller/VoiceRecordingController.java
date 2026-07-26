package com.voice.recording.controller;

import com.voice.recording.entity.User;
import com.voice.recording.entity.VoiceRecording;
import com.voice.recording.service.VoiceRecordingService;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import jakarta.servlet.http.HttpSession;
import java.io.File;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/")
@RequiredArgsConstructor
@CrossOrigin(originPatterns = "*", allowCredentials = "true")
public class VoiceRecordingController implements WebMvcConfigurer {

    private final VoiceRecordingService voiceRecordingService;

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        // 使用绝对路径确保能找到 uploads 目录
        String userDir = System.getProperty("user.dir");
        String uploadPath;
        if (userDir.endsWith("backend")) {
            uploadPath = "file:" + userDir + "/uploads/";
        } else {
            uploadPath = "file:" + userDir + "/backend/uploads/";
        }
        System.out.println("静态资源路径: " + uploadPath);
        registry.addResourceHandler("/uploads/**")
                .addResourceLocations(uploadPath);
    }

    @PostMapping("/upload")
    public Map<String, Object> upload(@RequestParam("name") String name,
                                      @RequestParam("audio") MultipartFile file,
                                      HttpSession session) {
        try {
            // 暂时简化：默认使用 userId=1，方便测试
            Integer userId = 1;
            VoiceRecording recording = voiceRecordingService.uploadRecording(userId, name, file);
            Map<String, Object> result = new HashMap<>();
            result.put("id", recording.getId());
            result.put("name", recording.getName());
            result.put("filename", recording.getFilename());
            result.put("size", recording.getSize());
            result.put("message", "文件已保存");
            result.put("success", true);
            return result;
        } catch (Exception e) {
            Map<String, Object> error = new HashMap<>();
            error.put("success", false);
            error.put("message", "上传失败: " + e.getMessage());
            return error;
        }
    }

    @GetMapping("/recordings")
    public List<VoiceRecording> getRecordings(HttpSession session) {
        // 暂时简化：默认使用 userId=1，方便测试
        Integer userId = 1;
        return voiceRecordingService.getUserRecordings(userId);
    }

    @GetMapping("/recordings/{id}/media")
    public ResponseEntity<Resource> getRecordingMedia(@PathVariable Integer id) {
        try {
            File audioFile = voiceRecordingService.getPlayableAudioFile(id);
            MediaType mediaType = MediaType.APPLICATION_OCTET_STREAM;
            String detectedType = Files.probeContentType(audioFile.toPath());
            if (detectedType != null && !detectedType.isBlank()) {
                mediaType = MediaType.parseMediaType(detectedType);
            } else if (audioFile.getName().toLowerCase().endsWith(".mp3")) {
                mediaType = MediaType.parseMediaType("audio/mpeg");
            }

            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + audioFile.getName() + "\"")
                    .contentLength(audioFile.length())
                    .contentType(mediaType)
                    .body(new FileSystemResource(audioFile));
        } catch (Exception e) {
            return ResponseEntity.notFound().build();
        }
    }

    @PutMapping("/recordings/{id}")
    public Map<String, String> updateName(@PathVariable Integer id,
                                          @RequestBody Map<String, String> body) {
        voiceRecordingService.updateRecordingName(id, body.get("name"));
        Map<String, String> result = new HashMap<>();
        result.put("message", "名称更新成功");
        return result;
    }

    @DeleteMapping("/recordings/{id}")
    public Map<String, Object> deleteRecording(@PathVariable Integer id) {
        try {
            voiceRecordingService.deleteRecording(id);
            Map<String, Object> result = new HashMap<>();
            result.put("success", true);
            result.put("message", "录音删除成功");
            return result;
        } catch (Exception e) {
            Map<String, Object> error = new HashMap<>();
            error.put("success", false);
            error.put("error", e.getMessage());
            return error;
        }
    }

    @PostMapping("/recordings/{id}/transcribe")
    public Map<String, Object> transcribe(@PathVariable Integer id) {
        try {
            String text = voiceRecordingService.transcribeRecording(id);
            Map<String, Object> result = new HashMap<>();
            result.put("success", true);
            result.put("text", text);
            return result;
        } catch (Exception e) {
            Map<String, Object> error = new HashMap<>();
            error.put("success", false);
            error.put("error", e.getMessage());
            return error;
        }
    }
}
